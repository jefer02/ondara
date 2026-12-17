package app.ondara.feature.settings

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.LibraryAccountSource
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.Nav
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ImportMusicScreen(source: String, onNavigate: (Nav) -> Unit, viewModel: ImportMusicViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountSource = when (source) {
        "youtube" -> LibraryAccountSource.YOUTUBE
        "spotify" -> LibraryAccountSource.SPOTIFY
        else -> null
    }
    val account = when (accountSource) {
        LibraryAccountSource.YOUTUBE -> state.accounts.activeYouTube?.name
        LibraryAccountSource.SPOTIFY -> state.accounts.spotify?.name
        null -> null
    }
    val platform = when (source) {
        "youtube" -> "YouTube Music"
        "spotify" -> "Spotify"
        "tidal" -> "Tidal"
        "apple" -> "Apple Music"
        "deezer" -> "Deezer"
        else -> "CSV"
    }
    var enteringUrl by rememberSaveable(source) { mutableStateOf(false) }
    var csv by remember(source) { mutableStateOf<String?>(null) }
    var readJob by remember { mutableStateOf<Job?>(null) }
    var readError by remember { mutableStateOf(false) }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readJob = scope.launch {
            readError = false
            try {
                csv = withContext(Dispatchers.IO) {
                    val readingContext = coroutineContext
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                        val buffer = CharArray(8_192)
                        buildString {
                            while (true) {
                                readingContext.ensureActive()
                                val count = reader.read(buffer)
                                if (count < 0) break
                                require(length + count <= 8_000_000)
                                append(buffer, 0, count)
                            }
                        }
                    }
                }
                readError = csv == null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                readError = true
            } finally {
                readJob = null
            }
        }
    }
    val event = viewModel::onEvent
    CollectEffects(viewModel.effects) { onNavigate(it) }
    val loading = state.status as? ImportStatus.Loading
    val cancel = {
        if (readJob != null) readJob?.cancel() else event(ImportMusicEvent.Cancel)
        Unit
    }
    val back = { if (loading != null || readJob != null) cancel() else onNavigate(Nav.Back) }
    BackHandler(enabled = loading != null || readJob != null, onBack = back)
    val spacing = OndaraTheme.spacing
    ScreenScaffold("Importar de $platform", onBack = back) {
        item {
            val help = when (accountSource) {
                LibraryAccountSource.YOUTUBE -> "Importa tu biblioteca de YouTube Music o pega un enlace de playlist."
                LibraryAccountSource.SPOTIFY -> "Importa playlists, canciones y álbumes. Ondara busca sus equivalentes en YouTube Music."
                null -> if (source == "csv") "Elige un CSV con columnas de título y artista."
                else "La conexión de cuenta de $platform no está disponible. Puedes usar un CSV con título y artista."
            }
            Text(help, Modifier.padding(spacing.screen))
        }
        item {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = spacing.screen),
                verticalArrangement = Arrangement.spacedBy(spacing.sm),
            ) {
                if (loading != null || readJob != null) {
                    Text(loading?.message ?: "Leyendo archivo…")
                    loading?.takeIf { it.total > 0 }?.let { Text("${it.done} de ${it.total}", style = OndaraTheme.type.caption) }
                    Skeleton(Modifier.fillMaxWidth().height(6.dp))
                    OndaraButton("Cancelar", cancel, style = ButtonStyle.TONAL)
                } else {
                    when (val status = state.status) {
                        is ImportStatus.Success -> Text(status.message)
                        is ImportStatus.Error -> Text(status.message, color = OndaraTheme.colors.error)
                        ImportStatus.Cancelled -> Text("Importación cancelada.")
                        else -> Unit
                    }
                    if (state.status is ImportStatus.Error || state.status == ImportStatus.Cancelled) {
                        OndaraButton("Reintentar", { event(ImportMusicEvent.Retry) }, style = ButtonStyle.TONAL)
                    }
                    if (accountSource != null) {
                        val signIn = if (accountSource == LibraryAccountSource.YOUTUBE) Nav.LoginForImport else Nav.SpotifyConnectForImport
                        if (account == null) {
                            OndaraButton("Iniciar sesión en $platform", { event(ImportMusicEvent.Navigate(signIn)) })
                        } else {
                            Text("Conectado como $account", style = OndaraTheme.type.caption)
                            OndaraButton("Importar biblioteca", { event(ImportMusicEvent.Account(accountSource)) })
                            if (accountSource == LibraryAccountSource.YOUTUBE && state.status is ImportStatus.Error) {
                                OndaraButton("Volver a iniciar sesión", { event(ImportMusicEvent.Navigate(signIn)) }, style = ButtonStyle.GHOST)
                            }
                        }
                    }
                    if (accountSource == LibraryAccountSource.SPOTIFY && account != null) {
                        OndaraButton("Revisar coincidencias", { event(ImportMusicEvent.Navigate(Nav.Unmatched)) }, style = ButtonStyle.TONAL)
                        OndaraButton("Gestionar conexión", { event(ImportMusicEvent.Navigate(Nav.SpotifyConnect)) }, style = ButtonStyle.GHOST)
                    }
                    if (source == "youtube") OndaraButton("Pegar enlace", { enteringUrl = true }, style = ButtonStyle.TONAL)
                    if (readError) Text("No se pudo leer el archivo CSV.", color = OndaraTheme.colors.error)
                    OndaraButton("Elegir archivo CSV", {
                        openCsv.launch(arrayOf("text/csv", "text/plain", "application/csv", "application/vnd.ms-excel"))
                    }, style = ButtonStyle.TONAL)
                }
            }
        }
    }
    if (enteringUrl) NameDialog("Playlist de YouTube Music", "Importar", { enteringUrl = false },
        placeholder = "Enlace de la playlist") { url ->
        enteringUrl = false
        event(ImportMusicEvent.Link(url))
    }
    csv?.let { contents ->
        NameDialog("Nombre de la playlist", "Importar", { csv = null }, initial = "Importada de $platform") { name ->
            csv = null
            event(ImportMusicEvent.Csv(name, contents))
        }
    }
}
