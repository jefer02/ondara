package app.ondara.core.usbaudio

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class UsbAudioTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    private fun iface(n: Int, alt: Int, eps: Int, sub: Int, proto: Int) = bytes(9, 0x04, n, alt, eps, 0x01, sub, proto, 0)
    private fun le24(v: Int) = intArrayOf(v and 0xFF, (v shr 8) and 0xFF, (v shr 16) and 0xFF)

    /** Adaptador USB típico (UAC1): 16 bits estéreo a 44,1/48 kHz, endpoint OUT adaptativo. */
    private val uac1 = iface(0, 0, 0, 1, 0) +
        iface(1, 0, 0, 2, 0) + // alt 0 sin endpoints (ancho de banda cero)
        iface(1, 1, 1, 2, 0) +
        bytes(7, 0x24, 0x01, 1, 1, 0x01, 0x00) + // AS_GENERAL, PCM
        bytes(14, 0x24, 0x02, 0x01, 2, 2, 16, 2, *le24(44_100), *le24(48_000)) +
        bytes(9, 0x05, 0x01, 0x09, 0xC0, 0x00, 1, 0, 0) // iso, adaptativo, 192 bytes

    /** DAC UAC2 high-speed: 24 bits en 3 bytes y 32 en 4, asíncrono con realimentación. */
    private val uac2 = iface(0, 0, 0, 1, 0x20) +
        bytes(8, 0x24, 0x0A, 0x29, 0x03, 0x07, 0, 0) + // fuente de reloj 0x29
        iface(1, 1, 2, 2, 0x20) +
        bytes(16, 0x24, 0x01, 0x05, 0, 0x01, 0x01, 0, 0, 0, 2, 3, 0, 0, 0, 0) +
        bytes(6, 0x24, 0x02, 0x01, 3, 24) +
        bytes(7, 0x05, 0x01, 0x05, 0x20, 0x02, 1) + // OUT asíncrono 544 bytes
        bytes(7, 0x05, 0x81, 0x11, 0x04, 0x00, 4) + // realimentación
        iface(1, 2, 2, 2, 0x20) +
        bytes(16, 0x24, 0x01, 0x05, 0, 0x01, 0x01, 0, 0, 0x80, 2, 3, 0, 0, 0, 0) + // PCM + RAW
        bytes(6, 0x24, 0x02, 0x01, 4, 32) +
        bytes(7, 0x05, 0x01, 0x05, 0x00, 0x04, 1) +
        bytes(7, 0x05, 0x81, 0x11, 0x04, 0x00, 4)

    @Test fun `UAC1 lee formato, frecuencias y endpoint`() {
        val device = UacDescriptors.parse(uac1)
        assertEquals(UacVersion.UAC1, device.version)
        val alt = device.alts.single()
        assertEquals(1, alt.interfaceNumber); assertEquals(1, alt.altSetting)
        assertEquals(2, alt.channels); assertEquals(2, alt.subslotBytes); assertEquals(16, alt.bitResolution)
        assertEquals(listOf(44_100, 48_000), alt.sampleRates)
        assertEquals(48_000, alt.maxSampleRateHz)
        assertEquals(192, alt.endpoint.maxPacketBytes)
        assertEquals(SyncType.ADAPTIVE, alt.endpoint.sync)
        assertTrue(alt.endpoint.isOut)
        assertNull(alt.feedback)
    }

    @Test fun `UAC1 nunca elige un ajuste que trunque 24 bits`() {
        val device = UacDescriptors.parse(uac1)
        assertNull(device.bestAlt(44_100, 24, 2))
        assertNull(device.bestAlt(96_000, 16, 2))
        assertEquals(1, device.bestAlt(48_000, 16, 2)?.altSetting)
    }

    @Test fun `UAC1 conserva los límites exactos de un rango continuo`() {
        val descriptors = iface(1, 1, 1, 2, 0) +
            bytes(7, 0x24, 0x01, 1, 1, 0x01, 0) +
            bytes(14, 0x24, 0x02, 1, 2, 4, 24, 0, *le24(44_100), *le24(95_999)) +
            bytes(7, 0x05, 0x01, 0x09, 0x00, 0x04, 1)
        val device = UacDescriptors.parse(descriptors)
        val alt = device.alts.single()
        assertEquals(44_100..95_999, alt.sampleRateRangeHz)
        assertEquals(95_999, alt.maxSampleRateHz)
        assertEquals(4, alt.subslotBytes)
        assertEquals(24, alt.bitResolution)
        assertEquals(alt, device.bestAlt(64_000, 24, 2))
        assertNull(device.bestAlt(96_000, 24, 2))
    }

    @Test fun `UAC2 con dos formatos, realimentación y reloj`() {
        val device = UacDescriptors.parse(uac2)
        assertEquals(UacVersion.UAC2, device.version)
        assertEquals(listOf(0x29), device.clockSourceIds)
        assertEquals(2, device.alts.size)
        val a24 = device.alts[0]
        assertEquals(3, a24.subslotBytes); assertEquals(24, a24.bitResolution); assertEquals(2, a24.channels)
        assertNull(a24.maxSampleRateHz)
        assertEquals(SyncType.ASYNC, a24.endpoint.sync)
        assertEquals(544, a24.endpoint.maxPacketBytes)
        assertEquals(0x81, a24.feedback?.address)
        assertTrue(device.alts[1].rawData)
        assertEquals(1, device.bestAlt(96_000, 24, 2)?.altSetting)
        assertEquals(2, device.bestAlt(192_000, 32, 2)?.altSetting)
        assertEquals(1, device.bestAlt(44_100, 16, 2)?.altSetting) // 16 bits caben en 24 sin perder nada
    }

    @Test fun `descriptor truncado no rompe`() {
        assertEquals(0, UacDescriptors.parse(uac2.copyOf(40)).alts.size)
        assertEquals(0, UacDescriptors.parse(ByteArray(0)).alts.size)
    }

    @Test fun `descriptores cortos no leen campos de la siguiente interfaz`() {
        val short = bytes(2, 0x04) + iface(1, 1, 1, 2, 0x20) + bytes(2, 0x24) +
            bytes(4, 0x24, 0x02, 1) + bytes(2, 0x05)
        assertEquals(emptyList<StreamingAlt>(), UacDescriptors.parse(short).alts)
    }

    @Test fun `un endpoint de captura no aporta capacidades de salida`() {
        val capture = uac1.copyOf().apply { this[size - 7] = 0x81.toByte() }
        assertEquals(emptyList<StreamingAlt>(), UacDescriptors.parse(capture).alts)
    }

    @Test fun `rangos de reloj UAC2`() {
        val discrete = bytes(2, 0, *le32(44_100), *le32(44_100), *le32(0), *le32(96_000), *le32(96_000), *le32(0))
        assertEquals(listOf(44_100, 96_000), UacDescriptors.parseClockRanges(discrete))
        val continuous = bytes(1, 0, *le32(44_100), *le32(192_000), *le32(44_100))
        assertEquals(listOf(44_100, 88_200, 176_400), UacDescriptors.parseClockRanges(continuous))
    }

    private fun le32(v: Int) = intArrayOf(v and 0xFF, (v shr 8) and 0xFF, (v shr 16) and 0xFF, (v ushr 24) and 0xFF)

    @Test fun `44,1 kHz en full-speed suma exacto y alterna 44 y 45`() {
        val p = IsoPacketizer(44_100, highSpeed = false, interval = 1, frameBytes = 4)
        val frames = List(1_000) { p.nextFrames() }
        assertEquals(44_100, frames.sum())
        assertEquals(setOf(44, 45), frames.toSet())
        assertEquals(180, p.maxPacketBytes())
    }

    @Test fun `192 kHz en high-speed`() {
        val p = IsoPacketizer(192_000, highSpeed = true, interval = 1, frameBytes = 8)
        assertEquals(8_000, p.packetsPerSecond)
        assertEquals(192_000, List(8_000) { p.nextFrames() }.sum())
        assertEquals(24 * 8, p.maxPacketBytes())
    }

    @Test fun `realimentación asíncrona ajusta el ritmo dentro del 1 por ciento`() {
        val p = IsoPacketizer(48_000, highSpeed = false, interval = 1, frameBytes = 4)
        p.applyFeedback(IsoPacketizer.feedbackFullSpeed(0x66, 0x06, 0x0C)) // ≈ 48,1 fotogramas en 10.14
        val sum = List(1_000) { p.nextFrames() }.sum()
        assertTrue(sum in 48_012..48_013, "suma $sum")
        p.applyFeedback(100L shl 16) // ruido: se ignora
        assertTrue(List(1_000) { p.nextFrames() }.sum() in 48_012..48_013)
    }

    @Test fun `reempaqueta 24 a 32 bits alineado a la izquierda y no trunca`() {
        val src = bytes(0x01, 0x02, 0x03, 0x0A, 0x0B, 0x0C)
        assertArrayEquals(bytes(0, 0x01, 0x02, 0x03, 0, 0x0A, 0x0B, 0x0C), repackPcm(src, 3, 4))
        assertThrows<IllegalArgumentException> { repackPcm(src, 3, 2) }
    }

    @Test fun `DoP alterna marcadores por fotograma`() {
        val dsd = bytes(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, 0x88) // 2 fotogramas estéreo
        val out = dopPack(dsd, channels = 2)
        assertArrayEquals(bytes(0x22, 0x11, 0x05, 0x44, 0x33, 0x05, 0x66, 0x55, 0xFA, 0x88, 0x77, 0xFA), out)
    }
}
