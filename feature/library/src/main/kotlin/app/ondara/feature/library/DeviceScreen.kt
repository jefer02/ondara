package app.ondara.feature.library

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.DeviceLibrary
import app.ondara.core.domain.DeviceTrack
import app.ondara.core.domain.PlayerController
import app.ondara.core.model.Song
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import app.ondara.core.ui.SongMenuSheet
import app.ondara.core.ui.SongRow
import app.ondara.core.ui.SongRowSkeleton
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class DeviceTab(val label: String) { SONGS("Canciones"), ALBUMS("Álbumes"), ARTISTS("Artistas"), FOLDERS("Carpetas") }

internal data class DeviceUiState(
    val tracks: List<DeviceTrack> = emptyList(), val tab: DeviceTab = DeviceTab.SONGS,
    val loading: Boolean = true, val error: String? = null,
)

internal sealed interface DeviceEvent {
    data object Refresh : DeviceEvent
    data class Add(val uri: String) : DeviceEvent
    data class Tab(val tab: DeviceTab) : DeviceEvent
    data class Play(val group: List<DeviceTrack>, val index: Int) : DeviceEvent
}

@HiltViewModel
internal class DeviceViewModel @Inject constructor(private val library: DeviceLibrary, private val player: PlayerController) :
    MviViewModel<DeviceUiState, DeviceEvent, Nothing>(DeviceUiState()) {
    init {
        viewModelScope.launch { library.tracks.collect { rows -> setState { copy(tracks = rows) } } }
    }

    override fun onEvent(event: DeviceEvent) {
        when (event) {
            is DeviceEvent.Play -> player.play(event.group.map(DeviceTrack::song), event.index)
            is DeviceEvent.Tab -> setState { copy(tab = event.tab) }
            else -> viewModelScope.launch {
                setState { copy(loading = true, error = null) }
                try {
                    if (event is DeviceEvent.Add) library.addTree(event.uri) else library.refresh()
                    setState { copy(loading = false) }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setState { copy(loading = false, error = "No se pudo leer la biblioteca del dispositivo.") }
                }
            }
        }
    }
}

@Composable
internal fun DeviceScreen(onNavigate: (Nav) -> Unit, modifier: Modifier, vm: DeviceViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    var menu by remember { mutableStateOf<Song?>(null) }
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) }
    val access = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val tree = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let { vm.onEvent(DeviceEvent.Add(it.toString())) }
    }
    LaunchedEffect(granted) { vm.onEvent(DeviceEvent.Refresh) }
    val groups = remember(state.tracks, state.tab) {
        state.tracks.groupBy { track ->
            when (state.tab) {
                DeviceTab.SONGS -> ""
                DeviceTab.ARTISTS -> track.song.artistLine.ifEmpty { "Artista desconocido" }
                DeviceTab.ALBUMS -> track.song.album?.title ?: "Sin álbum"
                DeviceTab.FOLDERS -> track.folder
            }
        }
    }
    val summary = remember(state.tracks) { deviceSummary(state.tracks) }
    ScreenScaffold(
        "En este dispositivo",
        modifier = modifier,
        onBack = { onNavigate(Nav.Back) },
        subtitle = summary.takeUnless { state.loading && state.tracks.isEmpty() },
    ) {
        item(key = "add-folder") {
            SettingRow("Añadir carpeta", icon = OndaraIcons.Add, onClick = { tree.launch(null) })
        }
        item(key = "device-filters") {
            DeviceFilters(state.tab) { vm.onEvent(DeviceEvent.Tab(it)) }
        }
        if (!granted) item {
            EmptyState(OndaraIcons.Note, "Acceso a tu música",
                message = "Permite leer los archivos de audio para verlos aquí. También puedes elegir una carpeta.",
                action = "Permitir acceso", onAction = { access.launch(permission) })
        }
        state.error?.let { message -> item { EmptyState(OndaraIcons.Library, message, action = "Reintentar",
            onAction = { vm.onEvent(DeviceEvent.Refresh) }) } }
        if (state.loading && groups.isEmpty()) items(4) { SongRowSkeleton() }
        else if (groups.isEmpty() && state.error == null) item { EmptyState(OndaraIcons.Note, "Aún no hay canciones") }
        groups.forEach { (name, tracks) ->
            if (name.isNotBlank()) item(key = "grupo:$name") { SectionTitle(name) }
            items(tracks.size, key = { tracks[it].song.id }) { index ->
                SongRow(tracks[index].song, { vm.onEvent(DeviceEvent.Play(tracks, index)) }, onMore = { menu = tracks[index].song })
            }
        }
    }
    menu?.let { SongMenuSheet(it, { menu = null }, { id -> onNavigate(Nav.Artist(id)) }, { id -> onNavigate(Nav.Album(id)) }) }
}

private fun deviceSummary(tracks: List<DeviceTrack>): String {
    val folders = tracks.mapNotNullTo(mutableSetOf()) { it.folder.takeIf(String::isNotBlank) }.size
    val songsText = if (tracks.size == 1) "1 canción" else "${tracks.size} canciones"
    val foldersText = if (folders == 1) "1 carpeta" else "$folders carpetas"
    return "$songsText · $foldersText"
}

@Composable
private fun DeviceFilters(selected: DeviceTab, onSelect: (DeviceTab) -> Unit) {
    val spacing = OndaraTheme.spacing
    LazyRow(
        modifier = Modifier.padding(top = spacing.sm, bottom = spacing.lg),
        contentPadding = PaddingValues(horizontal = spacing.screen),
        horizontalArrangement = Arrangement.spacedBy(spacing.sm),
    ) {
        items(DeviceTab.entries, key = { it.name }) { tab ->
            OndaraChip(tab.label, selected = selected == tab, onClick = { onSelect(tab) })
        }
    }
}
