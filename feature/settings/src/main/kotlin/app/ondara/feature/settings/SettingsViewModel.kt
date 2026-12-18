package app.ondara.feature.settings

import androidx.lifecycle.viewModelScope
import app.ondara.core.model.PerformanceStatus
import app.ondara.core.domain.PerformanceGovernor
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.BackupRepository
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.ImportRepository
import app.ondara.core.domain.PersonalRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.taste.TasteRepository
import app.ondara.core.model.AccountsState
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.DownloadUsage
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val performance: PerformanceStatus = PerformanceStatus(),
    val accounts: AccountsState = AccountsState(),
    /** Texto de progreso de una operación larga (importación, backup) o null. */
    val busy: String? = null,
    val audioEngineSummary: String = "Sin reproducción",
    val downloads: DownloadUsage = DownloadUsage(),
)

sealed interface SettingsEvent {
    data class Update(val transform: (UserSettings) -> UserSettings) : SettingsEvent
    data class SetOffline(val enabled: Boolean) : SettingsEvent
    data class ImportYouTube(val url: String) : SettingsEvent
    data class ImportCsv(val name: String, val csv: String) : SettingsEvent
    data class ExportBackup(val password: String) : SettingsEvent
    data class ImportBackup(val bytes: ByteArray, val password: String) : SettingsEvent
    data object RefreshRecommendations : SettingsEvent
    data object ResetTaste : SettingsEvent
}

sealed interface SettingsEffect {
    data class Message(val text: String) : SettingsEffect
    data class Navigate(val nav: Nav) : SettingsEffect
    class BackupReady(val bytes: ByteArray) : SettingsEffect
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val imports: ImportRepository,
    private val backup: BackupRepository,
    governor: PerformanceGovernor,
    private val accounts: AccountRepository,
    routes: AudioRouteMonitor,
    private val downloads: DownloadRepository,
    private val taste: TasteRepository,
    private val personal: PersonalRepository,
) : MviViewModel<SettingsUiState, SettingsEvent, SettingsEffect>(SettingsUiState()) {
    init {
        viewModelScope.launch {
            combine(routes.route, routes.signalPath, routes.routeDecision, routes.usbDirect) { route, path, decision, usb ->
                val name = route?.kind?.outputKind()?.title() ?: route?.name
                val signal = signalPathUi(path, decision, usb.onRoute(route))
                listOfNotNull(name, signal.headline).joinToString(" · ")
            }.distinctUntilChanged().collect { summary -> setState { copy(audioEngineSummary = summary) } }
        }
        viewModelScope.launch { governor.status.collect { setState { copy(performance = it) } } }
        viewModelScope.launch { accounts.accounts.collect { setState { copy(accounts = it) } } }
        viewModelScope.launch { repository.settings.collect { setState { copy(settings = it) } } }
        viewModelScope.launch { downloads.usage().collect { setState { copy(downloads = it) } } }
    }

    override fun onEvent(event: SettingsEvent) {
        when (event) {
            is SettingsEvent.Update -> viewModelScope.launch { repository.update(event.transform) }
            is SettingsEvent.SetOffline -> viewModelScope.launch {
                repository.update { it.copy(offlineMode = event.enabled) }
                // Al volver a tener red, reanuda lo que quedó en cola durante el modo sin conexión.
                if (!event.enabled) downloads.restorePending()
            }
            is SettingsEvent.ImportYouTube -> task("Importando playlist…", "No se pudo importar la playlist. Comprueba el enlace y el acceso.") {
                val result = imports.importYouTubePlaylist(event.url)
                emit(SettingsEffect.Message("Importadas ${result.matched} canciones"))
                emit(SettingsEffect.Navigate(Nav.Playlist(result.playlistId)))
            }
            is SettingsEvent.ImportCsv -> task("Buscando canciones…", "No se pudo importar el CSV. Comprueba las columnas de título y artista.") {
                val result = imports.importCsv(event.name, event.csv) { done, total -> setState { copy(busy = "Buscando canciones… $done / $total") } }
                emit(SettingsEffect.Message("Encontradas ${result.matched} de ${result.total} canciones"))
                emit(SettingsEffect.Navigate(Nav.Playlist(result.playlistId)))
            }
            is SettingsEvent.ExportBackup -> task("Creando backup…") { emit(SettingsEffect.BackupReady(backup.export(event.password.ifEmpty { null }))) }
            SettingsEvent.RefreshRecommendations -> task("Actualizando recomendaciones…") {
                taste.profile(forceRefresh = true)
                personal.home(forceRefresh = true).collect { }
                emit(SettingsEffect.Message("Recomendaciones actualizadas"))
            }
            SettingsEvent.ResetTaste -> task("Restableciendo perfil…") {
                taste.reset()
                personal.home(forceRefresh = true).collect { }
                emit(SettingsEffect.Message("Perfil musical restablecido"))
            }
            is SettingsEvent.ImportBackup -> task("Restaurando backup…") {
                backup.import(event.bytes, event.password.ifEmpty { null })
                emit(SettingsEffect.Message("Backup restaurado"))
            }
        }
    }

    /** Ejecuta una operación larga mostrando progreso y convirtiendo los errores en un aviso. */
    private fun task(label: String, importError: String? = null, block: suspend () -> Unit) {
        if (state.value.busy != null) return
        setState { copy(busy = label) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emit(SettingsEffect.Message(importError ?: e.message ?: "Algo salió mal"))
            } finally {
                setState { copy(busy = null) }
            }
        }
    }

    companion object {
        val QUALITIES = listOf(
            QualityOption(
                AudioQuality.LOSSLESS, "Lossless",
                "FLAC / ALAC original (sin pérdida) en servidores y extensiones; en YouTube Music, la máxima disponible (con pérdida)",
            ),
            QualityOption(AudioQuality.HIGH, "Máxima", "Opus ~160 kbps (72 MB/h) o AAC 256 kbps (115 MB/h), según disponibilidad"),
            QualityOption(AudioQuality.ALTA, "Alta", "AAC ~128 kbps (58 MB/h) u Opus hasta ~140 kbps (63 MB/h)"),
            QualityOption(AudioQuality.NORMAL, "Normal", "Opus ~70 kbps (32 MB/h)"),
            QualityOption(AudioQuality.LOW, "Ahorro", "Opus ~50 kbps (23 MB/h) o AAC ~48 kbps (22 MB/h)"),
        )
    }

    data class QualityOption(val quality: AudioQuality, val label: String, val details: String)
}
