package app.ondara

import app.ondara.core.domain.VideoModeState
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WindowLayoutTest {
    @Test
    fun `la política responde al ancho y al alto disponibles y conserva el nivel mínimo`() {
        assertEquals(WindowLayout(true, false, PerformanceTier.LIGHT), windowLayout(300f, 400f, PerformanceTier.FULL))
        assertEquals(WindowLayout(false, false, PerformanceTier.FULL), windowLayout(400f, 700f, PerformanceTier.FULL))
        assertEquals(WindowLayout(false, true, PerformanceTier.LIGHT), windowLayout(700f, 400f, PerformanceTier.FULL))
        assertEquals(WindowLayout(false, true, PerformanceTier.FULL), windowLayout(2560f, 1600f, PerformanceTier.FULL))
        assertEquals(PerformanceTier.MINIMAL, windowLayout(300f, 400f, PerformanceTier.MINIMAL).tier)
    }

    @Test
    fun `PiP requiere un vídeo iniciado de la pista que está sonando`() {
        val playback = PlayerState(queue = listOf(Song("v", "Vídeo")), currentIndex = 0, isPlaying = true)
        val video = VideoModeState.Playing("v")
        assertTrue(canEnterPip(playback, video))
        assertFalse(canEnterPip(playback.copy(isPlaying = false), video))
        assertFalse(canEnterPip(playback.copy(currentIndex = -1), video))
        assertFalse(canEnterPip(playback, VideoModeState.Playing("anterior")))
        assertFalse(canEnterPip(playback, VideoModeState.Off))
        assertFalse(canEnterPip(playback, VideoModeState.Loading("v")))
    }
}
