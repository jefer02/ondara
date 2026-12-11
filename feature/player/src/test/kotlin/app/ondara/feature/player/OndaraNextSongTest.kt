package app.ondara.feature.player

import app.ondara.core.model.PlayerState
import app.ondara.core.model.RepeatMode
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class OndaraNextSongTest {
    private val first = Song("primera", "Primera")
    private val second = Song("segunda", "Segunda")
    private val queue = PlayerState(queue = listOf(first, second), currentIndex = 0)

    @Test
    fun `muestra la pista que sigue en el orden efectivo de la cola`() {
        assertEquals(second, upNext(queue.copy(shuffle = true))?.song)
        assertNull(upNext(queue.copy(currentIndex = 1)))
        assertNull(upNext(PlayerState()))
    }

    @Test
    fun `la repetición sigue la pista actual o vuelve al inicio`() {
        assertEquals(second, upNext(queue.copy(currentIndex = 1, repeatMode = RepeatMode.ONE))?.song)
        assertEquals(first, upNext(queue.copy(currentIndex = 1, repeatMode = RepeatMode.ALL))?.song)
        assertEquals(first, upNext(queue.copy(queue = listOf(first), repeatMode = RepeatMode.ALL))?.song)
    }
}
