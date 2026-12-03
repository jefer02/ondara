package app.ondara.feature.home

import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class HomeMochyTest {
    private val song = Song("a", "Otra frecuencia", listOf(ArtistRef("x", "Aurora")))

    @Test
    fun `el heroe muestra lo que suena, si no la ultima escuchada`() {
        assertNull(heroLabel(HomeUiState()))
        val recent = HomeUiState(recent = listOf(MusicItem.SongItem(song)))
        assertEquals("Continuar", heroLabel(recent))
        assertEquals(song, recent.heroSong)
        val other = song.copy(id = "b", title = "Luz")
        val playing = recent.copy(nowPlaying = other)
        assertEquals("En reproducción", heroLabel(playing))
        assertEquals(other, playing.heroSong)
    }

    @Test
    fun `titulo y progreso del heroe`() {
        assertEquals("Otra frecuencia - Aurora", heroTitle(song))
        assertEquals("Otra frecuencia", heroTitle(song.copy(artists = emptyList())))
        assertEquals(0f, heroProgress(0, 0, 500f))
        assertEquals(0.5f, heroProgress(0, 250, 500f))
        assertEquals(1f, heroProgress(0, 900, 500f))
        assertEquals(1f, heroProgress(2, 0, 500f))
    }
}
