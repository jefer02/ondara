package app.ondara.core.domain.audio.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class InternalOutputsTest {
    private val cd = PcmFormat(44_100, 2, SampleEncoding.INT16)
    private val hiRes = PcmFormat(96_000, 2, SampleEncoding.FLOAT32, 24)
    private val speaker = InternalProbe(OutputKind.SPEAKER, "Altavoz", mixerRateHz = 48_000)
    private fun config(kind: OutputKind) = OutputConfig.defaultFor(kind)

    @Test
    fun `salida directa confirmada a la frecuencia de la fuente y sin procesamiento da DIRECT`() {
        val probe = InternalProbe(OutputKind.WIRED, "Cable", setOf(44_100, 48_000, 96_000), 48_000, directForSource = true)
        val route = InternalOutputs.route(probe, hiRes, config(OutputKind.WIRED), effectsActive = false)
        assertEquals(OutputMode.DIRECT, route.decision.mode)
        assertEquals(96_000, route.decision.outputFormat.sampleRateHz)
        assertFalse(route.dsp)
    }

    @Test
    fun `sin salida directa re-muestrea Ondara a la frecuencia del mezclador con limitador y sin dither`() {
        val route = InternalOutputs.route(speaker, cd, config(OutputKind.SPEAKER), effectsActive = false)
        assertEquals(OutputMode.PROCESSED, route.decision.mode)
        assertEquals(48_000, route.decision.resampleToHz)
        assertEquals(48_000, route.decision.outputFormat.sampleRateHz)
        assertEquals(SampleEncoding.FLOAT32, route.decision.outputFormat.encoding)
        assertNull(route.decision.ditherBits)
        assertTrue(route.dsp)
        assertTrue(route.gain.limiter)
    }

    @Test
    fun `todo neutro y la fuente ya a la frecuencia del mezclador es bypass real`() {
        val route = InternalOutputs.route(speaker, cd.copy(sampleRateHz = 48_000), config(OutputKind.SPEAKER), effectsActive = false)
        assertFalse(route.dsp)
        assertNull(route.decision.resampleToHz)
        assertEquals(OutputMode.SYSTEM, route.decision.mode)
    }

    @Test
    fun `preamp positivo arma la cadena aunque no haga falta SRC`() {
        val boosted = config(OutputKind.SPEAKER).copy(preamp = PreampConfig(gainDb = 6.0))
        val route = InternalOutputs.route(speaker, cd.copy(sampleRateHz = 48_000), boosted, effectsActive = false)
        assertTrue(route.dsp)
        assertEquals(6.0, route.gain.digitalGainDb)
        assertTrue(route.gain.limiter)
        assertEquals(OutputMode.PROCESSED, route.decision.mode)
    }

    @Test
    fun `con EQ o saltar silencios no se arma la etapa y la ruta no se atribuye un SRC que no hace`() {
        val route = InternalOutputs.route(speaker, cd, config(OutputKind.SPEAKER), effectsActive = true)
        assertFalse(route.dsp)
        assertNull(route.decision.resampleToHz)
        assertEquals(OutputMode.SYSTEM, route.decision.mode)
    }

    @Test
    fun `sin la biblioteca nativa se queda la ruta del sistema`() {
        val route = InternalOutputs.route(speaker, cd, config(OutputKind.SPEAKER), effectsActive = false, dspAvailable = false)
        assertFalse(route.dsp)
        assertEquals(OutputMode.SYSTEM, route.decision.mode)
    }

    @Test
    fun `Bluetooth nunca es directo ni bit a bit aunque se pida`() {
        val asked = listOf(RequestedMode.BIT_PERFECT, RequestedMode.DIRECT_AUTO, RequestedMode.PROCESSED_HQ)
        for (mode in asked) for (direct in listOf(true, false)) {
            val probe = InternalProbe(OutputKind.BLUETOOTH, "Auriculares", setOf(48_000), 48_000, directForSource = direct)
            val route = InternalOutputs.route(probe, hiRes, config(OutputKind.BLUETOOTH).copy(mode = mode), effectsActive = false)
            assertNotEquals(OutputMode.BIT_PERFECT, route.decision.mode)
            assertNotEquals(OutputMode.DIRECT, route.decision.mode)
            val report = InternalOutputs.report(route, "FLAC", hiRes, effectsActive = false)
            assertFalse(report.isBitPerfect)
            assertTrue(report.stages.any { it.kind == StageKind.BLUETOOTH_CODEC && it.label == "Códec gestionado por el sistema" })
        }
    }

    @Test
    fun `Bluetooth re-muestrea solo hacia una frecuencia de enlace conocida`() {
        val known = InternalProbe(OutputKind.BLUETOOTH, "Auriculares", setOf(44_100), 48_000)
        val route = InternalOutputs.route(known, hiRes, config(OutputKind.BLUETOOTH), effectsActive = false)
        assertEquals(44_100, route.decision.resampleToHz)
        assertTrue(route.dsp)
        assertEquals(LossReason.BLUETOOTH, route.decision.loss)

        val unknown = InternalProbe(OutputKind.BLUETOOTH, "Auriculares", emptySet(), 48_000)
        val plain = InternalOutputs.route(unknown, cd, config(OutputKind.BLUETOOTH), effectsActive = false)
        assertNull(plain.decision.resampleToHz)
        assertFalse(plain.dsp)
        assertEquals(LossReason.BLUETOOTH, plain.decision.loss)
    }

    @Test
    fun `la ruta procesada en el altavoz informa el SRC propio y el mezclador a la misma frecuencia`() {
        val route = InternalOutputs.route(speaker, cd, config(OutputKind.SPEAKER), effectsActive = false)
        val summary = SignalPathBuilder.summary(InternalOutputs.report(route, "MP3", cd, effectsActive = false))
        assertTrue("Re-muestreo de Ondara 44,1 → 48 kHz" in summary, summary)
        assertTrue("Mezclador de Android 48 kHz" in summary, summary)
        assertTrue("Limitador true-peak" in summary, summary)
    }

    @Test
    fun `el mezclador conserva la ruta limpia y la etapa indica si altera muestras`() {
        val base = SignalPathReport(listOf(SignalStage(StageKind.SOURCE, "PCM")), OutputMode.DIRECT)
        for (mode in listOf(OutputMode.DIRECT, OutputMode.BIT_PERFECT)) {
            val clean = base.copy(mode = mode)
            assertEquals(clean, SignalPathBuilder.withMixer(clean, active = true))
            assertEquals(clean, SignalPathBuilder.withOverlap(clean, active = true))
        }
        val system = base.copy(mode = OutputMode.SYSTEM)
        assertFalse(SignalPathBuilder.withMixer(system, active = true, altersSamples = false).stages.last().altersSamples)
        assertEquals("Mezclador de sonido", SignalPathBuilder.withMixer(system, active = true).bitPerfectLostAt?.label)
    }
}
