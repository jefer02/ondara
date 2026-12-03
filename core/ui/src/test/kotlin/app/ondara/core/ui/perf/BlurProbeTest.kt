package app.ondara.core.ui.perf

import app.ondara.core.ui.perf.BlurProbe.Device
import app.ondara.core.ui.perf.BlurProbe.Probe
import app.ondara.core.ui.perf.BlurProbe.Verdict
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BlurProbeTest {
    private val modern = Device(sdk = 34, soc = "qualcomm sm8550", socLabel = "Qualcomm SM8550", lowRam = false, refreshHz = 120f)

    @Test fun smoothRunIsFine() {
        val result = BlurProbe.decide(modern, Probe(frames = 240, slowFrames = 4, averageFrameMs = 8.4f, refreshHz = 120f))
        assertEquals(Verdict.FINE, result.verdict)
        assertEquals("Medido: Qualcomm SM8550 · 1% fotogramas lentos a 120 Hz", result.summary)
    }

    @Test fun manySlowFramesIsLaggy() {
        val result = BlurProbe.decide(modern, Probe(frames = 200, slowFrames = 60, averageFrameMs = 9f, refreshHz = 120f))
        assertEquals(Verdict.LAGGY, result.verdict)
    }

    @Test fun slowAverageIsLaggy() {
        assertEquals(Verdict.LAGGY, BlurProbe.decide(modern, Probe(100, 5, 12f, 120f)).verdict)
    }

    @Test fun tooFewFramesIsNotEvidence() {
        assertEquals(Verdict.FINE, BlurProbe.decide(modern, Probe(10, 9, 30f, 120f)).verdict)
    }

    @Test fun beforeAndroid12NothingToDisable() {
        assertEquals(Verdict.NOT_APPLICABLE, BlurProbe.decide(modern.copy(sdk = 30), null).verdict)
    }

    @Test fun lowRamAndKnownChips() {
        assertEquals(Verdict.LAGGY, BlurProbe.decide(modern.copy(lowRam = true), null).verdict)
        assertEquals(Verdict.LAGGY, BlurProbe.decide(modern.copy(soc = "mediatek mt6781"), null).verdict)
        val g99 = modern.copy(soc = "mediatek mt6789")
        assertEquals(Verdict.FINE, BlurProbe.decide(g99, Probe(200, 60, 20f, 60f)).verdict)
        assertEquals(Verdict.LAGGY, BlurProbe.decide(g99, Probe(200, 120, 20f, 60f)).verdict)
    }

    @Test fun recorderSkipsWarmupAndCountsSlowIntervals() {
        val recorder = FrameProbeRecorder(60f)
        var t = 0L
        repeat(30) { recorder.onFrame(t); t += 16_666_667L } // 0–500 ms: arranque
        repeat(50) { recorder.onFrame(t); t += 16_666_667L }
        repeat(10) { recorder.onFrame(t); t += 50_000_000L }
        val probe = recorder.result()
        assertTrue(probe.frames in 60..66, "frames=${probe.frames}")
        assertTrue(probe.slowFrames in 9..10, "slow=${probe.slowFrames}")
    }
}
