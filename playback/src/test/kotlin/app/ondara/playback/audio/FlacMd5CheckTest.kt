package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.BitPerfectVerification
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FlacMd5CheckTest {
    /** 24 bits estéreo, 100 fotogramas. MD5 calculado aparte con Python (`hashlib`) sobre 3 bytes LE por muestra. */
    private val samples = IntArray(200) { (((it.toLong() * 7919 * 104729) % (1L shl 24)) - (1L shl 23)).toInt() }
    private val md5 = "a579f9fe90ae05eb8560a47f213bede0".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** `fLaC` + cabecera de bloque + STREAMINFO con [bits], [channels], [total] y [md5]. */
    private fun header(bits: Int = 24, channels: Int = 2, total: Long = 100, sum: ByteArray = md5): ByteArray {
        val info = ByteArray(34)
        val rate = 96_000
        info[10] = (rate shr 12).toByte()
        info[11] = (rate shr 4).toByte()
        info[12] = (((rate and 0x0f) shl 4) or ((channels - 1) shl 1) or ((bits - 1) shr 4)).toByte()
        info[13] = ((((bits - 1) and 0x0f) shl 4) or (total shr 32).toInt()).toByte()
        for (i in 0..3) info[14 + i] = (total shr (24 - 8 * i)).toByte()
        sum.copyInto(info, 18)
        return byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0x80.toByte(), 0, 0, 34) + info
    }

    private fun int32(): ByteBuffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        samples.forEach { putInt(it shl 8) }
        flip()
    }

    private fun float(): ByteBuffer = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply {
        samples.forEach { putFloat(it / 8_388_608f) }
        flip()
    }

    private fun packed24(): ByteBuffer = ByteBuffer.allocate(samples.size * 3).apply {
        samples.forEach { put(it.toByte()); put((it shr 8).toByte()); put((it shr 16).toByte()) }
        flip()
    }

    @Test
    fun `lee STREAMINFO`() {
        val reference = checkNotNull(FlacReference.parse(header()))
        assertEquals(24, reference.bitsPerSample)
        assertEquals(2, reference.channels)
        assertEquals(100L, reference.totalFrames)
        assertNull(FlacReference.parse(header(sum = ByteArray(16))), "sin MD5 no hay comprobación")
        assertNull(FlacReference.parse(header(total = 0)))
        assertNull(FlacReference.parse(header().copyOf(30)))
    }

    @Test
    fun `el MD5 coincide con el decodificado en 24 empaquetado, 32 y float y en bloques`() {
        val reference = checkNotNull(FlacReference.parse(header()))
        for ((encoding, buffer) in listOf(UsbPcm.INT24 to packed24(), UsbPcm.INT32 to int32(), UsbPcm.FLOAT to float())) {
            val check = FlacMd5Check(encoding, reference)
            val frameBytes = encoding.bytes * 2
            for (start in 0 until 100 step 30) {
                val count = minOf(30, 100 - start)
                check.onAccepted(buffer.duplicate().apply { position(start * frameBytes) }, count)
            }
            assertEquals(BitPerfectVerification.VERIFIED, check.state, "$encoding")
        }
    }

    @Test
    fun `una muestra distinta da MISMATCH`() {
        val buffer = packed24()
        buffer.put(150, (buffer.get(150) + 1).toByte())
        val check = FlacMd5Check(UsbPcm.INT24, checkNotNull(FlacReference.parse(header())))
        check.onAccepted(buffer, 100)
        assertEquals(BitPerfectVerification.MISMATCH, check.state)
    }

    @Test
    fun `empezar a mitad o recibir de mas no da veredicto`() {
        val reference = checkNotNull(FlacReference.parse(header()))
        val partial = FlacMd5Check(UsbPcm.INT24, reference)
        partial.onAccepted(packed24().apply { position(30 * 6) }, 70)
        assertEquals(BitPerfectVerification.NOT_CHECKED, partial.state)
        val overflow = FlacMd5Check(UsbPcm.INT24, checkNotNull(FlacReference.parse(header(total = 99))))
        overflow.onAccepted(packed24(), 100)
        assertEquals(BitPerfectVerification.NOT_CHECKED, overflow.state)
    }
}
