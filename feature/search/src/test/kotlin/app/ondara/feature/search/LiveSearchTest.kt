package app.ondara.feature.search

import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.Resource
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.LiveSuggestions
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.SearchFilter
import app.ondara.core.model.Song
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveSearchTest {
    private val song = Song("a1", "Amor Prohibido", listOf(ArtistRef(null, "Selena")), videoType = MusicVideoType.SONG)

    private fun model(catalog: CatalogRepository): SearchViewModel {
        val library = mockk<LibraryRepository>(relaxed = true)
        every { catalog.moods() } returns flowOf(Resource.Success(emptyList(), fromCache = false))
        every { library.searchHistory() } returns flowOf(emptyList())
        every { library.recentSearchItems() } returns flowOf(emptyList())
        return SearchViewModel(catalog, library, mockk<PlayerController>(relaxed = true), NoProviders)
    }

    @Test
    fun `debounce de 200 ms, consulta normalizada y cache LRU`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val catalog = mockk<CatalogRepository>()
            coEvery { catalog.liveSuggestions(any()) } returns LiveSuggestions(listOf("amor prohibido"), listOf(MusicItem.SongItem(song)))
            val vm = model(catalog)
            val input = MutableSharedFlow<String>()
            val out = mutableListOf<LiveSuggestions>()
            backgroundScope.launch { vm.liveSuggestions(input).toList(out) }
            runCurrent()
            input.emit("a"); advanceTimeBy(50)
            input.emit("am"); advanceTimeBy(50)
            input.emit("amor  pro"); advanceTimeBy(250)
            coVerify(exactly = 1) { catalog.liveSuggestions(any()) }
            coVerify { catalog.liveSuggestions("amor pro") }
            // Misma consulta normalizada ("Amor Pro") → distinctUntilChanged no repite.
            input.emit("Amor Pro"); advanceTimeBy(250)
            input.emit("x"); advanceTimeBy(250)
            // Vuelve a una consulta ya vista: sale de la caché LRU, sin red.
            input.emit("amor pro"); advanceTimeBy(250)
            coVerify(exactly = 2) { catalog.liveSuggestions(any()) }
            assertEquals(song, (out.last().items.single() as MusicItem.SongItem).song)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `una consulta nueva cancela la peticion anterior`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val catalog = mockk<CatalogRepository>()
            val slow = CompletableDeferred<LiveSuggestions>()
            var cancelled = false
            coEvery { catalog.liveSuggestions("lenta") } coAnswers {
                try { slow.await() } catch (e: kotlinx.coroutines.CancellationException) { cancelled = true; throw e }
            }
            coEvery { catalog.liveSuggestions("rapida") } returns LiveSuggestions(listOf("rapida"))
            val vm = model(catalog)
            val input = MutableSharedFlow<String>()
            val out = mutableListOf<LiveSuggestions>()
            backgroundScope.launch { vm.liveSuggestions(input).toList(out) }
            runCurrent()
            input.emit("lenta"); advanceTimeBy(250)
            input.emit("rapida"); advanceTimeBy(250)
            assertTrue(cancelled)
            assertEquals(listOf(listOf("rapida")), out.map { it.queries })
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `un artista que coincide claramente sale primero como tarjeta`() {
        val artist = MusicItem.ArtistItem(Artist("UC1", "Selena"))
        val items = listOf(MusicItem.SongItem(song), MusicItem.SongItem(song.copy(id = "a2", title = "Como la flor")), artist)
        val rows = searchResults(items, SearchFilter.ALL, "  SELENA ").rows
        assertTrue(rows.first().hero)
        assertEquals(artist, rows.first().item)
        assertEquals(1, rows.count { it.item == artist })
        assertEquals("Resultado principal", rows[1].heading)
        assertTrue(searchResults(items, SearchFilter.ALL, "selena amor").rows.none { it.hero })
    }
}
