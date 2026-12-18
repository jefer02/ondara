package app.ondara.feature.home

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PendingPlayback
import app.ondara.core.domain.PersonalRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.AccountsState
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomePlaybackTest {
    private val tracks = listOf(Song("a", "Uno"), Song("b", "Dos"), Song("c", "Tres"))
    private val items = tracks.map(MusicItem::SongItem)
    private val player = mockk<PlayerController>(relaxed = true)

    @Test
    fun `recientes ranking historial y ver todo usan la misma selección que Buscar y respetan Replay y catálogo`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = model()
        try {
            runCurrent()
            for (title in listOf("Escuchado recientemente", "Más escuchadas", "Más escuchado", "Historial")) {
                model.onEvent(HomeEvent.Open(items[1], HomeShelf(title, items = items)))
            }
            // El tema Spotify comunica únicamente la tarjeta elegida.
            model.onEvent(HomeEvent.Open(items[1], HomeShelf("Escuchado recientemente", items = listOf(items[1]))))
            verify(exactly = 5) { player.play(listOf(tracks[1]), 0, false, null) }
            verify(exactly = 5) { player.play(any(), any(), any(), any()) }
            model.onEvent(HomeEvent.Open(items[2], HomeShelf("Descubre", items = items)))
            model.onEvent(HomeEvent.PlayReplay)
            verify { player.play(tracks, 2, false, PlaybackContext("Inicio", "Descubre")) }
            verify { player.play(tracks, 0, false, PlaybackContext("Replay", "Tu Replay 2026")) }
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `si toco una canción antes de terminar el dado no vuelve a sonar su ganadora`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val model = model()
        try {
            runCurrent()
            model.onEvent(HomeEvent.RollDice(true))
            runCurrent()
            assertNotNull(model.state.value.randomRoll)
            model.onEvent(HomeEvent.Open(items[1], HomeShelf("Historial", items = items)))
            advanceUntilIdle()
            assertNull(model.state.value.randomRoll)
            assertNull(model.state.value.randomWinner)
            verify(exactly = 1) { player.play(any(), any(), any(), any()) }
            verify { player.play(listOf(tracks[1]), 0, false, null) }
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }

    private fun model(): HomeViewModel {
        val library = mockk<LibraryRepository>()
        every { library.favorites() } returns flowOf(tracks)
        every { library.playlists() } returns emptyFlow()
        every { library.history() } returns emptyFlow()
        every { library.recentItems() } returns flowOf(items)
        val catalog = mockk<CatalogRepository>()
        every { catalog.moods() } returns emptyFlow()
        every { catalog.home() } returns emptyFlow()
        every { catalog.news() } returns emptyFlow()
        val downloads = mockk<DownloadRepository>()
        every { downloads.downloads() } returns emptyFlow()
        val personal = mockk<PersonalRepository>()
        every { personal.home() } returns flowOf(PersonalHome(replay = tracks, replayYear = 2026))
        val accounts = mockk<AccountRepository>()
        every { accounts.accounts } returns MutableStateFlow(AccountsState())
        val settings = mockk<SettingsRepository>()
        every { settings.settings } returns emptyFlow()
        val pending = PendingPlayback()
        every { player.pendingPlayback } returns pending
        every { player.state } returns MutableStateFlow(PlayerState())
        every { player.play(any(), any(), any(), any()) } answers { pending.cancel() }
        return HomeViewModel(catalog, library, player, personal, accounts, settings, downloads, mockk())
    }
}
