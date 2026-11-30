package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.usbaudio.IsoStreamConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BitPerfectVerifierTest {
    private fun stream(containerBytes: Int, bits: Int, channels: Int = 2) = HashingIsoStream().apply {
        start(
            IsoStreamConfig(
                fd = 0, endpoint = 1, maxPacketBytes = 1024, highSpeed = true, interval = 1, sampleRateHz = RATE,
                frameBytes = containerBytes * channels, containerBytes = containerBytes, hashValidBits = bits,
            ),
        )
    }

    /** El sink escribe en el anillo el PCM ya empaquetado para el DAC; el verificador hashea el de la fuente. */
    private fun feed(verifier: BitPerfectVerifier, stream: HashingIsoStream, source: ByteBuffer, wire: ByteArray, frames: Int) {
        verifier.onAccepted(source, frames)
        stream.write(ByteBuffer.wrap(wire))
        verifier.maybeRequest(stream)
    }

    private fun check(verifier: BitPerfectVerifier, stream: HashingIsoStream) = verifier.check(stream.playedFrames(), stream.stats())

    @Test
    fun `16 bits en un DAC de 24 coincide por la forma canonica`() {
        val frames = RATE / 10
        val source = Random(1).nextBytes(frames * 4)
        val wire = repack(source, UsbPcm.INT16, 3, 24)
        val verifier = BitPerfectVerifier(UsbPcm.INT16, 16, 2, RATE)
        val usb = stream(containerBytes = 3, bits = 16)
        feed(verifier, usb, ByteBuffer.wrap(source), wire, frames)
        usb.send()
        assertEquals(BitPerfectVerification.VERIFIED, check(verifier, usb))
        assertEquals(frames.toLong(), verifier.verifiedFrames)
    }

    @Test
    fun `float de 24 bits exacto en 32 bits verifica`() {
        val frames = 4_800
        val random = Random(2)
        val samples = IntArray(frames * 2) { random.nextInt(-(1 shl 23), 1 shl 23) }
        val source = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { source.putFloat(it / 8_388_608f) }
        source.flip()
        val wire = repack(source.array(), UsbPcm.FLOAT, 4, 32)
        val verifier = BitPerfectVerifier(UsbPcm.FLOAT, 24, 2, RATE)
        val usb = stream(containerBytes = 4, bits = 24)
        feed(verifier, usb, source, wire, frames)
        usb.send()
        assertEquals(BitPerfectVerification.VERIFIED, check(verifier, usb))
    }

    @Test
    fun `un bit cambiado en el camino da MISMATCH y es definitivo`() {
        val frames = 1_000
        val source = Random(3).nextBytes(frames * 6)
        val verifier = BitPerfectVerifier(UsbPcm.INT24, 24, 2, RATE)
        val usb = stream(containerBytes = 3, bits = 24)
        feed(verifier, usb, ByteBuffer.wrap(source), source.copyOf(), frames)
        usb.send(frames = 10)
        usb.send(frames = 1, flipBit = true)
        usb.send()
        assertEquals(BitPerfectVerification.MISMATCH, check(verifier, usb))
        verifier.requestFinal(usb)
        assertEquals(BitPerfectVerification.MISMATCH, check(verifier, usb))
    }

    @Test
    fun `una URB con error deja un hueco y da MISMATCH al sonar el punto de control`() {
        val frames = 1_000
        val source = Random(4).nextBytes(frames * 4)
        val verifier = BitPerfectVerifier(UsbPcm.INT16, 16, 2, RATE)
        val usb = stream(containerBytes = 2, bits = 16)
        feed(verifier, usb, ByteBuffer.wrap(source), source.copyOf(), frames)
        usb.send(frames = 400)
        usb.send(frames = 44, urbError = true)
        assertEquals(BitPerfectVerification.NOT_CHECKED, check(verifier, usb))
        usb.send()
        assertEquals(BitPerfectVerification.MISMATCH, check(verifier, usb))
    }

    @Test
    fun `el punto de control final se cumple aunque el anillo ya este vacio`() {
        val frames = 2_000
        val source = Random(5).nextBytes(frames * 4)
        val verifier = BitPerfectVerifier(UsbPcm.INT16, 16, 2, RATE)
        val usb = stream(containerBytes = 2, bits = 16)
        feed(verifier, usb, ByteBuffer.wrap(source, 0, 1_000 * 4), source.copyOf(1_000 * 4), 1_000)
        usb.send()
        assertEquals(BitPerfectVerification.VERIFIED, check(verifier, usb))
        feed(verifier, usb, ByteBuffer.wrap(source, 1_000 * 4, 1_000 * 4), source.copyOfRange(1_000 * 4, frames * 4), 1_000)
        usb.send()
        // El fotograma 2000 ya sonó y luego se pide el punto de control: no es un error, se espera a la siguiente URB.
        verifier.requestFinal(usb)
        assertEquals(BitPerfectVerification.VERIFIED, check(verifier, usb))
        assertEquals(1_000L, verifier.verifiedFrames)
        usb.send()
        assertEquals(BitPerfectVerification.VERIFIED, check(verifier, usb))
        assertEquals(frames.toLong(), verifier.verifiedFrames)
    }

    @Test
    fun `pide un punto de control cada cinco segundos`() {
        val verifier = BitPerfectVerifier(UsbPcm.INT16, 16, 2, RATE)
        val usb = stream(containerBytes = 2, bits = 16)
        val second = ByteArray(RATE * 4)
        repeat(12) {
            feed(verifier, usb, ByteBuffer.wrap(second), second, RATE)
            usb.send()
            check(verifier, usb)
        }
        // Puntos en 1 s, 6 s y 11 s.
        assertEquals(11L * RATE, verifier.verifiedFrames)
    }

    private fun repack(input: ByteArray, pcm: UsbPcm, width: Int, bits: Int): ByteArray {
        val samples = input.size / pcm.bytes
        val output = ByteBuffer.allocate(samples * width)
        repackUsbPcm(ByteBuffer.wrap(input), output, pcm, samples, width, bits)
        return output.array()
    }

    private companion object {
        const val RATE = 48_000
    }
}
