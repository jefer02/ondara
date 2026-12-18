package app.ondara.feature.library

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.playSelectedSong
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.Resource
import app.ondara.core.domain.StartOndaraFlowUseCase
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.DownloadUsage
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.SavedItem
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.Nav
import app.ondara.core.ui.PlaylistCover
import app.ondara.core.ui.SongMenuSheet
import app.ondara.core.ui.SongRow
import app.ondara.core.ui.imageUrl
import app.ondara.core.ui.notice
import app.ondara.core.ui.titleText
import app.ondara.core.ui.toNav
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibraryTab(val label: String) { PLAYLISTS("Playlists"), FAVORITES("Tus me gusta"), HISTORY("Historial"), DOWNLOADS("Descargas") }

data class LibraryUiState(
    val tab: LibraryTab = LibraryTab.PLAYLISTS,
    val playlists: List<Playlist> = emptyList(),
    val pins: List<MusicItem> = emptyList(),
    val saved: List<SavedItem> = emptyList(),
    val source: PlaylistSource? = null,
    val notice: String? = null,
    val favorites: List<Song> = emptyList(),
    val history: List<Song> = emptyList(),
    val downloads: List<DownloadInfo> = emptyList(),
    val importBannerDismissed: Boolean = false,
    val usage: DownloadUsage = DownloadUsage(),
    val offlineMode: Boolean = false,
    val downloadsWifiOnly: Boolean = false,
) {
    val isEmpty: Boolean get() = listOf(playlists, saved, pins, favorites, downloads, history).all { it.isEmpty() }

    val songs: List<Song>
        get() = when (tab) {
            LibraryTab.FAVORITES -> favorites
            LibraryTab.HISTORY -> history
            LibraryTab.DOWNLOADS -> downloads.filter { it.status == DownloadStatus.COMPLETED }.map { it.song }
            LibraryTab.PLAYLISTS -> emptyList()
        }
}

sealed interface LibraryEvent {
    data class SelectTab(val tab: LibraryTab) : LibraryEvent
    data class PlayHistorySong(val song: Song) : LibraryEvent
    data class Play(val index: Int, val shuffle: Boolean = false) : LibraryEvent
    data class CreatePlaylist(val name: String) : LibraryEvent
    data class OpenPlaylist(val id: String) : LibraryEvent
    data object ClearDownloads : LibraryEvent
    data class PauseDownload(val id: String) : LibraryEvent
    data class ResumeDownload(val info: DownloadInfo) : LibraryEvent
    data class SetDownloadsWifiOnly(val value: Boolean) : LibraryEvent
    data class RemoveDownload(val songId: String) : LibraryEvent
    data class TogglePin(val item: MusicItem) : LibraryEvent
    data class RemoveFromLibrary(val item: MusicItem) : LibraryEvent
    data class DownloadItem(val item: MusicItem) : LibraryEvent
    data class SourceChanged(val source: PlaylistSource?) : LibraryEvent
    data class Open(val item: MusicItem) : LibraryEvent

    /** Fila "Ondara" del tema Spotify: arranca Ondara Flow. */
    data object StartFlow : LibraryEvent
    data object OpenAudioPicker : LibraryEvent
    data object DismissImportBanner : LibraryEvent
    data class OpenImport(val provider: String) : LibraryEvent
    data class PlayAudioDocument(val uri: Uri) : LibraryEvent
    data object DismissNotice : LibraryEvent
    data object ClearHistory : LibraryEvent
}

sealed interface LibraryEffect {
    data class Navigate(val nav: Nav) : LibraryEffect
    data object OpenAudioPicker : LibraryEffect
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
    private val player: PlayerController,
    private val settings: SettingsRepository,
    private val catalog: CatalogRepository,
    private val startOndaraFlow: StartOndaraFlowUseCase,
) : MviViewModel<LibraryUiState, LibraryEvent, LibraryEffect>(LibraryUiState()) {
    private var flowJob: Job? = null
    init {
        viewModelScope.launch { settings.settings.collect { setState { copy(importBannerDismissed = it.importBannerDismissed) } } }
        viewModelScope.launch { library.pins().collect { setState { copy(pins = it) } } }
        viewModelScope.launch { library.saved().collect { setState { copy(saved = it) } } }
        viewModelScope.launch { library.playlists().collect { setState { copy(playlists = it) } } }
        viewModelScope.launch { library.favorites().collect { setState { copy(favorites = it) } } }
        viewModelScope.launch { library.history().collect { setState { copy(history = it) } } }
        viewModelScope.launch { downloads.downloads().collect { setState { copy(downloads = it) } } }
        viewModelScope.launch { downloads.usage().collect { setState { copy(usage = it) } } }
        viewModelScope.launch { settings.settings.collect { setState { copy(offlineMode = it.offlineMode, downloadsWifiOnly = it.downloadsWifiOnly) } } }
    }

    @Suppress("CyclomaticComplexMethod") // un `when` plano, una rama por evento
    override fun onEvent(event: LibraryEvent) {
        when (event) {
            is LibraryEvent.OpenImport -> emit(LibraryEffect.Navigate(Nav.ImportMusic(event.provider)))
            LibraryEvent.DismissImportBanner -> viewModelScope.launch { settings.update { it.copy(importBannerDismissed = true) } }
            is LibraryEvent.SelectTab -> setState { copy(tab = event.tab) }
            is LibraryEvent.PlayHistorySong -> player.playSelectedSong(event.song)
            is LibraryEvent.Play -> player.play(
                state.value.songs, event.index, event.shuffle, PlaybackContext("Biblioteca", state.value.tab.label),
            )
            is LibraryEvent.TogglePin -> viewModelScope.launch {
                if (!library.togglePin(event.item)) setState { copy(notice = "Solo puedes fijar 6 elementos") }
            }
            is LibraryEvent.RemoveFromLibrary -> viewModelScope.launch {
                if (state.value.pins.any { it.key == event.item.key }) library.togglePin(event.item)
                if (state.value.saved.any { it.item.key == event.item.key }) library.toggleSaved(event.item)
                val playlist = (event.item as? MusicItem.PlaylistItem)?.playlist
                if (playlist != null && playlist.isLocal) library.deletePlaylist(playlist.id)
            }
            is LibraryEvent.DownloadItem -> downloadItem(event.item)
            is LibraryEvent.SourceChanged -> setState { copy(source = event.source) }
            is LibraryEvent.Open -> event.item.toNav()?.let { emit(LibraryEffect.Navigate(it)) }
            LibraryEvent.StartFlow -> {
                if (flowJob?.isActive == true) return
                flowJob = viewModelScope.launch {
                    val started = try {
                        startOndaraFlow("Tu biblioteca")
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    if (!started) setState { copy(notice = "Conéctate para encontrar la primera canción de tu Flow.") }
                }
            }
            LibraryEvent.OpenAudioPicker -> emit(LibraryEffect.OpenAudioPicker)
            is LibraryEvent.PlayAudioDocument -> playAudioDocument(event.uri)
            LibraryEvent.DismissNotice -> setState { copy(notice = null) }
            is LibraryEvent.CreatePlaylist -> viewModelScope.launch { library.createPlaylist(event.name) }
            is LibraryEvent.OpenPlaylist -> emit(LibraryEffect.Navigate(Nav.Playlist(event.id)))
            is LibraryEvent.RemoveDownload -> viewModelScope.launch { downloads.remove(event.songId) }
            LibraryEvent.ClearDownloads -> viewModelScope.launch { state.value.downloads.forEach { downloads.remove(it.song.id) } }
            is LibraryEvent.PauseDownload -> viewModelScope.launch { downloads.pause(event.id) }
            is LibraryEvent.ResumeDownload -> viewModelScope.launch {
                downloads.enqueue(listOf(event.info.song), event.info.quality).notice()?.let { text -> setState { copy(notice = text) } }
            }
            is LibraryEvent.SetDownloadsWifiOnly -> viewModelScope.launch {
                settings.update { it.copy(downloadsWifiOnly = event.value) }
                // Reaplica la restricción a lo que está en cola o descargando; lo pausado sigue pausado.
                val active = state.value.downloads.filter {
                    it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING
                }
                if (active.isNotEmpty()) {
                    downloads.enqueue(active.map { it.song }, active.first().quality)
                        .notice()?.let { text -> setState { copy(notice = text) } }
                }
            }
            LibraryEvent.ClearHistory -> viewModelScope.launch { library.clearHistory() }
        }
    }

    /** Descarga la playlist o el álbum desde la hoja de la biblioteca, según lo que haya en su catálogo. */
    private fun downloadItem(item: MusicItem) = viewModelScope.launch {
        val songs = when (item) {
            is MusicItem.PlaylistItem -> if (item.playlist.isLocal) {
                library.playlistSongs(item.playlist.id).first()
            } else {
                when (val page = catalog.playlist(item.playlist.id).first()) {
                    is Resource.Success -> page.data.songs
                    else -> emptyList()
                }
            }
            is MusicItem.AlbumItem -> when (val page = catalog.album(item.album.id).first()) {
                is Resource.Success -> page.data.songs
                else -> emptyList()
            }
            is MusicItem.ArtistItem -> when (val page = catalog.artist(item.artist.id).first()) {
                is Resource.Success -> page.data.topSongs
                else -> emptyList()
            }
            is MusicItem.SongItem -> listOf(item.song)
        }.filterNot { it.isLocal }
        if (songs.isEmpty()) return@launch
        downloads.enqueue(songs, settings.settings.first().downloadQuality).notice()?.let { text -> setState { copy(notice = text) } }
    }

    private fun playAudioDocument(uri: Uri) = viewModelScope.launch {
        val song = player.pendingPlayback.load {
            withContext(Dispatchers.IO) { runCatching { context.readAudioDocument(uri) } }
        }
        song.onSuccess { player.play(listOf(it), context = PlaybackContext("Biblioteca", "Archivo local")) }
            .onFailure { setState { copy(notice = "No se pudo abrir el archivo de audio") } }
    }
}

private fun Context.readAudioDocument(uri: Uri): Song {
    require(uri.scheme == "content")
    contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    val retriever = MediaMetadataRetriever()
    try {
        val hasMetadata = runCatching { retriever.setDataSource(this, uri) }.isSuccess
        fun metadata(key: Int): String? = if (hasMetadata) retriever.extractMetadata(key)?.takeIf { it.isNotBlank() } else null
        val title = metadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: audioDisplayName(uri)
        val artist = metadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
        val durationMs = metadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        return Song(
            id = Song.LOCAL_PREFIX + Uri.encode(uri.toString()),
            title = title,
            artists = listOfNotNull(artist?.let { ArtistRef(null, it) }),
            durationSec = (durationMs / 1000).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
        )
    } finally {
        retriever.release()
    }
}

private fun Context.audioDisplayName(uri: Uri): String =
    runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Archivo de audio"

@Composable
fun LibraryScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: LibraryViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val openAudio = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.onEvent(LibraryEvent.PlayAudioDocument(it)) }
    }
    CollectEffects(viewModel.effects) {
        when (it) {
            is LibraryEffect.Navigate -> onNavigate(it.nav)
            LibraryEffect.OpenAudioPicker -> openAudio.launch(arrayOf("audio/*"))
        }
    }
    LibraryContent(state, viewModel::onEvent, onNavigate, modifier)
}

@Composable
internal fun LibraryContent(state: LibraryUiState, onEvent: (LibraryEvent) -> Unit, onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier) {
    if (OndaraTheme.spotifyChrome) {
        SpotifyLibraryContent(state, onEvent, onNavigate, modifier)
        return
    }
    val recent = remember(state.playlists, state.saved, state.source) { recentLibraryItems(state) }
    var creating by remember { mutableStateOf(false) }
    Box(modifier) {
        ScreenScaffold("Biblioteca", actions = { AvatarButton(onClick = { onNavigate(Nav.Account) }) }) {
            if (state.offlineMode) item(key = "offline-banner", contentType = "notice") {
                Text(
                    "Modo sin conexión · solo se reproduce y navega lo descargado",
                    Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                    style = OndaraTheme.type.caption, color = OndaraTheme.colors.accent,
                )
            }
            item(key = "import-banner", contentType = "banner") {
                LibraryImportCard(!state.importBannerDismissed, { onEvent(LibraryEvent.DismissImportBanner) }) { provider ->
                    if (provider == "device") onEvent(LibraryEvent.OpenAudioPicker)
                    else onEvent(LibraryEvent.OpenImport(provider))
                }
            }
            item(key = "history-card") {
                val latest = state.history.firstOrNull()
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen)
                        .clip(OndaraTheme.shapes.artwork).background(OndaraTheme.colors.surfaceHigh)
                        .pressable(onClick = { onNavigate(Nav.LibraryCategory("history")) }).padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (latest != null) Artwork(latest.thumbnailUrl, Modifier.size(64.dp), shape = OndaraTheme.shapes.artwork)
                    else Icon(OndaraIcons.History, null, tint = OndaraTheme.colors.accent)
                    Column(Modifier.weight(1f)) {
                        Text("Historial", style = OndaraTheme.type.title)
                        Text(latest?.title ?: "Canciones escuchadas", style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
                    }
                    Icon(OndaraIcons.ChevronRight, null, tint = OndaraTheme.colors.onMuted)
                }
            }
            item(key = "collection-title") { SectionTitle("Tu colección") }
            items(CATEGORIES.chunked(2), key = { "categories-" + it.first().id }) { pair ->
                Row(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { category ->
                        CategoryRow(category, Modifier.weight(1f)) {
                            if (category.id == "open-audio") onEvent(LibraryEvent.OpenAudioPicker)
                            else onNavigate(Nav.LibraryCategory(category.id))
                        }
                    }
                }
            }
            item(key = "pins-title", contentType = "heading") { SectionTitle("Fijados") }
            val pins = state.pins.filter { it.matches(state.source) }.take(7)
            if (pins.isEmpty()) item(key = "pin-help", contentType = "help") {
                Text(
                    "Mantén pulsado un elemento para fijarlo aquí",
                    Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.md),
                    style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted,
                )
            }
            libraryGrid(pins, 3, "pins", onEvent)
            item(key = "sources", contentType = "filters") { SourceChips(state.source, onEvent) }
            item(key = "recent-title", contentType = "heading") { SectionTitle("Agregado recientemente") }
            libraryGrid(recent, 2, "recent", onEvent)
            if (state.isEmpty) item(key = "empty", contentType = "empty") {
                EmptyState(OndaraIcons.Library, "Tu biblioteca empieza aquí", action = "Crear playlist", onAction = { creating = true })
                OndaraButton("Conectar cuentas", { onNavigate(Nav.Account) }, Modifier.padding(horizontal = OndaraTheme.spacing.screen), style = ButtonStyle.GHOST)
            }
        }
        PinNotice(state.notice, { onEvent(LibraryEvent.DismissNotice) }, Modifier.align(Alignment.BottomCenter))
    }
    if (creating) NameDialog("Nueva playlist", "Crear", { creating = false }) { name ->
        onEvent(LibraryEvent.CreatePlaylist(name))
        creating = false
    }
}

@Composable
fun LibraryCategoryScreen(
    category: String,
    onNavigate: (Nav) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: LibraryViewModel = hiltViewModel(),
) {
    if (category == "device") {
        DeviceScreen(onNavigate, modifier)
        return
    }
    if (category == "servers") {
        ServerLibraryScreen(onNavigate, modifier)
        return
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<Song?>(null) }
    val initialTab = when (category) {
        "downloads" -> LibraryTab.DOWNLOADS
        "history" -> LibraryTab.HISTORY
        else -> LibraryTab.FAVORITES
    }
    LaunchedEffect(category) {
        viewModel.onEvent(LibraryEvent.SelectTab(initialTab))
    }
    CollectEffects(viewModel.effects) { if (it is LibraryEffect.Navigate) onNavigate(it.nav) }
    Box(modifier) {
        val title = if (category == "history") LibraryTab.HISTORY.label else CATEGORIES.firstOrNull { it.id == category }?.title ?: "Biblioteca"
        ScreenScaffold(title, onBack = { onNavigate(Nav.Back) }) {
            when (category) {
                "playlists" -> {
                    item(key = "create", contentType = "actions") {
                        OndaraButton("Nueva playlist", { creating = true }, Modifier.padding(horizontal = OndaraTheme.spacing.screen), icon = OndaraIcons.Add)
                        SourceChips(state.source, viewModel::onEvent)
                    }
                    libraryGrid(state.playlists.map { MusicItem.PlaylistItem(it) }.filter { it.matches(state.source) }, 2, "playlists", viewModel::onEvent)
                    if (state.playlists.isEmpty()) item(key = "empty", contentType = "empty") {
                        EmptyState(OndaraIcons.Playlist, "Aún no tienes playlists", action = "Crear playlist", onAction = { creating = true })
                    }
                }
                "artists", "albums" -> {
                    val saved = state.saved.map { it.item }.filter {
                        if (category == "artists") it is MusicItem.ArtistItem else it is MusicItem.AlbumItem
                    }
                    libraryGrid(saved, 2, category, viewModel::onEvent)
                    if (saved.isEmpty()) item(key = "empty", contentType = "empty") {
                        EmptyState(OndaraIcons.Library, "Sin elementos guardados", message = "Guarda álbumes o sigue artistas para encontrarlos aquí.")
                    }
                }
                else -> {
                    if (category == "songs") item(key = "tabs", contentType = "tabs") {
                        Row(Modifier.padding(horizontal = OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                            listOf(LibraryTab.FAVORITES, LibraryTab.HISTORY).forEach { tab ->
                                OndaraChip(tab.label, state.tab == tab, { viewModel.onEvent(LibraryEvent.SelectTab(tab)) })
                            }
                        }
                    }
                    librarySongs(state, viewModel::onEvent) { menu = it }
                }
            }
        }
        PinNotice(state.notice, { viewModel.onEvent(LibraryEvent.DismissNotice) }, Modifier.align(Alignment.BottomCenter))
    }
    if (creating) NameDialog("Nueva playlist", "Crear", { creating = false }) { name ->
        viewModel.onEvent(LibraryEvent.CreatePlaylist(name))
        creating = false
    }
    menu?.let { song -> SongMenuSheet(song, { menu = null }, { onNavigate(Nav.Artist(it)) }, { onNavigate(Nav.Album(it)) }) }
}

private data class LibraryCategory(val id: String, val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

private val CATEGORIES = listOf(
    LibraryCategory("playlists", "Playlists", OndaraIcons.Playlist),
    LibraryCategory("artists", "Artistas", OndaraIcons.Person),
    LibraryCategory("albums", "Álbumes", OndaraIcons.Album),
    LibraryCategory("songs", "Canciones", OndaraIcons.Note),
    LibraryCategory("device", "En este dispositivo", OndaraIcons.Note),
    LibraryCategory("servers", "Servidores", OndaraIcons.Library),
    LibraryCategory("open-audio", "Abrir archivo de audio", OndaraIcons.Import),
    LibraryCategory("downloads", "Descargas", OndaraIcons.Download),
)

@Composable
private fun CategoryRow(category: LibraryCategory, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(OndaraTheme.shapes.small).background(OndaraTheme.colors.surface)
            .heightIn(min = 56.dp).pressable(onClick = onClick).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(category.icon, null, tint = OndaraTheme.colors.accent)
        Text(category.title, style = OndaraTheme.type.bodyStrong)
    }
}

@Composable
private fun SourceChips(source: PlaylistSource?, onEvent: (LibraryEvent) -> Unit) {
    LazyRow(
        Modifier.padding(vertical = OndaraTheme.spacing.md),
        contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen),
        horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
    ) {
        items(listOf(null) + PlaylistSource.entries, key = { it?.name ?: "all" }, contentType = { "source" }) { value ->
            val label = when (value) {
                null -> "Todo"
                PlaylistSource.ONDARA -> "Ondara"
                PlaylistSource.YOUTUBE -> "YouTube"
                PlaylistSource.SPOTIFY -> "Spotify"
            }
            OndaraChip(label, source == value, { onEvent(LibraryEvent.SourceChanged(value)) })
        }
    }
}

private fun MusicItem.matches(source: PlaylistSource?): Boolean =
    source == null || ((this as? MusicItem.PlaylistItem)?.playlist?.source ?: PlaylistSource.ONDARA) == source

/** O(n + m log m) tiempo y O(n + m) espacio (n playlists, m guardados); sin fecha, las playlists conservan el orden del repositorio. */
internal fun recentLibraryItems(state: LibraryUiState): List<MusicItem> =
    (state.saved.sortedByDescending { it.addedAtMs }.map { it.item } + state.playlists.map { MusicItem.PlaylistItem(it) })
        .distinctBy { it.key }.filter { it.matches(state.source) }

/** Filas no desplazables dentro de la lista: O(n) tiempo y espacio para repartir los elementos. */
private fun LazyListScope.libraryGrid(items: List<MusicItem>, columns: Int, prefix: String, onEvent: (LibraryEvent) -> Unit) {
    items(items.chunked(columns), key = { prefix + it.first().key }, contentType = { "artwork-row-$columns" }) { row ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
            horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md),
        ) {
            row.forEach { item ->
                Column(
                    Modifier.weight(1f).combinedClickable(
                        onClick = { onEvent(LibraryEvent.Open(item)) }, onLongClickLabel = "Fijar o desfijar",
                        onLongClick = { onEvent(LibraryEvent.TogglePin(item)) },
                    ), horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    val cover = Modifier.fillMaxWidth().aspectRatio(1f)
                    if (item is MusicItem.PlaylistItem) PlaylistCover(item.playlist, cover, showTitle = false)
                    else Artwork(item.imageUrl(), cover, shape = if (item is MusicItem.ArtistItem) CircleShape else OndaraTheme.shapes.artwork)
                    Text(item.titleText(), Modifier.fillMaxWidth().padding(top = OndaraTheme.spacing.sm),
                        style = OndaraTheme.type.body, maxLines = 2, textAlign = TextAlign.Center)
                }
            }
            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun PinNotice(message: String?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(message) {
        if (message != null) { delay(2500); onDismiss() }
    }
    if (message != null) Text(
        message,
        modifier.padding(bottom = LocalBottomInset.current).padding(OndaraTheme.spacing.screen).clip(OndaraTheme.shapes.control).background(OndaraTheme.colors.surfaceHigh)
            .padding(OndaraTheme.spacing.lg), style = OndaraTheme.type.bodyStrong, color = OndaraTheme.colors.onBackground,
    )
}

@Suppress("CyclomaticComplexMethod", "LongMethod") // cada filtro de la lista añade su bloque de filas
private fun LazyListScope.librarySongs(state: LibraryUiState, onEvent: (LibraryEvent) -> Unit, onMenu: (Song) -> Unit) {
    val songs = state.songs
    if (songs.isNotEmpty()) {
        if (state.tab == LibraryTab.HISTORY) item(key = "history-summary") {
            val latest = songs.first()
            Row(
                Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = 12.dp)
                    .clip(OndaraTheme.shapes.artwork).background(OndaraTheme.colors.surfaceHigh)
                    .pressable(onClick = { onEvent(LibraryEvent.PlayHistorySong(latest)) }).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically,
            ) {
                Artwork(latest.thumbnailUrl, Modifier.size(88.dp), shape = OndaraTheme.shapes.artwork)
                Column(Modifier.weight(1f)) {
                    Text("Última escucha", style = OndaraTheme.type.caption, color = OndaraTheme.colors.accent)
                    Text(latest.title, style = OndaraTheme.type.title, maxLines = 2)
                    Text(latest.artistLine, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
                }
            }
        }
        item(key = "actions-${state.tab}", contentType = "actions") {
            Row(Modifier.padding(horizontal = OndaraTheme.spacing.screen).padding(bottom = OndaraTheme.spacing.md), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                OndaraButton("Reproducir", { onEvent(LibraryEvent.Play(0)) }, Modifier.weight(1f), icon = OndaraIcons.Play)
                OndaraButton("Aleatorio", { onEvent(LibraryEvent.Play(0, shuffle = true)) }, Modifier.weight(1f), style = ButtonStyle.TONAL, icon = OndaraIcons.Shuffle)
            }
        }
    } else if (state.tab != LibraryTab.DOWNLOADS || state.downloads.isEmpty()) {
        item(key = "empty-${state.tab}", contentType = "empty") {
            when (state.tab) {
                LibraryTab.FAVORITES -> EmptyState(OndaraIcons.Heart, "Aún no hay «me gusta»", message = "Toca el corazón en cualquier canción.")
                LibraryTab.HISTORY -> EmptyState(OndaraIcons.History, "Sin historial", message = "Lo que escuches aparecerá aquí.")
                else -> EmptyState(OndaraIcons.Download, "Sin descargas", message = "Descarga canciones para escucharlas sin conexión.")
            }
        }
    }
    if (state.tab == LibraryTab.DOWNLOADS) {
        if (state.offlineMode) item(key = "offline-banner", contentType = "notice") {
            Text(
                "Modo sin conexión · solo se reproduce y navega lo descargado",
                Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                style = OndaraTheme.type.caption, color = OndaraTheme.colors.accent,
            )
        }
        if (state.downloads.isNotEmpty()) item(key = "download-storage") {
            val used = android.text.format.Formatter.formatFileSize(androidx.compose.ui.platform.LocalContext.current, state.usage.bytes)
            val limit = if (state.usage.hasSongLimit) " · ${state.usage.songs} de ${state.usage.limitSongs}" else ""
            var confirm by remember { mutableStateOf(false) }
            SectionTitle("Audio descargado · $used$limit")
            if (state.usage.songLimitReached || state.usage.byteLimitReached) {
                Text(
                    "Límite de descargas alcanzado. Sube el tope en Ajustes o elimina alguna.",
                    Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.xs),
                    style = OndaraTheme.type.caption, color = OndaraTheme.colors.accent,
                )
            }
            OndaraButton("Eliminar todo", { confirm = true }, style = ButtonStyle.GHOST, icon = OndaraIcons.Delete)
            if (confirm) app.ondara.core.designsystem.component.OndaraDialog("¿Eliminar todas las descargas?", { confirm = false }, "Eliminar", {
                confirm = false
                onEvent(LibraryEvent.ClearDownloads)
            }, text = "Se borrarán el audio descargado y las descargas parciales.")
        }
        val pending = state.downloads.filter { it.status != DownloadStatus.COMPLETED }
        items(pending.size, key = { "pending-" + pending[it].song.id }, contentType = { "pending" }) { i ->
            val info = pending[i]
            SongRow(info.song, {}, trailing = {
                val active = info.status == DownloadStatus.DOWNLOADING || info.status == DownloadStatus.QUEUED
                val action = when (info.status) {
                    DownloadStatus.QUEUED -> "En cola · Pausar"
                    DownloadStatus.DOWNLOADING -> "${(info.progress * 100).toInt()} % · Pausar"
                    DownloadStatus.PAUSED -> "Reanudar"
                    DownloadStatus.NO_SPACE -> "Sin espacio · Reintentar"
                    DownloadStatus.AT_LIMIT -> "Tope alcanzado · Reintentar"
                    else -> "Error · Reintentar"
                }
                OndaraButton(action, {
                    onEvent(if (active) LibraryEvent.PauseDownload(info.song.id) else LibraryEvent.ResumeDownload(info))
                }, style = ButtonStyle.GHOST)
                OndaraIconButton(OndaraIcons.Close, "Cancelar descarga", { onEvent(LibraryEvent.RemoveDownload(info.song.id)) }, size = 18.dp)
            })
        }
    }
    items(songs.size, key = { "${state.tab}-" + songs[it].id }, contentType = { "song" }) { i ->
        val play = if (state.tab == LibraryTab.HISTORY) LibraryEvent.PlayHistorySong(songs[i]) else LibraryEvent.Play(i)
        SongRow(songs[i], { onEvent(play) }, entryIndex = i, onMore = { onMenu(songs[i]) }, trailing = {
            if (state.tab == LibraryTab.DOWNLOADS) Icon(OndaraIcons.Downloaded, "Descargada", tint = OndaraTheme.colors.accent)
        })
    }
    if (state.tab == LibraryTab.HISTORY && songs.isNotEmpty()) item(key = "clear-history") {
        OndaraButton("Borrar historial", { onEvent(LibraryEvent.ClearHistory) },
            Modifier.padding(horizontal = OndaraTheme.spacing.screen), style = ButtonStyle.GHOST, icon = OndaraIcons.Delete)
    }
}
