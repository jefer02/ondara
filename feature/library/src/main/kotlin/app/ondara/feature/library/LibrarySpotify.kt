package app.ondara.feature.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.SpotifyChip
import app.ondara.core.designsystem.component.SpotifyIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.Album
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.Nav
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.PlaylistCover
import app.ondara.core.ui.SpotifyMediaRow

/** Filtros de la biblioteca de Spotify. */
private enum class SpotifyShelf(val label: String) {
    RECENT("Recientes"),
    PLAYLISTS("Playlists"),
    ALBUMS("Álbumes"),
    ARTISTS("Artistas"),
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
    val pinned = remember(state.pins) { state.pins.mapTo(HashSet()) { it.key } }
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
        if (rows.isEmpty()) item(key = "empty", contentType = "empty") {
            EmptyState(
                OndaraIcons.Library,
                "Tu biblioteca está vacía",
                message = "Guarda canciones, álbumes y artistas para verlos aquí.",
            )
        } else {
            items(rows, key = { it.key }, contentType = { it::class }) { item ->
                SpotifyLibraryItem(
                    item,
                    pinned = item.key in pinned,
                    onClick = { onEvent(LibraryEvent.Open(item)) },
                    onLongClick = { onEvent(LibraryEvent.TogglePin(item)) },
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
}

private fun libraryItems(state: LibraryUiState, shelf: SpotifyShelf): List<MusicItem> {
    val saved = state.saved.map { it.item } + state.pins
    return when (shelf) {
        SpotifyShelf.RECENT -> recentLibraryItems(state)
        SpotifyShelf.PLAYLISTS -> (saved.filterIsInstance<MusicItem.PlaylistItem>() + state.playlists.map { MusicItem.PlaylistItem(it) }).distinctBy { it.key }
        SpotifyShelf.ALBUMS -> saved.filterIsInstance<MusicItem.AlbumItem>().distinctBy { it.key }
        SpotifyShelf.ARTISTS -> saved.filterIsInstance<MusicItem.ArtistItem>().distinctBy { it.key }
    }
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
            subtitle = playlistSubtitle(item.playlist),
            onClick = onClick,
            onLongClick = onLongClick,
            leading = { m -> PlaylistCover(item.playlist, m, shape = OndaraTheme.shapes.small, showTitle = false) },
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

private fun playlistSubtitle(playlist: Playlist): String {
    val kind = if (playlist.isLocal) "Playlist" else "Playlist guardada"
    return listOfNotNull(kind, playlist.author).joinToString(" · ")
}

private fun albumSubtitle(album: Album): String =
    listOfNotNull("Álbum", album.artists.joinToString { it.name }.ifEmpty { null }).joinToString(" · ")
