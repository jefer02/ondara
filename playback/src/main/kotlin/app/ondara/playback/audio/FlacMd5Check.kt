package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.BitPerfectVerification
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Lo que STREAMINFO dice de la pista FLAC: MD5 del audio sin comprimir, número total de fotogramas y bits por muestra.
 * Se lee de `Format.initializationData[0]` (`fLaC` + cabecera de bloque + 34 bytes de STREAMINFO), que es lo que
 * Media3 entrega al decodificador. O(1).
 */
internal class FlacReference(val md5: ByteArray, val totalFrames: Long, val bitsPerSample: Int, val channels: Int) {
    companion object {
        private const val STREAMINFO_OFFSET = 8
        private const val STREAMINFO_LENGTH = 34
        private const val MD5_OFFSET = 18
        private const val MD5_LENGTH = 16

        /** `null` si no es una cabecera FLAC o si el codificador no guardó el MD5 (todo ceros) o el total. */
        fun parse(header: ByteArray?): FlacReference? {
            if (header == null || header.size < STREAMINFO_OFFSET + STREAMINFO_LENGTH) return null
            if (header[0] != 'f'.code.toByte() || header[1] != 'L'.code.toByte() ||
                header[2] != 'a'.code.toByte() || header[3] != 'C'.code.toByte()
            ) return null
            fun octet(i: Int) = header[STREAMINFO_OFFSET + i].toInt() and 0xff
            val channels = ((octet(12) shr 1) and 7) + 1
            val bits = (((octet(12) and 1) shl 4) or (octet(13) shr 4)) + 1
            var total = (octet(13) and 0x0f).toLong()
            for (i in 14..17) total = (total shl 8) or octet(i).toLong()
            val md5 = header.copyOfRange(STREAMINFO_OFFSET + MD5_OFFSET, STREAMINFO_OFFSET + MD5_OFFSET + MD5_LENGTH)
            if (total == 0L || md5.all { it == 0.toByte() }) return null
            return FlacReference(md5, total, bits, channels)
        }
    }
}

/**
 * Comprueba el decodificador con el MD5 de STREAMINFO (especificación FLAC: muestras con signo, little-endian,
 * ⌈bps/8⌉ bytes, intercaladas). Solo da resultado si la pista se entregó **entera desde el principio**: si se
 * empezó a mitad (seek, posición guardada), el recuento no llega exacto al total y queda `NOT_CHECKED`.
 *
 * Supone, como el resto del controlador, que el decodificador alinea la muestra a la parte alta del contenedor.
 * O(n) por bloque; sin asignaciones tras el primero.
 */
internal class FlacMd5Check(private val encoding: UsbPcm, private val reference: FlacReference) {
    private val digest = MessageDigest.getInstance("MD5")
    private val outBytes = (reference.bitsPerSample + Byte.SIZE_BITS - 1) / Byte.SIZE_BITS
    private val shift = (encoding.bits - reference.bitsPerSample).coerceAtLeast(0)
    private val floatScale = (1L shl (reference.bitsPerSample - 1)).toDouble()
    private var scratch = ByteArray(0)
    private var frames = 0L
    private var overflow = false

    var state = BitPerfectVerification.NOT_CHECKED
        private set

    /** Añade [count] fotogramas de [source] desde su posición, sin moverla. */
    fun onAccepted(source: ByteBuffer, count: Int) {
        if (count <= 0 || state != BitPerfectVerification.NOT_CHECKED || overflow) return
        if (frames + count > reference.totalFrames) {
            // Más audio del que declara STREAMINFO: no es esta pista desde el principio. Sin veredicto.
            overflow = true
            return
        }
        val input = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val samples = count * reference.channels
        val bytes = samples * outBytes
        if (scratch.size < bytes) scratch = ByteArray(bytes)
        for (i in 0 until samples) {
            val value = read(input)
            var at = i * outBytes
            repeat(outBytes) { b -> scratch[at++] = (value shr (b * Byte.SIZE_BITS)).toByte() }
        }
        digest.update(scratch, 0, bytes)
        frames += count
        if (frames == reference.totalFrames) {
            state = if (digest.digest().contentEquals(reference.md5)) BitPerfectVerification.VERIFIED else BitPerfectVerification.MISMATCH
        }
    }

    private fun read(input: ByteBuffer): Int = when (encoding) {
        UsbPcm.INT16 -> input.short.toInt() shr shift
        UsbPcm.INT24 -> {
            val low = input.get().toInt() and 0xff
            val mid = input.get().toInt() and 0xff
            val high = input.get().toInt()
            ((high shl 16) or (mid shl 8) or low) shr shift
        }
        UsbPcm.INT32 -> input.int shr shift
        UsbPcm.FLOAT -> (input.float.toDouble() * floatScale).toLong().toInt()
    }
}
