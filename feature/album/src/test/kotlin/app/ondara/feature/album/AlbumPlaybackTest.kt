package app.ondara.feature.album

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.Resource
import app.ondara.core.model.Album
import app.ondara.core.model.AlbumPage
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Song
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AlbumPlaybackTest {
    @Test
    fun `el álbum conserva contexto orden e índice y delega la mezcla completa al reproductor`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val player = mockk<PlayerController>(relaxed = true)
        val catalog = mockk<CatalogRepository>()
        val tracks = listOf(Song("a", "A"), Song("b", "B"), Song("a", "A"))
        val page = AlbumPage(Album("disco", "Disco"), tracks)
        every { catalog.album("disco") } returns flowOf(Resource.Success(page, false))
        val library = mockk<LibraryRepository>(relaxed = true)
        every { library.isSaved(any()) } returns emptyFlow()
        every { library.isPinned(any()) } returns emptyFlow()
        val downloads = mockk<DownloadRepository>()
        every { downloads.downloads() } returns emptyFlow()
        val model = AlbumViewModel(catalog, player, downloads, mockk(), library)
        try {
            model.onEvent(AlbumEvent.Load("disco"))
            runCurrent()
            model.onEvent(AlbumEvent.Play(1))
            model.onEvent(AlbumEvent.Play(0, true))
            verify { player.play(tracks, 1, false, PlaybackContext("Álbum", "Disco")) }
            verify { player.play(tracks, 0, true, PlaybackContext("Álbum", "Disco")) }
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }
}
