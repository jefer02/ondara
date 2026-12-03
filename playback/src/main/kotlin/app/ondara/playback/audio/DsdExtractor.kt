package app.ondara.playback.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.ParserException
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.TrackOutput
import java.io.IOException

/**
 * Marca de una pista DoP en `Format.metadata` (Media3 la conserva hasta el sink, como el STREAMINFO de FLAC). Sin
 * ella, PCM de 24 bits a 176,4 kHz sería indistinguible de DoP: **una pista DoP nunca debe sonar como PCM**.
 */
@UnstableApi
internal data class DopMarker(val dsdRate: Int) : Metadata.Entry

@UnstableApi
internal fun Format.dopMarker(): DopMarker? {
    val entries = metadata ?: return null
    return (0 until entries.length()).firstNotNullOfOrNull { entries[it] as? DopMarker }
}

/**
 * Extractor de DSF y DFF (sin DST) que emite DoP v1.1: `audio/raw` de 24 bits a frecuencia DSD / 16, con
 * [DopMarker]. Quien no pueda llevar DoP al DAC debe convertirlo ([NativeDsdToPcm] en [DeviceAudioSink]).
 * Búsqueda exacta por unidad de lectura (2048 fotogramas, ~12 ms en DSD64). O(n) por unidad.
 */
@UnstableApi
internal class DsdExtractor : Extractor {
    private lateinit var output: ExtractorOutput
    private var track: TrackOutput? = null
    private var info: DsdInfo? = null
    private var frame = 0L
    private var raw = ByteArray(0)
    private val dop = ParsableByteArray()

    override fun sniff(input: ExtractorInput): Boolean {
        val head = ByteArray(DsdContainer.SNIFF_BYTES)
        return input.peekFully(head, 0, head.size, true) && DsdContainer.sniff(head)
    }

    override fun init(output: ExtractorOutput) {
        this.output = output
    }

    override fun read(input: ExtractorInput, seekPosition: PositionHolder): Int {
        val header = info ?: return readHeader(input)
        val remaining = header.totalFrames - frame
        if (remaining <= 0) return Extractor.RESULT_END_OF_INPUT
        val frames = minOf(header.unitFrames.toLong(), remaining).toInt()
        // DSF lee el grupo de bloques entero (relleno incluido); DFF solo lo que lleva fotogramas.
        val bytes = if (header.dsf) header.unitBytes else frames * 2 * header.channels
        if (raw.size < bytes) raw = ByteArray(header.unitBytes)
        if (!input.readFully(raw, 0, bytes, true)) return Extractor.RESULT_END_OF_INPUT
        val size = frames * header.channels * DsdInfo.DOP_BYTES
        if (dop.capacity() < size) dop.reset(ByteArray(header.unitFrames * header.channels * DsdInfo.DOP_BYTES))
        DsdContainer.pack(header, raw, frames, frame, dop.data)
        dop.setPosition(0)
        dop.setLimit(size)
        val out = checkNotNull(track)
        out.sampleData(dop, size)
        out.sampleMetadata(frame * MICROS / header.dopRate, C.BUFFER_FLAG_KEY_FRAME, size, 0, null)
        frame += frames
        return Extractor.RESULT_CONTINUE
    }

    private fun readHeader(input: ExtractorInput): Int {
        val header = try {
            DsdContainer.parse(InputSource(input))
        } catch (end: java.io.EOFException) {
            throw end
        } catch (failure: IOException) {
            throw ParserException.createForMalformedContainer(failure.message, failure)
        }
        info = header
        if (track == null) {
            val out = output.track(0, C.TRACK_TYPE_AUDIO)
            out.format(
                Format.Builder()
                    .setSampleMimeType(MimeTypes.AUDIO_RAW)
                    .setPcmEncoding(C.ENCODING_PCM_24BIT)
                    .setSampleRate(header.dopRate)
                    .setChannelCount(header.channels)
                    .setAverageBitrate(header.dopRate * header.channels * DsdInfo.DOP_BYTES * Byte.SIZE_BITS)
                    .setMaxInputSize(header.unitFrames * header.channels * DsdInfo.DOP_BYTES)
                    .setMetadata(Metadata(DopMarker(header.dsdRate)))
                    .build(),
            )
            track = out
            output.endTracks()
            output.seekMap(DsdSeekMap(header))
        }
        frame = 0
        return Extractor.RESULT_CONTINUE
    }

    /** Media3 solo busca con los puntos del [SeekMap], que existe tras leer la cabecera; 0 = volver a empezar. */
    override fun seek(position: Long, timeUs: Long) {
        val header = info
        if (position == 0L || header == null) {
            info = null
            frame = 0
        } else {
            frame = header.frameAt(position)
        }
    }

    override fun release() = Unit

    private class DsdSeekMap(private val info: DsdInfo) : SeekMap {
        override fun isSeekable() = true
        override fun getDurationUs() = info.durationUs
        override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
            val (position, frame) = info.seekUnit(timeUs)
            return SeekMap.SeekPoints(SeekPoint(frame * MICROS / info.dopRate, position))
        }
    }

    private class InputSource(private val input: ExtractorInput) : DsdSource {
        override fun readFully(target: ByteArray, offset: Int, length: Int) = input.readFully(target, offset, length)
        override fun skip(bytes: Long) {
            var left = bytes
            while (left > 0) {
                val step = minOf(left, Int.MAX_VALUE.toLong()).toInt()
                input.skipFully(step)
                left -= step
            }
        }
        override val position: Long get() = input.position
    }

    private companion object {
        const val MICROS = 1_000_000L
    }
}

/** Extractores por defecto de Media3 más DSF/DFF (primero, para que el sondeo los vea antes que nadie). */
@UnstableApi
internal class OndaraExtractorsFactory : ExtractorsFactory {
    private val defaults = DefaultExtractorsFactory()

    override fun createExtractors(): Array<Extractor> = arrayOf<Extractor>(DsdExtractor()) + defaults.createExtractors()

    override fun createExtractors(uri: android.net.Uri, responseHeaders: Map<String, List<String>>): Array<Extractor> =
        arrayOf<Extractor>(DsdExtractor()) + defaults.createExtractors(uri, responseHeaders)
}
