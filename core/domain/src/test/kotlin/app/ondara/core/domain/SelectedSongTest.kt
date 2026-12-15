package app.ondara.core.domain

import app.ondara.core.model.Song
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Test

class SelectedSongTest {
    @Test
    fun `seleccionar la entrada de historial entrega solo esa pista y usa el contexto extensible de búsqueda`() {
        val player = mockk<PlayerController>(relaxed = true)
        val history = listOf(Song("uno", "Uno"), Song("dos", "Dos"), Song("tres", "Tres"))
        player.playSelectedSong(history[1])
        verify(exactly = 1) { player.play(listOf(history[1]), 0, false, null) }
    }
}
