package app.ondara.feature.settings

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.ImportRepository
import app.ondara.core.domain.LibraryAccountSource
import app.ondara.core.domain.LibraryImportException
import app.ondara.core.domain.SyncRepository
import app.ondara.core.model.AccountsState
import app.ondara.core.model.SyncProgress
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImportMusicViewModelTest {
    @Test
    fun `el progreso y el resultado corresponden a la cuenta seleccionada`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val sync = mockk<SyncRepository>()
        val source = LibraryAccountSource.YOUTUBE
        coEvery { sync.importAccount(source, any()) } coAnswers {
            secondArg<(SyncProgress) -> Unit>()(SyncProgress(true, "Leyendo playlists…", 2, 3))
            delay(100)
        }
        val vm = create(sync)
        try {
            vm.onEvent(ImportMusicEvent.Account(source))
            assertEquals(ImportStatus.Loading("Leyendo playlists…", 2, 3), vm.state.value.status)
            advanceUntilIdle()
            assertEquals(ImportStatus.Success("Biblioteca importada."), vm.state.value.status)
            coVerify(exactly = 1) { sync.importAccount(source, any()) }
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `un error se puede reintentar y luego cancelar`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val sync = mockk<SyncRepository>()
        val source = LibraryAccountSource.SPOTIFY
        var attempts = 0
        coEvery { sync.importAccount(source, any()) } coAnswers {
            if (attempts++ == 0) throw LibraryImportException("No se pudo leer una playlist.")
            awaitCancellation()
        }
        val vm = create(sync)
        try {
            vm.onEvent(ImportMusicEvent.Account(source))
            assertEquals(ImportStatus.Error("No se pudo leer una playlist."), vm.state.value.status)
            vm.onEvent(ImportMusicEvent.Retry)
            assertEquals(ImportStatus.Loading("Preparando importación…"), vm.state.value.status)
            vm.onEvent(ImportMusicEvent.Cancel)
            runCurrent()
            assertEquals(ImportStatus.Cancelled, vm.state.value.status)
            coVerify(exactly = 2) { sync.importAccount(source, any()) }
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun create(sync: SyncRepository): ImportMusicViewModel {
        val account = mockk<AccountRepository>()
        every { account.accounts } returns MutableStateFlow(AccountsState())
        return ImportMusicViewModel(account, sync, mockk<ImportRepository>())
    }
}
