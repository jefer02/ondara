package app.ondara.feature.settings

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.ImportRepository
import app.ondara.core.domain.LibraryAccountSource
import app.ondara.core.domain.LibraryImportException
import app.ondara.core.domain.SyncRepository
import app.ondara.core.model.AccountsState
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

sealed interface ImportStatus {
    data object Idle : ImportStatus
    data class Loading(val message: String, val done: Int = 0, val total: Int = 0) : ImportStatus
    data class Success(val message: String) : ImportStatus
    data class Error(val message: String) : ImportStatus
    data object Cancelled : ImportStatus
}

data class ImportMusicState(val accounts: AccountsState = AccountsState(), val status: ImportStatus = ImportStatus.Idle)

sealed interface ImportMusicEvent {
    data class Navigate(val nav: Nav) : ImportMusicEvent
    data class Account(val source: LibraryAccountSource) : ImportMusicEvent
    data class Link(val url: String) : ImportMusicEvent
    data class Csv(val name: String, val contents: String) : ImportMusicEvent
    data object Retry : ImportMusicEvent
    data object Cancel : ImportMusicEvent
}

@HiltViewModel
class ImportMusicViewModel @Inject constructor(
    account: AccountRepository,
    private val sync: SyncRepository,
    private val imports: ImportRepository,
) : MviViewModel<ImportMusicState, ImportMusicEvent, Nav>(ImportMusicState(account.accounts.value)) {
    private var job: Job? = null
    private var previous: ImportMusicEvent? = null

    init {
        viewModelScope.launch { account.accounts.collect { accounts -> setState { copy(accounts = accounts) } } }
    }

    override fun onEvent(event: ImportMusicEvent) {
        when (event) {
            is ImportMusicEvent.Navigate -> emit(event.nav)
            ImportMusicEvent.Retry -> previous?.let(::onEvent)
            ImportMusicEvent.Cancel -> job?.cancel()
            else -> start(event)
        }
    }

    private fun start(event: ImportMusicEvent) {
        if (state.value.status is ImportStatus.Loading) return
        previous = event
        setState { copy(status = ImportStatus.Loading("Preparando importación…")) }
        job = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val status = try {
                ImportStatus.Success(import(event))
            } catch (e: CancellationException) {
                setState { copy(status = ImportStatus.Cancelled) }
                throw e
            } catch (e: LibraryImportException) {
                ImportStatus.Error(e.message.orEmpty())
            } catch (_: Exception) {
                ImportStatus.Error(when (event) {
                    is ImportMusicEvent.Link -> "No se pudo importar la playlist. Comprueba el enlace y el acceso."
                    is ImportMusicEvent.Csv -> "No se pudo importar el CSV. Comprueba las columnas y tu conexión."
                    else -> "No se pudo importar la biblioteca. Comprueba la sesión y tu conexión."
                })
            }
            if (status is ImportStatus.Success) previous = null
            setState { copy(status = status) }
        }
    }

    private suspend fun import(event: ImportMusicEvent): String = when (event) {
        is ImportMusicEvent.Account -> {
            sync.importAccount(event.source) { progress ->
                advance(progress.message, progress.done, progress.total)
            }
            "Biblioteca importada."
        }
        is ImportMusicEvent.Link -> imports.importYouTubePlaylist(event.url).let { "${it.matched} canciones importadas." }
        is ImportMusicEvent.Csv -> imports.importCsv(event.name, event.contents) { done, total ->
            advance("Buscando coincidencias…", done, total)
        }.let { "${it.matched} de ${it.total} canciones importadas." }
        else -> error("Evento de importación inválido")
    }

    private fun advance(message: String, done: Int, total: Int) {
        setState {
            val loading = status as? ImportStatus.Loading
            if (loading == null || (loading.message == message && loading.total == total && loading.done > done)) this
            else copy(status = ImportStatus.Loading(message, done, total))
        }
    }
}
