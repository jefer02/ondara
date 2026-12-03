package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GovernorPolicyTest {
    private val device = HardwareProfile(8L shl 30, false, 8, 0, 60f, false)
    private var now = 0L
    private fun policy(hz: Float = 60f, mode: String = "AUTO") =
        GovernorPolicy(device.copy(refreshHz = hz), null, mode) { now }

    @Test fun laSondaLimitaSoloPorEncimaDelUmbral() {
        val stable = SessionPerformance(PerformanceTier.LIGHT, 0f)
        for (probe in listOf(-1f, 0f, 20f)) assertEquals(PerformanceTier.FULL, initialTier(device, stable, probe))
        assertEquals(PerformanceTier.LIGHT, initialTier(device, stable, 20.1f))
        assertEquals(PerformanceTier.MINIMAL, initialTier(device.copy(lowRam = true), null, 90f))
    }

    @Test fun laSondaNuevaRespetaElModoManual() {
        val policy = policy(mode = "FULL")
        policy.blurProbeMeasured(35f)
        assertEquals(PerformanceTier.FULL, policy.status.tier)
        policy.configure("AUTO", 60f)
        assertEquals(PerformanceReason.BLUR_PROBE, policy.status.reason)
        assertEquals(PerformanceTier.LIGHT, policy.status.tier)
    }

    private fun window(policy: GovernorPolicy, startSeconds: Int, slow: Int, ms: Int = 35, active: Boolean = true) {
        now = startSeconds * SECOND
        if (active) policy.interaction()
        repeat(100) { i ->
            now += 10_000_000L
            policy.frame((if (i < slow) ms else 8) * 1_000_000L, i < slow, now)
        }
    }

    private fun finish(policy: GovernorPolicy, second: Int) {
        now = second * SECOND
        policy.interaction()
    }

    @Test fun establesYPicosAisladosMantienenElNivel() {
        val p = policy()
        window(p, 5, 0)
        window(p, 10, 2)
        window(p, 15, 100)
        window(p, 20, 0)
        finish(p, 25)
        assertEquals(PerformanceTier.FULL, p.status.tier)
        assertEquals(0f, p.status.jankPercent)
    }

    @Test fun bajaTrasDosVentanasYNoSeRecuperaDuranteLaSesion() {
        val p = policy()
        window(p, 5, 50)
        window(p, 10, 50)
        assertEquals(PerformanceTier.FULL, p.status.tier)
        finish(p, 15)
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
        assertEquals(PerformanceReason.JANK, p.status.reason)
        window(p, 15, 0)
        finish(p, 20)
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
    }

    @Test fun presupuestoSegunRefresco() {
        val p = policy(120f)
        window(p, 5, 30, 14)
        window(p, 10, 30, 14)
        finish(p, 15)
        assertEquals(8.333f, p.status.frameBudgetMs, 0.001f)
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
    }

    @Test fun sinInteraccionOConUnaVentanaVaciaSeRompeLaRacha() {
        val p = policy()
        window(p, 5, 100)
        window(p, 10, 100, active = false)
        window(p, 15, 100)
        window(p, 25, 100)
        finish(p, 30)
        assertEquals(PerformanceTier.FULL, p.status.tier)
    }

    @Test fun descartaArranqueFrioYMedioSegundoDeNavegacion() {
        val p = policy()
        window(p, 0, 100)
        now = 5 * SECOND
        p.interaction()
        p.navigated()
        p.frame(100_000_000, true, now + 499_999_999, "Inicio")
        assertNull(p.jankScreen)
        p.frame(8_000_000, false, now + 500_000_000)
        finish(p, 10)
        assertEquals(8f, p.status.p95FrameMs)
        assertEquals(0f, p.session()?.jankPercent)
    }

    @Test fun histeresisRespetaElTechoYPruebaUnSoloEscalon() {
        val stable = SessionPerformance(PerformanceTier.MINIMAL, 4.99f)
        assertEquals(PerformanceTier.LIGHT, initialTier(device, stable))
        assertEquals(PerformanceTier.MINIMAL, initialTier(device, stable.copy(jankPercent = 5f)))
        assertEquals(PerformanceTier.MINIMAL, initialTier(device.copy(ramBytes = 2L shl 30), stable))
        assertEquals(PerformanceTier.MINIMAL, initialTier(device.copy(lowRam = true), null))
        assertEquals(PerformanceTier.LIGHT, initialTier(device.copy(lowEnd = true), null))
    }

    @Test fun a120HzElPercentilIncluyeLaVentanaEntera() {
        val p = policy(120f)
        for (second in listOf(5, 10)) {
            now = second * SECOND
            p.interaction()
            repeat(600) { index ->
                now += 8_000_000
                val jank = index < 120
                p.frame(if (jank) 12_600_000 else 8_000_000, jank, now)
            }
        }
        finish(p, 15)
        // El p95 real supera 12,5 ms aunque su cubeta se muestre como 12 ms.
        assertEquals(12f, p.status.p95FrameMs)
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
    }

    @Test fun enGamaBajaUnaVentanaGraveBastaYUnaLeveNo() {
        val low = GovernorPolicy(device.copy(lowEnd = true), null, "AUTO") { now }
        assertEquals(PerformanceTier.LIGHT, low.status.tier)
        window(low, 5, 20) // leve: una sola ventana no basta
        window(low, 10, 0)
        finish(low, 15)
        assertEquals(PerformanceTier.LIGHT, low.status.tier)
        window(low, 15, 50) // grave: baja al cerrar esta ventana
        finish(low, 20)
        assertEquals(PerformanceTier.MINIMAL, low.status.tier)
    }

    @Test fun exigeAmbosUmbralesEstrictos() {
        val p = policy()
        window(p, 5, 15)
        window(p, 10, 15)
        window(p, 15, 100, 25)
        window(p, 20, 100, 25)
        finish(p, 25)
        assertEquals(PerformanceTier.FULL, p.status.tier)
    }

    @Test fun laMediaDeSesionPonderaLosFotogramasYExcluyeVentanasPasivas() {
        val p = policy()
        window(p, 5, 100, active = false)
        window(p, 10, 0)
        now = 15 * SECOND
        p.interaction()
        repeat(25) { p.frame(35_000_000, true, ++now, "Ajustes") }
        p.powerSave(true)
        p.resetWindow()
        assertEquals(SessionPerformance(PerformanceTier.FULL, 20f), p.session())
        assertEquals("Ajustes", p.status.jankScreen)
    }

    @Test fun desactivadoSoloCedeAlLimiteTermico() {
        val p = policy(mode = "FULL")
        window(p, 5, 100)
        window(p, 10, 100)
        finish(p, 15)
        p.powerSave(true)
        assertEquals(PerformanceTier.FULL, p.status.tier)
        p.thermalSevere(true)
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
        assertEquals(PerformanceReason.THERMAL, p.status.reason)
        p.thermalSevere(false)
        assertEquals(PerformanceTier.FULL, p.status.tier)
    }

    @Test fun ahorroYTemperaturaSonTemporales() {
        val p = policy()
        p.powerSave(true)
        p.thermalSevere(true)
        assertEquals(PerformanceTier.MINIMAL, p.status.tier)
        p.thermalSevere(false)
        assertEquals(PerformanceReason.POWER_SAVER, p.status.reason)
        p.powerSave(false)
        assertEquals(PerformanceTier.FULL, p.status.tier)
    }

    @Test fun siempreActivoPuedeBajarAMinimo() {
        val p = policy(mode = "LITE")
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
        window(p, 5, 100)
        window(p, 10, 100)
        finish(p, 15)
        assertEquals(PerformanceTier.MINIMAL, p.status.tier)
    }

    @Test fun percentilYPorcentajeDescuentanFramesExpulsados() {
        val stats = FrameStats(20)
        stats.add(200_000_000, true)
        repeat(19) { stats.add(8_999_999, false) }
        assertEquals(8f, stats.p95Ms())
        assertEquals(5f, stats.jankPercent())
        stats.add(12_000_000, false)
        assertEquals(0f, stats.jankPercent())
        repeat(2) { stats.add(999_000_000, true) }
        assertEquals(100f, stats.p95Ms())
    }

    private companion object { const val SECOND = 1_000_000_000L }
}
