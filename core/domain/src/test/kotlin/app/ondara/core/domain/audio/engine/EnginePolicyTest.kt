package app.ondara.core.domain.audio.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EnginePolicyTest {
    private val hw = VolumeControl.Hardware(minDb = -127.0, maxDb = 0.0, resolutionDb = 0.5, hasMute = true)
    private val dac = OutputCapabilities(
        sampleRatesHz = setOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000),
        maxIntegerBits = 24, acceptsFloat = false, maxChannels = 2, volume = hw, supportsDop = true, exclusive = true,
        integerContainers = setOf(SampleEncoding.INT16, SampleEncoding.INT24_PACKED),
    )
    private val usb = OutputConfig.defaultFor(OutputKind.USB_DAC)
    private fun pcm(rate: Int, bits: Int, enc: SampleEncoding = if (bits == 16) SampleEncoding.INT16 else SampleEncoding.INT24_PACKED) =
        PcmFormat(rate, 2, enc, bits)

    @Test fun `DAC con la frecuencia y profundidad de la fuente da bit-perfect sin SRC ni dither`() {
        for ((rate, bits) in listOf(44_100 to 16, 96_000 to 24, 192_000 to 24)) {
            val d = OutputPolicy.decide(OutputKind.USB_DAC, pcm(rate, bits), dac, usb)
            assertEquals(OutputMode.BIT_PERFECT, d.mode)
            assertEquals(rate, d.outputFormat.sampleRateHz)
            assertNull(d.resampleToHz)
            assertNull(d.ditherBits)
            assertEquals(bits, d.outputFormat.validBits)
        }
    }

    @Test fun `16 bits viaja en el contenedor de 16 si existe y nunca se reduce la profundidad`() {
        assertEquals(SampleEncoding.INT16, OutputPolicy.decide(OutputKind.USB_DAC, pcm(44_100, 16), dac, usb).outputFormat.encoding)
        val only24 = dac.copy(integerContainers = setOf(SampleEncoding.INT24_IN_32))
        val d = OutputPolicy.decide(OutputKind.USB_DAC, pcm(44_100, 16), only24, usb)
        assertEquals(OutputMode.BIT_PERFECT, d.mode)
        assertEquals(SampleEncoding.INT24_IN_32, d.outputFormat.encoding)
        val d32 = OutputPolicy.decide(OutputKind.USB_DAC, pcm(96_000, 32, SampleEncoding.INT32), dac, usb)
        assertEquals(OutputMode.PROCESSED, d32.mode)
        assertEquals(LossReason.DEPTH_UNSUPPORTED, d32.loss)
    }

    @Test fun `frecuencia no soportada re-muestrea Ondara al multiplo entero mas cercano`() {
        val only48 = dac.copy(sampleRatesHz = setOf(48_000, 96_000, 88_200))
        val d = OutputPolicy.decide(OutputKind.USB_DAC, pcm(44_100, 16), only48, usb)
        assertEquals(OutputMode.PROCESSED, d.mode)
        assertEquals(88_200, d.resampleToHz)
        assertEquals(LossReason.RATE_UNSUPPORTED, d.loss)
        assertEquals(24, d.ditherBits)
        assertEquals(88_200, OutputPolicy.bestRate(44_100, setOf(48_000, 88_200, 176_400)))
        assertEquals(96_000, OutputPolicy.bestRate(48_000, setOf(44_100, 96_000, 192_000)))
        assertEquals(48_000, OutputPolicy.bestRate(44_100, setOf(48_000)))
        assertEquals(176_400, OutputPolicy.bestRate(352_800, setOf(44_100, 176_400, 192_000)))
    }

    @Test fun `cualquier procesamiento rompe el bit-perfect y se dice por que`() {
        val d = OutputPolicy.decide(OutputKind.USB_DAC, pcm(96_000, 24), dac, usb, ProcessingRequest(digitalGainDb = 6.0))
        assertEquals(OutputMode.PROCESSED, d.mode)
        assertEquals(LossReason.PROCESSING, d.loss)
        assertNull(d.resampleToHz)
        assertNotNull(d.ditherBits)
    }

    @Test fun `frecuencia fija re-muestrea y avisa`() {
        val d = OutputPolicy.decide(OutputKind.USB_DAC, pcm(44_100, 16), dac, usb.copy(fixedSampleRateHz = 96_000))
        assertEquals(96_000, d.resampleToHz)
        assertEquals(LossReason.FIXED_RATE, d.loss)
    }

    @Test fun `DSD usa DoP si el DAC lo admite y si no se convierte a PCM`() {
        val dsd64 = PcmFormat(176_400, 2, SampleEncoding.DOP, 24)
        assertEquals(DsdMode.DOP, OutputPolicy.decide(OutputKind.USB_DAC, dsd64, dac, usb).dsd)
        val noDop = OutputPolicy.decide(OutputKind.USB_DAC, dsd64, dac.copy(supportsDop = false), usb)
        assertEquals(DsdMode.PCM, noDop.dsd)
        assertEquals(OutputMode.PROCESSED, noDop.mode)
        assertEquals(LossReason.DSD_TO_PCM, noDop.loss)
        val native = OutputPolicy.decide(OutputKind.USB_DAC, dsd64, dac.copy(supportsNativeDsd = true), usb.copy(dsd = DsdMode.NATIVE))
        assertEquals(SampleEncoding.DSD_NATIVE, native.outputFormat.encoding)
    }

    @Test fun `salida interna directa si existe, si no SRC propio a la frecuencia del mezclador en float`() {
        val speaker = OutputCapabilities(setOf(48_000), 24, acceptsFloat = true, maxChannels = 2, volume = VolumeControl.System, nativeSampleRateHz = 48_000)
        val cfg = OutputConfig.defaultFor(OutputKind.SPEAKER)
        val mixed = OutputPolicy.decide(OutputKind.SPEAKER, pcm(44_100, 16), speaker, cfg)
        assertEquals(OutputMode.PROCESSED, mixed.mode)
        assertEquals(48_000, mixed.resampleToHz)
        assertEquals(SampleEncoding.FLOAT32, mixed.outputFormat.encoding)
        assertNull(mixed.ditherBits)
        val direct = OutputPolicy.decide(OutputKind.WIRED, pcm(96_000, 24), speaker.copy(sampleRatesHz = setOf(48_000, 96_000), exclusive = true), cfg)
        assertEquals(OutputMode.DIRECT, direct.mode)
        assertEquals(96_000, direct.outputFormat.sampleRateHz)
    }

    @Test fun `Bluetooth nunca es bit-perfect ni directo y usa la frecuencia del enlace`() {
        val bt = OutputCapabilities(setOf(44_100, 48_000, 96_000), 24, true, 2, VolumeControl.System, exclusive = true, nativeSampleRateHz = 96_000)
        for (mode in RequestedMode.entries.filter { it != RequestedMode.SYSTEM }) {
            val d = OutputPolicy.decide(OutputKind.BLUETOOTH, pcm(96_000, 24), bt, OutputConfig.defaultFor(OutputKind.BLUETOOTH).copy(mode = mode))
            assertEquals(OutputMode.PROCESSED, d.mode)
            assertEquals(96_000, d.outputFormat.sampleRateHz)
            assertEquals(LossReason.BLUETOOTH, d.loss)
        }
        val report = SignalPathBuilder.build(
            SignalPathInput(OutputKind.BLUETOOTH, "FLAC", pcm(96_000, 24),
                OutputPolicy.decide(OutputKind.BLUETOOTH, pcm(96_000, 24), bt, OutputConfig.defaultFor(OutputKind.BLUETOOTH)),
                GainPlan(null, 0.0, 0.0, false), verification = BitPerfectVerification.VERIFIED),
        )
        assertFalse(report.isBitPerfect)
        assertTrue(SignalPathBuilder.summary(report).contains("Códec gestionado por el sistema"))
    }

    @Test fun `ruta de la señal bit-perfect verificada`() {
        val source = pcm(96_000, 24)
        val decision = OutputPolicy.decide(OutputKind.USB_DAC, source, dac, usb)
        val gain = planGain(RequestedMode.BIT_PERFECT, hw, -18.5, PreampConfig(), null)
        val report = SignalPathBuilder.build(
            SignalPathInput(OutputKind.USB_DAC, "FLAC", source, decision, gain, deviceName = "Topping D10s",
                usbTransport = UsbTransport(highSpeed = true, sync = "asíncrono"), verification = BitPerfectVerification.VERIFIED),
        )
        assertTrue(report.isBitPerfect)
        assertEquals(
            "FLAC 24 bits / 96 kHz → Driver USB de Ondara → USB 2.0 isócrono asíncrono → Topping D10s 24/96 · " +
                "Volumen por hardware −18,5 dB · Bit-perfect verificado ✓",
            SignalPathBuilder.summary(report),
        )
    }

    @Test fun `ruta procesada dice en que etapa se pierde el bit-perfect`() {
        val source = pcm(44_100, 16)
        val gain = planGain(RequestedMode.PROCESSED_HQ, VolumeControl.Fixed, 0.0, PreampConfig(gainDb = 6.0), null)
        val decision = OutputPolicy.decide(OutputKind.USB_DAC, source, dac, usb, ProcessingRequest(digitalGainDb = gain.digitalGainDb))
        val report = SignalPathBuilder.build(SignalPathInput(OutputKind.USB_DAC, "FLAC", source, decision, gain))
        assertFalse(report.isBitPerfect)
        assertEquals(StageKind.PREAMP, report.bitPerfectLostAt?.kind)
        assertTrue(SignalPathBuilder.summary(report).endsWith("se pierde el bit-perfect en «Preamp digital +6,0 dB»"))
        assertTrue(report.stages.any { it.kind == StageKind.LIMITER })
    }
}
