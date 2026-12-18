package app.ondara.feature.library

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.PlayerController
import app.ondara.core.model.Song
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryPlaybackTest {
    @Test
    fun `una fila del historial solo reproduce la canción elegida`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val player = mockk<PlayerController>(relaxed = true)
        val model = LibraryViewModel(mockk(), mockk(), mockk(), player, mockk(), mockk(), mockk())
        try {
            val track = Song("elegida", "Elegida")
            model.onEvent(LibraryEvent.PlayHistorySong(track))
            verify(exactly = 1) { player.play(listOf(track), 0, false, null) }
            verify(exactly = 0) { player.startRadio(any()) }
        } finally {
            model.viewModelScope.coroutineContext.job.cancelAndJoin()
            Dispatchers.resetMain()
        }
    }
}
