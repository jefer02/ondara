package app.ondara.feature.playlist

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PendingPlayback
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.Resource
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.SyncRepository
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistPage
import app.ondara.core.model.Song
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaylistPlaybackTest {
    private val tracks = listOf(Song("a", "A"), Song("b", "B"), Song("c", "C"))
    private val context = PlaybackContext("Playlist", "Lista", "id")
    private val state = MutableStateFlow(PlayerState())
    private val player = mockk<PlayerController>(relaxed = true)
    private val catalog = mockk<CatalogRepository>()
    private val pending = PendingPlayback()

    @Test
    fun `una fila conserva contexto incluso con aleatorio activo y Reproducir vuelve al orden guardado`() = withPlaylist { model ->
        model.onEvent(PlaylistEvent.Play(2))
        state.value = PlayerState(queue = tracks, currentIndex = 1, shuffle = true, context = context)
        model.onEvent(PlaylistEvent.Play(0))
        model.onEvent(PlaylistEvent.PlayAll)
        model.onEvent(PlaylistEvent.ToggleShuffle)
        verifyOrder {
            player.play(tracks, 2, false, context)
            player.playShuffledFrom(tracks, 0, context)
            player.play(tracks, 0, false, context)
            player.toggleShuffle()
        }
    }

    @Test
    fun `después de vaciar la cola el botón vuelve a iniciar la colección`() = withPlaylist { model ->
        state.value = PlayerState(context = context, shuffle = true)
        model.onEvent(PlaylistEvent.ToggleShuffle)
        verify(exactly = 1) { player.play(tracks, 0, true, context) }
        verify(exactly = 0) { player.toggleShuffle() }
    }

    @Test
    fun `ambas cabeceras incluyen la última página y conservan las repeticiones`() = withPlaylist("primera") { model ->
        coEvery { catalog.playlistContinuation("primera") } returns (listOf(tracks.first()) to "última")
        coEvery { catalog.playlistContinuation("última") } returns (listOf(tracks.last()) to null)
        val all = tracks + tracks.first() + tracks.last()
        model.onEvent(PlaylistEvent.ToggleShuffle)
        assertEquals(all, model.state.first { it.continuation == null }.songs)
        model.onEvent(PlaylistEvent.Play(0, true))
        verify(exactly = 2) { player.play(all, 0, true, context) }
        verify(exactly = 0) { player.play(tracks, any(), any(), any()) }
    }

    @Test
    fun `activar en una cola parcial la completa sin reiniciar la canción`() = withPlaylist("más") { model ->
        state.value = PlayerState(queue = tracks, currentIndex = 1, context = context)
        val tail = listOf(tracks.last(), tracks.last())
        coEvery { catalog.playlistContinuation("más") } returns (tail to null)
        model.onEvent(PlaylistEvent.ToggleShuffle)
        model.state.first { it.continuation == null }
        verifyOrder {
            player.addToQueue(tail)
            player.toggleShuffle()
        }
        verify(exactly = 0) { player.play(any(), any(), any(), any()) }
    }

    @Test
    fun `una página lenta no pisa el toque posterior en la lista`() = withPlaylist("más") { model ->
        val reading = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        coEvery { catalog.playlistContinuation("más") } coAnswers {
            reading.complete(Unit)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                cancelled.complete(Unit)
            }
        }
        model.onEvent(PlaylistEvent.Play(0, true))
        reading.await()
        model.onEvent(PlaylistEvent.Play(2))
        cancelled.await()
        verify(exactly = 1) { player.play(tracks, 2, false, context) }
        verify(exactly = 0) { player.play(any(), any(), true, any()) }
    }

    @Test
    fun `un token repetido se detiene sin arrancar una cola parcial`() = withPlaylist("más") { model ->
        coEvery { catalog.playlistContinuation("más") } returns (tracks to "más")
        model.onEvent(PlaylistEvent.Play(0, true))
        assertTrue(model.effects.first() is PlaylistEffect.Message)
        verify(exactly = 0) { player.play(any(), any(), any(), any()) }
    }

    private fun withPlaylist(token: String? = null, test: suspend (PlaylistViewModel) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val library = mockk<LibraryRepository>(relaxed = true)
        every { library.playlist("id") } returns flowOf(null)
        every { library.isSaved(any()) } returns emptyFlow()
        every { library.isPinned(any()) } returns emptyFlow()
        val downloads = mockk<DownloadRepository>()
        every { downloads.downloads() } returns emptyFlow()
        val sync = mockk<SyncRepository>()
        every { sync.unmatched() } returns emptyFlow()
        val settings = mockk<SettingsRepository>()
        every { settings.settings } returns emptyFlow()
        val page = PlaylistPage(Playlist("id", "Lista"), tracks, token)
        every { catalog.playlist("id") } returns flowOf(Resource.Success(page, false))
        every { player.state } returns state
        every { player.pendingPlayback } returns pending
        every { player.play(any(), any(), any(), any()) } answers { pending.cancel() }
        val model = PlaylistViewModel(catalog, library, player, downloads, settings, mockk(), sync)
        try {
            model.onEvent(PlaylistEvent.Load("id"))
            runCurrent()
            test(model)
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }
}
