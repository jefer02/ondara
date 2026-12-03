package app.ondara.core.domain.audio.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VolumePlanTest {
    private val hw = VolumeControl.Hardware(minDb = -127.0, maxDb = 0.0, resolutionDb = 0.5, hasMute = true)
    private val hwBoost = hw.copy(maxDb = 6.0)

    @Test fun `curva perceptual con pasos finos arriba y grandes abajo`() {
        val curve = VolumeCurve()
        assertEquals(38, curve.maxStep)
        assertEquals(0.0, curve.dbAt(38))
        assertEquals(-1.0, curve.dbAt(37))
        assertEquals(-24.0, curve.dbAt(14))
        assertEquals(-26.0, curve.dbAt(13))
        assertEquals(-40.0, curve.dbAt(6))
        assertEquals(-45.0, curve.dbAt(5))
        assertEquals(-65.0, curve.dbAt(1))
        assertEquals(Double.NEGATIVE_INFINITY, curve.dbAt(0))
        for (step in 1..curve.maxStep) assertEquals(step, curve.stepFor(curve.dbAt(step)))
        assertEquals(0, curve.stepFor(Double.NEGATIVE_INFINITY))
    }

    @Test fun `dB a unidades UAC de 1 sobre 256 con redondeo a la resolucion del DAC`() {
        assertEquals(-18 * 256 - 128, VolumeDb.toUac(-18.5))
        assertEquals(-18.5, VolumeDb.fromUac(-4736))
        assertEquals(Double.NEGATIVE_INFINITY, VolumeDb.fromUac(VolumeDb.UAC_SILENCE))
        // Resolución 0,5 dB desde −127: −18,3 → −18,5 y −18,2 → −18,0.
        assertEquals(-18.5, hw.quantizeDb(-18.3))
        assertEquals(-18.0, hw.quantizeDb(-18.2))
        assertEquals(0.0, hw.quantizeDb(3.0))
        assertEquals(-127.0, hw.quantizeDb(-200.0))
        // Resolución rara (1/256 · 3): el resultado siempre es múltiplo desde el mínimo.
        val odd = VolumeControl.Hardware(-10.0, 0.0, 3 / 256.0, false)
        val units = odd.toUacUnits(-5.0)
        assertEquals(0, (units - VolumeDb.toUac(-10.0)) % 3)
    }

    @Test fun `arranque en nivel seguro`() {
        assertEquals(-30.0, safeStartDb(null, -30.0, hw))
        assertEquals(-30.0, safeStartDb(-6.0, -30.0, hw))
        assertEquals(-42.0, safeStartDb(-42.0, -30.0, hw))
        assertEquals(-42.5, safeStartDb(-42.3, -30.0, hw))
    }

    @Test fun `preamp por hardware conserva el bit-perfect si el RANGE lo permite`() {
        val plan = planGain(RequestedMode.BIT_PERFECT, hwBoost, -10.0, PreampConfig(gainDb = 6.0), null)
        assertEquals(-4.0, plan.hardwareDb)
        assertEquals(0.0, plan.digitalGainDb)
        assertFalse(plan.altersSamples)
        assertFalse(plan.limiter)
    }

    @Test fun `preamp sin ganancia por hardware va a digital con limitador`() {
        val plan = planGain(RequestedMode.PROCESSED_HQ, hw, -3.0, PreampConfig(gainDb = 6.0), null)
        // 0 dB de máximo: −3 + 6 = +3 → el DAC se queda en 0 y los 3 dB que sobran van a digital.
        assertEquals(0.0, plan.hardwareDb)
        assertEquals(3.0, plan.digitalGainDb)
        assertTrue(plan.limiter)
        val digital = planGain(RequestedMode.PROCESSED_HQ, VolumeControl.Fixed, 0.0, PreampConfig(gainDb = 6.0), null)
        assertNull(digital.hardwareDb)
        assertEquals(6.0, digital.digitalGainDb)
        assertTrue(digital.limiter)
    }

    @Test fun `en bit-perfect nunca se aplica en silencio una ganancia digital`() {
        val clipped = planGain(RequestedMode.BIT_PERFECT, hw, -3.0, PreampConfig(gainDb = 6.0), null)
        assertEquals(0.0, clipped.digitalGainDb)
        assertEquals(1, clipped.notes.size)
        val rg = planGain(RequestedMode.BIT_PERFECT, VolumeControl.Fixed, 0.0, PreampConfig(), ReplayGainInfo(-7.0, 0.9))
        assertEquals(0.0, rg.digitalGainDb)
        assertTrue(rg.notes.single().startsWith("ReplayGain desactivado"))
    }

    @Test fun `ReplayGain por hardware en bit-perfect y con prevencion de recorte por el pico`() {
        val plan = planGain(RequestedMode.BIT_PERFECT, hw, -20.0, PreampConfig(), ReplayGainInfo(-6.5, 0.98))
        assertEquals(-26.5, plan.hardwareDb)
        assertEquals(0.0, plan.digitalGainDb)
        // +8 dB con pico 0,5 (−6,02 dBFS) y techo −1 → como mucho +5,02 dB.
        val limited = planGain(RequestedMode.PROCESSED_HQ, VolumeControl.Fixed, 0.0, PreampConfig(), ReplayGainInfo(8.0, 0.5))
        assertEquals(5.021, limited.digitalGainDb, 1e-3)
    }

    @Test fun `volumen por software solo cuando se elige y el preamp automatico del EQ resta`() {
        val sw = planGain(RequestedMode.PROCESSED_HQ, VolumeControl.SoftwareHQ(), -12.0, PreampConfig(), null, eqAutoPreampDb = -4.5)
        assertEquals(-12.0, sw.softwareVolumeDb)
        assertEquals(-4.5, sw.digitalGainDb)
        assertFalse(sw.limiter)
    }
}
