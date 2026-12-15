package app.ondara.feature.home

import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest

class HomeMochyTest {
    @Test
    fun `el carrusel espera cuatro segundos y vuelve a la primera diapositiva`() = runTest {
        assertEquals(0, awaitCarouselAdvance(2, 3))
        assertEquals(4_000L, testScheduler.currentTime)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `un deslizamiento reinicia la cuenta desde la nueva diapositiva`() = runTest {
        val original = async { awaitCarouselAdvance(0, 3) }
        advanceTimeBy(3_000)
        original.cancel()
        val afterSwipe = async { awaitCarouselAdvance(1, 3) }
        advanceTimeBy(3_999)
        assertTrue(original.isCancelled)
        assertFalse(afterSwipe.isCompleted)
        assertEquals(2, afterSwipe.await())
        assertEquals(7_000L, testScheduler.currentTime)
    }

    @Test
    fun `el carrusel cancela la cuenta cuando deja de estar disponible`() {
        assertTrue(carouselCanAdvance(2, true, true, false, false, false))
        assertFalse(carouselCanAdvance(1, true, true, false, false, false))
        assertFalse(carouselCanAdvance(2, false, true, false, false, false))
        assertFalse(carouselCanAdvance(2, true, false, false, false, false))
        assertFalse(carouselCanAdvance(2, true, true, true, false, false))
        assertFalse(carouselCanAdvance(2, true, true, false, true, false))
        assertFalse(carouselCanAdvance(2, true, true, false, false, true))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `la cuenta se cancela al pausar y empieza despues de la transicion`() = runTest {
        val pages = MutableStateFlow<Int?>(0)
        val advances = mutableListOf<Int>()
        backgroundScope.launch {
            observeCarouselCountdown(pages, 3, onCounting = {}) { advances.add(it) }
        }
        runCurrent()
        advanceTimeBy(3_999)
        pages.value = null
        runCurrent()
        advanceTimeBy(1_150)
        assertTrue(advances.isEmpty())
        pages.value = 1
        runCurrent()
        advanceTimeBy(3_999)
        assertTrue(advances.isEmpty())
        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf(2), advances)
        assertEquals(9_149L, testScheduler.currentTime)
    }

    @Test
    fun `el desenfoque es simétrico y está acotado`() {
        assertEquals(0f, carouselBlurFraction(0f))
        assertEquals(.5f, carouselBlurFraction(-.5f))
        assertEquals(1f, carouselBlurFraction(2f))
    }

    private val song = Song("a", "Otra frecuencia", listOf(ArtistRef("x", "Aurora")))

    @Test
    fun `la cola aleatoria combina historial favoritas y biblioteca sin repetir ids`() {
        val favorite = song.copy(id = "favorita")
        val local = song.copy(id = Song.LOCAL_PREFIX + "archivo")
        val server = song.copy(id = "srv.servidor:a")
        val catalog = song.copy(id = "sugerida")
        val state = HomeUiState(
            randomHistory = listOf(song),
            randomFavorites = listOf(song, favorite),
            randomLibrary = listOf(local),
            randomDownloads = listOf(server),
            shelves = listOf(HomeShelf("Descubre", items = listOf(MusicItem.SongItem(catalog)))),
        )
        assertEquals(setOf(song, favorite, local, server), state.randomPool().toSet())
        assertEquals(4, state.randomPool().size)
        assertEquals(setOf(song, favorite, local, server, catalog), state.copy(randomHistory = emptyList()).randomPool().toSet())
    }

    @Test
    fun `el carrete enlaza el ultimo puesto con el primero y aterriza en la ganadora`() {
        assertEquals(-1f, reelDistance(9, 0f, 10))
        assertEquals(1f, reelDistance(0, 9f, 10))
        assertEquals(0f, reelDistance(0, 30f, 10))
    }

    @Test
    fun `el heroe muestra lo que suena, si no la ultima escuchada`() {
        assertNull(heroLabel(HomeUiState()))
        val recent = HomeUiState(recent = listOf(MusicItem.SongItem(song)))
        assertEquals("Continuar", heroLabel(recent))
        assertEquals(song, recent.heroSong)
        val other = song.copy(id = "b", title = "Luz")
        val paused = recent.copy(nowPlaying = other)
        assertEquals("Continuar", heroLabel(paused))
        assertEquals(other, paused.heroSong)
        val playing = paused.copy(isPlaying = true)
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
