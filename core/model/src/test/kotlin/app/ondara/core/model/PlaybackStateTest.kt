package app.ondara.core.model

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** El transporte muestra pausa en cuanto hay reproducción pedida, aunque la canción siga cargando. */
class PlaybackStateTest {
    @Test
    fun `sonando o cargando cuenta como reproduciendo`() {
        assertFalse(PlayerState().isPlayingOrBuffering)
        assertTrue(PlayerState(isPlaying = true).isPlayingOrBuffering)
        assertTrue(PlayerState(isBuffering = true).isPlayingOrBuffering)
        assertFalse(PlayerState(isBuffering = true, error = "x").copy(isBuffering = false).isPlayingOrBuffering)
    }
}
