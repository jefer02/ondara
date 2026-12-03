package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoPlanTest {
    private fun plan(
        tier: PerformanceTier, hw: Boolean = true, hd: Boolean = true, lowEnd: Boolean = false, wifi: Boolean = true, videoMode: Boolean = false,
    ) = videoPlan(tier, hw, hd, lowEnd, wifi, videoMode)

    @Test fun `FULL conserva dos ranuras sin topes aunque haya modo vídeo o no haya hardware`() {
        for (p in listOf(plan(PerformanceTier.FULL), plan(PerformanceTier.FULL, hw = false, videoMode = true, wifi = false))) {
            assertTrue(p.enabled); assertEquals(2, p.slots); assertFalse(p.hardwareOnly)
            assertEquals(Int.MAX_VALUE, p.maxHeight); assertEquals(Int.MAX_VALUE, p.maxFps); assertTrue(p.preload)
        }
    }

    @Test fun `LIGHT conserva el vídeo con una ranura, hardware y 30 fps`() {
        val p = plan(PerformanceTier.LIGHT)
        assertTrue(p.enabled); assertEquals(1, p.slots); assertTrue(p.hardwareOnly); assertEquals(30, p.maxFps)
        assertEquals(720, p.maxHeight)
    }

    @Test fun `LIGHT baja a 540p sin 720p por hardware`() {
        assertEquals(540, plan(PerformanceTier.LIGHT, hd = false).maxHeight)
    }

    @Test fun `LIGHT en gama baja conserva los clips a 480p con una ranura por hardware`() {
        val p = plan(PerformanceTier.LIGHT, lowEnd = true)
        assertTrue(p.enabled); assertEquals(1, p.slots); assertTrue(p.hardwareOnly)
        assertEquals(480, p.maxHeight); assertEquals(30, p.maxFps); assertTrue(p.preload)
        assertFalse(plan(PerformanceTier.LIGHT, lowEnd = true, wifi = false).preload)
    }

    @Test fun `LIGHT precarga solo con Wi-Fi`() {
        assertTrue(plan(PerformanceTier.LIGHT, wifi = true).preload)
        assertFalse(plan(PerformanceTier.LIGHT, wifi = false).preload)
    }

    @Test fun `LIGHT libera el canvas con el modo vídeo o sin decodificador por hardware`() {
        assertFalse(plan(PerformanceTier.LIGHT, videoMode = true).enabled)
        assertFalse(plan(PerformanceTier.LIGHT, hw = false).enabled)
    }

    @Test fun `MINIMAL conserva los clips a 480p sin precargar nunca`() {
        assertFalse(plan(PerformanceTier.MINIMAL).enabled)
        val p = videoPlan(PerformanceTier.MINIMAL, true, true, false, true, false, videoExplicitlyEnabled = true)
        assertTrue(p.enabled); assertEquals(1, p.slots); assertTrue(p.hardwareOnly)
        assertEquals(480, p.maxHeight); assertFalse(p.preload)
        assertFalse(plan(PerformanceTier.MINIMAL, videoMode = true).enabled)
        assertFalse(plan(PerformanceTier.MINIMAL, hw = false).enabled)
    }
}
