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

/** Decodifica el inicio mono/estéreo para el fundido manual. O(n) sobre el PCM obtenido. */
@UnstableApi
internal fun decodeMixWindow(factory: DataSource.Factory, item: MediaItem, lengthUs: Long, job: Job): MixWindow? =
    MixSource(factory, item, job).use { source ->
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(source)
            decodeHead(extractor, source, lengthUs)
        } finally {
            extractor.release()
        }
    }

@UnstableApi
private fun decodeHead(extractor: MediaExtractor, source: MixSource, lengthUs: Long): MixWindow? {
    val track = (0 until extractor.trackCount).firstOrNull {
        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
    } ?: return null
    extractor.selectTrack(track)
    val format = extractor.getTrackFormat(track)
    if (format.integerOr("encoder-delay", 0) > 0 || format.integerOr("encoder-padding", 0) > 0) return null
    val rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
    val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
    if (rate !in 8_000..96_000 || channels !in 1..2) return null
    val pcm = ShortArray((lengthUs * rate / 1_000_000).toInt() * channels)
    val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
    extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    return if (mime == "audio/raw") {
        if (format.pcm16()) readRawWindow(extractor, source, pcm, rate, channels) else null
    } else {
        val decoder = MediaCodec.createDecoderByType(mime)
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
            readDecodedWindow(decoder, extractor, source, pcm, rate, channels)
        } finally {
            decoder.release()
        }
    }
}

@UnstableApi
private fun readDecodedWindow(
    decoder: MediaCodec, extractor: MediaExtractor, source: MixSource, pcm: ShortArray, rate: Int, channels: Int,
): MixWindow? {
    val info = MediaCodec.BufferInfo()
    var eos = false
    var used = 0
    var origin = -1L
    while (used < pcm.size) {
        source.checkBudget()
        if (!eos) eos = feedDecoder(decoder, extractor)
        val output = decoder.dequeueOutputBuffer(info, 2000)
        if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            val format = decoder.outputFormat
            if (format.getInteger(MediaFormat.KEY_SAMPLE_RATE) != rate ||
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != channels || !format.pcm16()) return null
        }
        if (output < 0) continue
        if (info.size > 0) {
            val buffer = requireNotNull(decoder.getOutputBuffer(output)).order(ByteOrder.nativeOrder())
            buffer.limit(info.offset + info.size)
            buffer.position(info.offset)
            val samples = buffer.asShortBuffer()
            val count = minOf(samples.remaining(), pcm.size - used)
            if (count > 0 && origin < 0) origin = info.presentationTimeUs
            samples.get(pcm, used, count)
            used += count
        }
        decoder.releaseOutputBuffer(output, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
    }
    return completeWindow(pcm, used, rate, channels, origin)
}

private fun feedDecoder(decoder: MediaCodec, extractor: MediaExtractor): Boolean {
    val index = decoder.dequeueInputBuffer(2000)
    if (index < 0) return false
    val bytes = extractor.readSampleData(requireNotNull(decoder.getInputBuffer(index)), 0)
    val ended = bytes < 0
    decoder.queueInputBuffer(index, 0, bytes.coerceAtLeast(0), extractor.sampleTime.coerceAtLeast(0),
        if (ended) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
    if (!ended) extractor.advance()
    return ended
}

@UnstableApi
private fun readRawWindow(
    extractor: MediaExtractor, source: MixSource, pcm: ShortArray, rate: Int, channels: Int,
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
        buffer.limit(size)
        val samples = buffer.asShortBuffer()
        val count = minOf(samples.remaining(), pcm.size - used)
        if (count > 0 && origin < 0) origin = timeUs
        samples.get(pcm, used, count)
        used += count
        extractor.advance()
    }
    return completeWindow(pcm, used, rate, channels, origin)
}

private fun completeWindow(pcm: ShortArray, used: Int, rate: Int, channels: Int, origin: Long): MixWindow? =
    if (used < rate * channels / 2) null else MixWindow(if (used == pcm.size) pcm else pcm.copyOf(used), rate, channels, origin)

private fun MediaFormat.pcm16() =
    integerOr(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT) == AudioFormat.ENCODING_PCM_16BIT

private fun MediaFormat.integerOr(key: String, default: Int): Int = if (containsKey(key)) getInteger(key) else default
