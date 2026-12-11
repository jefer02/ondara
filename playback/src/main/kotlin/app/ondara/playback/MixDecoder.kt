package app.ondara.playback

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive

/** Acceso aleatorio al mismo origen (y política de calidad/caché) que usa la sesión. */
@UnstableApi
private class MixSource(factory: DataSource.Factory, item: MediaItem, val job: Job) : MediaDataSource() {
    private val source = factory.createDataSource()
    private val config = requireNotNull(item.localConfiguration)
    private val spec = DataSpec.Builder().setUri(config.uri).setKey(config.customCacheKey).build()
    private val deadline = SystemClock.elapsedRealtime() + 18_000
    private var position = 0L
    private val length = try { source.open(spec) } catch (e: Exception) { source.close(); throw e }
    private var readBytes = 0L
    fun checkBudget() {
        job.ensureActive()
        check(SystemClock.elapsedRealtime() < deadline && readBytes < 16 * 1024 * 1024)
    }
    override fun readAt(pos: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        checkBudget()
        if (size == 0) return 0
        if (length >= 0 && pos >= length) return -1
        if (position != pos) {
            source.close()
            source.open(spec.subrange(pos))
            position = pos
        }
        val n = source.read(buffer, offset, size)
        if (n > 0) { position += n; readBytes += n }
        return n
    }
    override fun getSize() = length
    override fun close() = source.close()
}

/** Decodifica como máximo una ventana mono/estéreo; abandona formatos no manejables por el mezclador. */
@UnstableApi
internal fun decodeMixWindow(factory: DataSource.Factory, item: MediaItem, startUs: Long, lengthUs: Long, job: Job): MixWindow? =
    MixSource(factory, item, job).use { source ->
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            if (format.integerOr("encoder-delay", 0) > 0 ||
                format.integerOr("encoder-padding", 0) > 0) return null
            val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            if (rate !in 8_000..96_000 || channels !in 1..2) return null
            val pcm = ShortArray((lengthUs * rate / 1_000_000).toInt() * channels)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            if (mime == "audio/raw") {
                if (format.integerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) !=
                    AudioFormat.ENCODING_PCM_16BIT) return null
                return readRawWindow(extractor, source, pcm, rate, channels, startUs)
            }
            val decoder = MediaCodec.createDecoderByType(mime)
            try {
                decoder.configure(format, null, null, 0)
                decoder.start()
                val info = MediaCodec.BufferInfo()
                var eos = false
                var used = 0
                var origin = -1L
                while (used < pcm.size) {
                    source.checkBudget()
                    val input = if (eos) -1 else decoder.dequeueInputBuffer(2000)
                    if (input >= 0) {
                        val bytes = extractor.readSampleData(requireNotNull(decoder.getInputBuffer(input)), 0)
                        eos = bytes < 0
                        decoder.queueInputBuffer(input, 0, bytes.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
                            if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
                        if (!eos) extractor.advance()
                    }
                    val output = decoder.dequeueOutputBuffer(info, 2000)
                    if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val actual = decoder.outputFormat
                        if (actual.getInteger(MediaFormat.KEY_SAMPLE_RATE) != rate || actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != channels ||
                            actual.integerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) != AudioFormat.ENCODING_PCM_16BIT) return null
                    }
                    if (output < 0) continue
                    if (info.size > 0) {
                        val skip = ((startUs - info.presentationTimeUs).coerceAtLeast(0) * rate / 1_000_000)
                            .coerceAtMost((info.size / (2 * channels)).toLong()).toInt()
                        val buffer = requireNotNull(decoder.getOutputBuffer(output)).order(ByteOrder.nativeOrder())
                        buffer.limit(info.offset + info.size)
                        buffer.position(info.offset + skip * channels * 2)
                        val samples = buffer.asShortBuffer()
                        val count = minOf(samples.remaining(), pcm.size - used)
                        if (count > 0 && origin < 0) origin = info.presentationTimeUs + skip * 1_000_000L / rate
                        samples.get(pcm, used, count)
                        used += count
                    }
                    decoder.releaseOutputBuffer(output, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                if (used < rate * channels * 4) null else MixWindow(if (used == pcm.size) pcm else pcm.copyOf(used), rate, channels, origin)
            } finally { decoder.release() }
        } finally { extractor.release() }
    }

@UnstableApi
private fun readRawWindow(
    extractor: MediaExtractor, source: MixSource, pcm: ShortArray, rate: Int, channels: Int, startUs: Long,
): MixWindow? {
    val buffer = ByteBuffer.allocateDirect(65_536).order(ByteOrder.nativeOrder())
    var used = 0
    var origin = -1L
    while (used < pcm.size) {
        source.checkBudget()
        buffer.clear()
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) break
        if (size > buffer.capacity()) return null
        val timeUs = extractor.sampleTime
        val skip = ((startUs - timeUs).coerceAtLeast(0) * rate / 1_000_000).coerceAtMost((size / (channels * 2)).toLong())
        buffer.limit(size)
        buffer.position(skip.toInt() * channels * 2)
        val samples = buffer.asShortBuffer()
        val count = minOf(samples.remaining(), pcm.size - used)
        if (count > 0 && origin < 0) origin = timeUs + skip * 1_000_000 / rate
        samples.get(pcm, used, count)
        used += count
        extractor.advance()
    }
    return if (used < rate * channels * 4) null else MixWindow(if (used == pcm.size) pcm else pcm.copyOf(used), rate, channels, origin)
}

private fun MediaFormat.integerOr(key: String, default: Int): Int = if (containsKey(key)) getInteger(key) else default
