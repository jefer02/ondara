package app.ondara.playback.audio

import java.io.IOException

/**
 * Cabecera de un archivo DSD: DSF (Sony, LE, bloques por canal) o DFF/DSDIFF (Philips, BE, bytes intercalados).
 * DST (DSD comprimido) no se admite. [bitsPerChannel] son las muestras de 1 bit de cada canal.
 */
internal data class DsdInfo(
    val dsf: Boolean,
    val channels: Int,
    val dsdRate: Int,
    /** DSF con `bits per sample = 1`: el bit más antiguo es el menos significativo (hay que invertir cada byte). */
    val lsbFirst: Boolean,
    val dataStart: Long,
    val dataBytes: Long,
    val blockSize: Int,
    val bitsPerChannel: Long,
) {
    /** DoP v1.1: 16 bits DSD por fotograma PCM de 24 bits (176,4 kHz para DSD64). */
    val dopRate: Int get() = dsdRate / DSD_BITS_PER_DOP

    val totalFrames: Long get() = bitsPerChannel / DSD_BITS_PER_DOP

    /** Fotogramas DoP por unidad de lectura (un grupo de bloques en DSF). */
    val unitFrames: Int get() = if (dsf) blockSize / 2 else DFF_UNIT_FRAMES

    /** Bytes del archivo por unidad de lectura. */
    val unitBytes: Int get() = if (dsf) channels * blockSize else channels * 2 * DFF_UNIT_FRAMES

    val durationUs: Long get() = totalFrames * MICROS / dopRate

    /** Unidad que contiene el instante [timeUs] (para buscar): su posición en el archivo y su primer fotograma. */
    fun seekUnit(timeUs: Long): Pair<Long, Long> {
        val frame = (timeUs.coerceAtLeast(0) * dopRate / MICROS).coerceAtMost((totalFrames - 1).coerceAtLeast(0))
        val unit = frame / unitFrames
        return (dataStart + unit * unitBytes) to unit * unitFrames
    }

    fun frameAt(position: Long): Long = (position - dataStart).coerceAtLeast(0) / unitBytes * unitFrames

    companion object {
        const val DSD_BITS_PER_DOP = 16
        const val DFF_UNIT_FRAMES = 2048
        const val DOP_BYTES = 3
        private const val MICROS = 1_000_000L
    }
}

/** Lectura secuencial mínima (en el extractor, `ExtractorInput`; en los tests, un arreglo). */
internal interface DsdSource {
    /** Lee exactamente [length] bytes o lanza `EOFException`. */
    fun readFully(target: ByteArray, offset: Int, length: Int)

    fun skip(bytes: Long)

    val position: Long
}

/** Lector de cabeceras DSF/DFF y empaquetador DoP. Puro, sin Android. */
internal object DsdContainer {
    /** `true` si [head] (≥ 16 bytes) empieza como DSF o DFF. O(1). */
    fun sniff(head: ByteArray): Boolean =
        head.size >= SNIFF_BYTES && (head.id(0) == "DSD " || (head.id(0) == "FRM8" && head.id(12) == "DSD "))

    /** Lee la cabecera y deja [source] al principio de los datos. O(c) en los trozos de la cabecera. */
    fun parse(source: DsdSource): DsdInfo {
        val head = ByteArray(4).also { source.readFully(it, 0, 4) }
        return when (head.id(0)) {
            "DSD " -> parseDsf(source)
            "FRM8" -> parseDff(source)
            else -> throw IOException("No es un archivo DSF ni DFF")
        }
    }

    private fun parseDsf(source: DsdSource): DsdInfo {
        source.skip(DSF_HEADER_REST)
        val fmt = ByteArray(DSF_FMT_BYTES).also { source.readFully(it, 0, it.size) }
        if (fmt.id(0) != "fmt ") throw IOException("DSF sin bloque fmt")
        val formatId = fmt.le32(16)
        val channels = fmt.le32(24).toInt()
        val rate = fmt.le32(28).toInt()
        val bitsPerSample = fmt.le32(32).toInt()
        val samples = fmt.le64(36)
        val block = fmt.le32(44).toInt()
        if (formatId != 0L || bitsPerSample !in setOf(1, 8)) throw IOException("DSF con un formato que no es DSD sin comprimir")
        val data = ByteArray(DSF_DATA_HEADER).also { source.readFully(it, 0, it.size) }
        if (data.id(0) != "data") throw IOException("DSF sin bloque data")
        val bytes = data.le64(4) - DSF_DATA_HEADER
        return validated(DsdInfo(true, channels, rate, bitsPerSample == 1, source.position, bytes, block, samples))
    }

    private fun parseDff(source: DsdSource): DsdInfo {
        val form = ByteArray(12).also { source.readFully(it, 0, it.size) }
        if (form.id(8) != "DSD ") throw IOException("DFF sin tipo DSD")
        var rate = 0
        var channels = 0
        var compressed = false
        val chunk = ByteArray(CHUNK_HEADER)
        while (true) {
            source.readFully(chunk, 0, CHUNK_HEADER)
            val size = chunk.be64(4)
            when (chunk.id(0)) {
                "PROP" -> {
                    val body = ByteArray(size.toInt().coerceAtMost(MAX_PROP_BYTES)).also { source.readFully(it, 0, it.size) }
                    source.skip(size - body.size + (size and 1))
                    var at = 4 // "SND "
                    while (at + CHUNK_HEADER <= body.size) {
                        val sub = body.id(at)
                        val subSize = body.be64(at + 4).toInt()
                        val start = at + CHUNK_HEADER
                        when (sub) {
                            "FS  " -> rate = body.be32(start).toInt()
                            "CHNL" -> channels = body.be16(start)
                            "CMPR" -> compressed = body.id(start) != "DSD "
                        }
                        at = start + subSize + (subSize and 1)
                    }
                }
                "DSD " -> {
                    if (compressed) throw IOException("DFF comprimido con DST: no se admite")
                    if (channels == 0) throw IOException("DFF sin canales")
                    return validated(DsdInfo(false, channels, rate, false, source.position, size, 0, size * Byte.SIZE_BITS / channels))
                }
                "DST " -> throw IOException("DFF comprimido con DST: no se admite")
                else -> source.skip(size + (size and 1))
            }
        }
    }

    private fun validated(info: DsdInfo): DsdInfo {
        val baseRate = 2_822_400
        val ratio = info.dsdRate / baseRate
        val okRate = info.dsdRate % baseRate == 0 && ratio > 0 && ratio and (ratio - 1) == 0
        val okBlocks = !info.dsf || (info.blockSize > 0 && info.blockSize % 2 == 0)
        if (!okRate || !okBlocks || info.channels !in 1..MAX_CHANNELS) {
            throw IOException("DSD no admitido: ${info.channels} canales a ${info.dsdRate} Hz")
        }
        return info
    }

    /**
     * Empaqueta [frames] fotogramas DoP desde [raw] (una unidad de lectura) en [out] (24 bits LE por muestra:
     * byte DSD nuevo, byte antiguo, marcador). El marcador alterna 0x05/0xFA por fotograma según su índice absoluto
     * [firstFrame], igual en todos los canales. O(frames·canales).
     */
    fun pack(info: DsdInfo, raw: ByteArray, frames: Int, firstFrame: Long, out: ByteArray) {
        val channels = info.channels
        for (f in 0 until frames) {
            val marker = if ((firstFrame + f) and 1L == 0L) MARKER_EVEN else MARKER_ODD
            for (c in 0 until channels) {
                val older: Int
                val newer: Int
                if (info.dsf) {
                    val base = c * info.blockSize + 2 * f
                    older = raw[base].toInt() and 0xff
                    newer = raw[base + 1].toInt() and 0xff
                } else {
                    older = raw[(2 * f) * channels + c].toInt() and 0xff
                    newer = raw[(2 * f + 1) * channels + c].toInt() and 0xff
                }
                val at = (f * channels + c) * DsdInfo.DOP_BYTES
                out[at] = (if (info.lsbFirst) REVERSED[newer] else newer).toByte()
                out[at + 1] = (if (info.lsbFirst) REVERSED[older] else older).toByte()
                out[at + 2] = marker
            }
        }
    }

    const val SNIFF_BYTES = 16
    private const val DSF_HEADER_REST = 24L
    private const val DSF_FMT_BYTES = 52
    private const val DSF_DATA_HEADER = 12
    private const val CHUNK_HEADER = 12
    private const val MAX_PROP_BYTES = 1 shl 16
    private const val MAX_CHANNELS = 8
    const val MARKER_EVEN: Byte = 0x05
    const val MARKER_ODD: Byte = 0xFA.toByte()

    private val REVERSED = IntArray(256) { Integer.reverse(it) ushr 24 }

    private fun ByteArray.id(at: Int) = String(this, at, 4, Charsets.US_ASCII)
    private fun ByteArray.u8(at: Int) = this[at].toLong() and 0xff
    private fun ByteArray.le32(at: Int) = (0 until 4).fold(0L) { acc, i -> acc or (u8(at + i) shl (8 * i)) }
    private fun ByteArray.le64(at: Int) = (0 until 8).fold(0L) { acc, i -> acc or (u8(at + i) shl (8 * i)) }
    private fun ByteArray.be16(at: Int) = ((u8(at) shl 8) or u8(at + 1)).toInt()
    private fun ByteArray.be32(at: Int) = (0 until 4).fold(0L) { acc, i -> (acc shl 8) or u8(at + i) }
    private fun ByteArray.be64(at: Int) = (0 until 8).fold(0L) { acc, i -> (acc shl 8) or u8(at + i) }
}
