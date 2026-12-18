package app.ondara.core.domain

import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StartOndaraFlowUseCaseTest {
    private val player = mockk<PlayerController>(relaxed = true).also {
        every { it.pendingPlayback } returns PendingPlayback()
    }
    private val seed = Song("seed", "Semilla")
    private val related = Song("next", "Siguiente")

    @Test
    fun `uses the current song as seed and plays the flow`() = runTest {
        every { player.state } returns MutableStateFlow(PlayerState(queue = listOf(seed), currentIndex = 0))
        val library = mockk<LibraryRepository>()
        val catalog = mockk<CatalogRepository>()
        coEvery { catalog.radio(seed.id, null) } returns listOf(related)
        every { library.history(any()) } returns flowOf(emptyList())
        coEvery { catalog.radio(related.id, null) } returns emptyList()
        coEvery { library.mostPlayed(any()) } returns emptyList()
        val useCase = StartOndaraFlowUseCase(player, library, catalog, BuildFlowQueueUseCase(catalog, library))

        assertTrue(useCase("Inicio"))

        verify { player.play(listOf(related), 0, false, PlaybackContext("Inicio", "Ondara Flow")) }
    }

    @Test
    fun `falls back to the most played song when nothing is playing`() = runTest {
        every { player.state } returns MutableStateFlow(PlayerState())
        val library = mockk<LibraryRepository>()
        val catalog = mockk<CatalogRepository>()
        coEvery { library.mostPlayed(1) } returns listOf(seed)
        coEvery { catalog.radio(seed.id, null) } returns listOf(related)
        every { library.history(any()) } returns flowOf(emptyList())
        coEvery { catalog.radio(related.id, null) } returns emptyList()
        coEvery { library.mostPlayed(50) } returns emptyList()
        val useCase = StartOndaraFlowUseCase(player, library, catalog, BuildFlowQueueUseCase(catalog, library))

        assertTrue(useCase("Tu biblioteca"))

        verify { player.play(listOf(related), 0, false, PlaybackContext("Tu biblioteca", "Ondara Flow")) }
    }

    @Test
    fun `un inicio de Flow lento no reemplaza una canción seleccionada después`() = runTest {
        val pending = player.pendingPlayback
        every { player.state } returns MutableStateFlow(PlayerState(queue = listOf(seed), currentIndex = 0))
        every { player.play(any(), any(), any(), any()) } answers { pending.cancel() }
        val reading = CompletableDeferred<Unit>()
        val catalog = mockk<CatalogRepository>()
        val library = mockk<LibraryRepository>()
        every { library.history(any()) } returns flowOf(emptyList())
        coEvery { catalog.radio(seed.id, null) } coAnswers {
            reading.complete(Unit)
            kotlinx.coroutines.awaitCancellation()
        }
        val useCase = StartOndaraFlowUseCase(player, library, catalog, BuildFlowQueueUseCase(catalog, library))
        val old = launch { useCase("Inicio") }
        reading.await()
        player.playSelectedSong(related)
        old.join()
        assertTrue(old.isCancelled)
        verify(exactly = 1) { player.play(any(), any(), any(), any()) }
        verify { player.play(listOf(related), 0, false, null) }
    }

    @Test
    fun `without history or catalog there is nothing to start`() = runTest {
        every { player.state } returns MutableStateFlow(PlayerState())
        val library = mockk<LibraryRepository>()
        val catalog = mockk<CatalogRepository>()
        coEvery { library.mostPlayed(1) } returns emptyList()
        coEvery { catalog.home() } returns emptyFlow()
        val useCase = StartOndaraFlowUseCase(player, library, catalog, BuildFlowQueueUseCase(catalog, library))

        assertFalse(useCase("Inicio"))

        verify(exactly = 0) { player.play(any(), any(), any(), any()) }
    }
}
