package app.ondara.feature.library

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.OndaraFlowCover
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.SpotifyChip
import app.ondara.core.designsystem.component.SpotifyIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.Album
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.isOndaraFlow
import app.ondara.core.model.likesPlaylist
import app.ondara.core.model.ondaraFlowItem
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.Nav
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.PlaylistCover
import app.ondara.core.ui.SpotifyMediaRow
import app.ondara.core.ui.titleText

/** Filtros de la biblioteca de Spotify. */
internal enum class SpotifyShelf(val label: String) {
    RECENT("Recientes"),
    PLAYLISTS("Playlists"),
    ALBUMS("Álbumes"),
    ARTISTS("Artistas"),
    DOWNLOADS("Descargas"),
}

@Composable
internal fun SpotifyLibraryContent(
    state: LibraryUiState,
    onEvent: (LibraryEvent) -> Unit,
    onNavigate: (Nav) -> Unit,
    modifier: Modifier = Modifier,
) {
    var shelf by rememberSaveable { mutableStateOf(SpotifyShelf.RECENT) }
    var creating by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf<MusicItem?>(null) }
    val pinned = remember(state.pins) { state.pins.mapTo(HashSet()) { it.key } }
    val saved = remember(state.saved) { state.saved.mapTo(HashSet()) { it.item.key } }
    val rows = remember(state, shelf) { libraryItems(state, shelf) }

    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalBottomInset.current + OndaraTheme.spacing.xxl),
    ) {
        item(key = "__spotify-library-header", contentType = "header") {
            Column(Modifier.statusBarsPadding().padding(top = OndaraTheme.spacing.sm)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AvatarButton(onClick = { onNavigate(Nav.Account) })
                    Spacer(Modifier.weight(1f))
                    SpotifyIconButton(OndaraIcons.Search, "Buscar", { onNavigate(Nav.Search) })
                    Spacer(Modifier.width(OndaraTheme.spacing.sm))
                    SpotifyIconButton(OndaraIcons.Add, "Crear playlist", { creating = true })
                }
                Text(
                    "Tu biblioteca",
                    Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.md),
                    style = OndaraTheme.type.display.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1,
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
                ) {
                    items(SpotifyShelf.entries.toList(), key = { it.name }) { option ->
                        SpotifyChip(option.label, shelf == option, { shelf = option })
                    }
                }
            }
        }
        if (state.offlineMode) item(key = "offline", contentType = "notice") {
            Text(
                "Modo sin conexión · solo se reproduce y navega lo descargado",
                Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                style = OndaraTheme.type.caption, color = OndaraTheme.colors.accent,
            )
        }
        if (shelf == SpotifyShelf.DOWNLOADS) {
            spotifyDownloads(state, onEvent)
        } else if (rows.isEmpty()) item(key = "empty", contentType = "empty") {
            EmptyState(
                OndaraIcons.Library,
                "Tu biblioteca está vacía",
                message = "Guarda canciones, álbumes y artistas para verlos aquí.",
            )
        } else {
            items(rows, key = { it.key }, contentType = { it::class }) { item ->
                val flow = item.isOndaraFlow
                SpotifyLibraryItem(
                    item,
                    pinned = item.key in pinned,
                    onClick = { if (flow) onEvent(LibraryEvent.StartFlow) else onEvent(LibraryEvent.Open(item)) },
                    onLongClick = { if (!flow) menu = item },
                )
            }
        }
    }
    if (creating) {
        NameDialog("Nueva playlist", "Crear", { creating = false }) { name ->
            onEvent(LibraryEvent.CreatePlaylist(name))
            creating = false
        }
    }
    menu?.let { item ->
        SpotifyLibrarySheet(
            item = item,
            pinned = item.key in pinned,
            saved = item.key in saved,
            onDismiss = { menu = null },
            onEvent = onEvent,
        )
    }
}

/** Hoja de opciones al mantener pulsado un elemento, como en la biblioteca de Spotify. */
@Composable
private fun SpotifyLibrarySheet(
    item: MusicItem,
    pinned: Boolean,
    saved: Boolean,
    onDismiss: () -> Unit,
    onEvent: (LibraryEvent) -> Unit,
) {
    val context = LocalContext.current
    val likes = item.key == MixIds.FAVORITES_KEY
    // Una copia local se elimina de verdad; álbumes y artistas solo se quitan de guardados.
    // «Tus me gusta» no se elimina, pero sí se puede desfijar: sigue en la biblioteca, solo deja de encabezarla.
    val removable = !likes && (saved || (item is MusicItem.PlaylistItem && item.playlist.isLocal))
    OndaraSheet(onDismiss) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SpotifyItemCover(item, Modifier.size(56.dp))
            Spacer(Modifier.width(OndaraTheme.spacing.md))
            Column(Modifier.weight(1f)) {
                Text(item.titleText(), style = OndaraTheme.type.title.copy(fontSize = 18.sp), maxLines = 2)
                Text(item.librarySubtitle(), style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            MenuAction(OndaraIcons.Share, "Compartir", {
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, item.shareText()),
                        "Compartir",
                    ),
                )
                onDismiss()
            })
            if (item is MusicItem.PlaylistItem && !MixIds.isVirtual(item.playlist.id)) {
                MenuAction(OndaraIcons.Download, "Descargar playlist", {
                    onEvent(LibraryEvent.DownloadItem(item))
                    onDismiss()
                })
            }
            if (removable) {
                MenuAction(OndaraIcons.Check, "Eliminar de Tu biblioteca", {
                    onEvent(LibraryEvent.RemoveFromLibrary(item))
                    onDismiss()
                }, active = true, emoji = "🗑️")
            }
            MenuAction(OndaraIcons.Pin, if (pinned) "Desfijar de Tu biblioteca" else "Fijar en Tu biblioteca", {
                onEvent(LibraryEvent.TogglePin(item))
                onDismiss()
            }, active = pinned)
        }
    }
}

@Composable
private fun SpotifyItemCover(item: MusicItem, modifier: Modifier) {
    when (item) {
        is MusicItem.PlaylistItem -> PlaylistCover(item.playlist, modifier, shape = OndaraTheme.shapes.small, showTitle = false)
        is MusicItem.AlbumItem -> Artwork(item.album.thumbnailUrl, modifier, shape = OndaraTheme.shapes.small, sizePx = 160)
        is MusicItem.ArtistItem -> Artwork(item.artist.thumbnailUrl, modifier, shape = CircleShape, sizePx = 160)
        is MusicItem.SongItem -> Artwork(item.song.thumbnailUrl, modifier, shape = OndaraTheme.shapes.small, sizePx = 160)
    }
}

private fun MusicItem.librarySubtitle(): String = when (this) {
    is MusicItem.PlaylistItem -> playlistSubtitle(playlist)
    is MusicItem.AlbumItem -> albumSubtitle(album)
    is MusicItem.ArtistItem -> "Artista"
    is MusicItem.SongItem -> "Canción · ${song.artistLine}"
}

private fun MusicItem.shareText(): String = when (this) {
    is MusicItem.PlaylistItem -> {
        val text = listOfNotNull(playlist.title, playlist.author).joinToString(" · ")
        if (playlist.source == PlaylistSource.YOUTUBE && !playlist.isLocal) {
            text + "\nhttps://music.youtube.com/playlist?list=" + playlist.id.removePrefix("VL")
        } else {
            text
        }
    }
    is MusicItem.AlbumItem -> listOfNotNull(album.title, album.artists.joinToString { it.name }.ifEmpty { null }).joinToString(" · ")
    is MusicItem.ArtistItem -> artist.name
    is MusicItem.SongItem -> "${song.title} · ${song.artistLine}"
}

internal fun libraryItems(state: LibraryUiState, shelf: SpotifyShelf): List<MusicItem> {
    val saved = state.saved.map { it.item } + state.pins
    val likes = MusicItem.PlaylistItem(likesPlaylist(state.favorites))
    // Las playlists fijadas encabezan la biblioteca, de la más reciente a la más antigua.
    val pinnedPlaylists = state.pins.filterIsInstance<MusicItem.PlaylistItem>()
    return when (shelf) {
        SpotifyShelf.RECENT -> (pinnedPlaylists + listOf(ondaraFlowItem(), likes) + recentLibraryItems(state)).distinctBy { it.key }
        SpotifyShelf.PLAYLISTS ->
            (pinnedPlaylists + listOf(ondaraFlowItem(), likes) + saved.filterIsInstance<MusicItem.PlaylistItem>() + state.playlists.map { MusicItem.PlaylistItem(it) })
                .distinctBy { it.key }
        SpotifyShelf.ALBUMS -> saved.filterIsInstance<MusicItem.AlbumItem>().distinctBy { it.key }
        SpotifyShelf.ARTISTS -> saved.filterIsInstance<MusicItem.ArtistItem>().distinctBy { it.key }
        SpotifyShelf.DOWNLOADS -> emptyList()
    }
}

/** Descargas en curso y completadas, con pausa, reanudación y elección de red. */
private fun LazyListScope.spotifyDownloads(state: LibraryUiState, onEvent: (LibraryEvent) -> Unit) {
    item(key = "dl-network", contentType = "setting") {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Solo con Wi-Fi", style = OndaraTheme.type.bodyStrong)
                Text(
                    if (state.downloadsWifiOnly) "Las descargas nuevas esperan a una red Wi-Fi" else "Las descargas nuevas usan también datos móviles",
                    style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted,
                )
            }
            OndaraSwitch(state.downloadsWifiOnly, { value -> onEvent(LibraryEvent.SetDownloadsWifiOnly(value)) })
        }
    }
    if (state.downloads.isEmpty()) {
        item(key = "dl-empty", contentType = "empty") {
            EmptyState(OndaraIcons.Download, "Sin descargas", message = "Descarga canciones o playlists para escucharlas sin conexión.")
        }
        return
    }
    val pending = state.downloads.filter { it.status != DownloadStatus.COMPLETED }
    if (pending.isNotEmpty()) {
        item(key = "dl-pending-title", contentType = "title") { SectionTitle("En curso") }
        items(pending, key = { "dl-" + it.song.id }, contentType = { "download" }) { info ->
            SpotifyDownloadTaskRow(info, onEvent)
        }
    }
    val done = state.downloads.filter { it.status == DownloadStatus.COMPLETED }
    if (done.isNotEmpty()) {
        item(key = "dl-done-title", contentType = "title") { SectionTitle("Descargadas") }
        items(done, key = { "dld-" + it.song.id }, contentType = { "download" }) { info ->
            SpotifyDownloadTaskRow(info, onEvent)
        }
    }
}

@Composable
private fun SpotifyDownloadTaskRow(info: DownloadInfo, onEvent: (LibraryEvent) -> Unit) {
    val active = info.status == DownloadStatus.QUEUED || info.status == DownloadStatus.DOWNLOADING
    val retry = info.status == DownloadStatus.NO_SPACE || info.status == DownloadStatus.AT_LIMIT || info.status == DownloadStatus.FAILED
    Row(
        Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(info.song.thumbnailUrl, Modifier.size(48.dp), shape = OndaraTheme.shapes.small, sizePx = 120)
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Column(Modifier.weight(1f)) {
            Text(info.song.title, style = OndaraTheme.type.bodyStrong.copy(fontSize = 16.sp), maxLines = 1)
            Text(downloadSubtitle(info), style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
        }
        when {
            active -> SpotifyIconButton(OndaraIcons.Pause, "Pausar descarga", { onEvent(LibraryEvent.PauseDownload(info.song.id)) }, size = 20.dp)
            retry -> SpotifyIconButton(OndaraIcons.Play, "Reintentar descarga", { onEvent(LibraryEvent.ResumeDownload(info)) }, size = 20.dp)
            info.status == DownloadStatus.PAUSED -> SpotifyIconButton(OndaraIcons.Play, "Reanudar descarga", { onEvent(LibraryEvent.ResumeDownload(info)) }, size = 20.dp)
            else -> Icon(OndaraIcons.Downloaded, "Descargada", tint = OndaraTheme.colors.accent, size = 20.dp)
        }
        SpotifyIconButton(
            if (info.status == DownloadStatus.COMPLETED) OndaraIcons.Delete else OndaraIcons.Close,
            if (info.status == DownloadStatus.COMPLETED) "Eliminar descarga" else "Cancelar descarga",
            { onEvent(LibraryEvent.RemoveDownload(info.song.id)) },
            size = 20.dp,
        )
    }
}

private fun downloadSubtitle(info: DownloadInfo): String = when (info.status) {
    DownloadStatus.QUEUED -> "En cola"
    DownloadStatus.DOWNLOADING -> "${(info.progress * 100).toInt()} %"
    DownloadStatus.COMPLETED -> "Descargada"
    DownloadStatus.PAUSED -> "Pausada"
    DownloadStatus.NO_SPACE -> "Sin espacio"
    DownloadStatus.AT_LIMIT -> "Tope alcanzado"
    DownloadStatus.FAILED -> "Error"
}

@Composable
private fun SpotifyLibraryItem(
    item: MusicItem,
    pinned: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val trail: @Composable () -> Unit = {
        if (pinned) {
            Icon(
                OndaraIcons.Pin, "Fijado",
                tint = OndaraTheme.colors.accent, size = 18.dp,
            )
        }
    }
    when (item) {
        is MusicItem.PlaylistItem -> SpotifyMediaRow(
            title = item.playlist.title,
            subtitle = if (item.isOndaraFlow) "Presionar para empezar" else playlistSubtitle(item.playlist),
            onClick = onClick,
            onLongClick = onLongClick,
            leading = { m ->
                if (item.isOndaraFlow) OndaraFlowCover(m)
                else PlaylistCover(item.playlist, m, shape = OndaraTheme.shapes.small, showTitle = false)
            },
            trailing = trail,
        )
        is MusicItem.AlbumItem -> SpotifyMediaRow(
            title = item.album.title,
            subtitle = albumSubtitle(item.album),
            onClick = onClick,
            onLongClick = onLongClick,
            leading = { m -> Artwork(item.album.thumbnailUrl, m, shape = OndaraTheme.shapes.small, sizePx = 160) },
            trailing = trail,
        )
        is MusicItem.ArtistItem -> SpotifyMediaRow(
            title = item.artist.name,
            subtitle = "Artista",
            onClick = onClick,
            onLongClick = onLongClick,
            shape = CircleShape,
            leading = { m -> Artwork(item.artist.thumbnailUrl, m, shape = CircleShape, sizePx = 160) },
            trailing = trail,
        )
        is MusicItem.SongItem -> SpotifyMediaRow(
            title = item.song.title,
            subtitle = "Canción · ${item.song.artistLine}",
            onClick = onClick,
            onLongClick = onLongClick,
            leading = { m -> Artwork(item.song.thumbnailUrl, m, shape = OndaraTheme.shapes.small, sizePx = 160) },
            trailing = trail,
        )
    }
}

internal fun playlistSubtitle(playlist: Playlist): String {
    if (playlist.id == MixIds.FAVORITES) {
        val count = playlist.songCount?.let { if (it == 1) "1 canción" else "$it canciones" }
        return listOfNotNull("Playlist", count).joinToString(" · ")
    }
    val kind = if (playlist.isLocal) "Playlist" else "Playlist guardada"
    return listOfNotNull(kind, playlist.author).joinToString(" · ")
}

private fun albumSubtitle(album: Album): String =
    listOfNotNull("Álbum", album.artists.joinToString { it.name }.ifEmpty { null }).joinToString(" · ")
