package app.ondara.core.ui

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.SpotifyDownloadBubble
import app.ondara.core.designsystem.component.SpotifyDownloadedBadge
import app.ondara.core.designsystem.component.SpotifyIconButton
import app.ondara.core.designsystem.component.SpotifyLikeBubble
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song

/** Fila de canción con la jerarquía de Spotify: portada, título/artista y acciones a la derecha. */
@Composable
fun SpotifySongRow(
    song: Song,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onMore: (() -> Unit)? = null,
    downloaded: Boolean = false,
) {
    val colors = OndaraTheme.colors
    Row(
        modifier.fillMaxWidth().pressable(onClick = onClick)
            .padding(horizontal = OndaraTheme.spacing.screen, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(song.thumbnailUrl, Modifier.size(52.dp), shape = OndaraTheme.shapes.small, sizePx = 160)
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                style = OndaraTheme.type.bodyStrong.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (downloaded) {
                    SpotifyDownloadedBadge(size = 16.dp)
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    song.artistLine,
                    Modifier.weight(1f, fill = false),
                    style = OndaraTheme.type.body.copy(fontSize = 13.sp),
                    color = colors.onMuted,
                    maxLines = 1,
                )
            }
        }
        when {
            !song.isLocal -> SpotifySongLike(song, onMore)
            onMore != null -> SpotifyIconButton(OndaraIcons.More, "Más opciones de ${song.title}", onMore, tint = colors.onMuted, size = 20.dp)
        }
    }
}

/**
 * Bolita «+» de una fila de canción: un toque añade o quita de Tus me gusta y una pulsación larga
 * abre el menú completo (cola, radio, descarga, añadir a playlist…).
 */
@Composable
private fun SpotifySongLike(
    song: Song,
    onMore: (() -> Unit)?,
    viewModel: SongActionsViewModel = hiltViewModel(),
) {
    val liked by remember(song.id) { viewModel.isFavorite(song.id) }.collectAsStateWithLifecycle(false)
    SpotifyLikeBubble(
        liked = liked,
        onClick = { viewModel.toggleFavorite(song) },
        onLongClick = onMore,
    )
}

/** Fila de biblioteca tipo Spotify: portada a la izquierda, título/subtítulo y acción opcional. */
@Composable
fun SpotifyMediaRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = OndaraTheme.shapes.small,
    onLongClick: (() -> Unit)? = null,
    leading: @Composable (Modifier) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClickLabel = "Más opciones", onLongClick = onLongClick)
            .padding(horizontal = OndaraTheme.spacing.screen, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        androidx.compose.foundation.layout.Box(Modifier.size(58.dp).clip(shape)) { leading(Modifier.matchParentSize()) }
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = OndaraTheme.type.bodyStrong.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
            if (subtitle.isNotEmpty()) Text(
                subtitle,
                style = OndaraTheme.type.body.copy(fontSize = 13.sp),
                color = OndaraTheme.colors.onMuted,
                maxLines = 1,
            )
        }
        trailing?.invoke()
    }
}

/** Fila de playlist con la bolita de descarga a la derecha. */
@Composable
fun SpotifyPlaylistRow(
    playlist: Playlist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    downloaded: Boolean = false,
    progress: Float? = null,
    subtitle: String = "Playlist" + playlist.author?.let { " · $it" }.orEmpty(),
) {
    SpotifyMediaRow(
        title = playlist.title,
        subtitle = subtitle,
        onClick = onClick,
        modifier = modifier,
        shape = OndaraTheme.shapes.small,
        onLongClick = onLongClick,
        leading = { m -> PlaylistCover(playlist, m, shape = OndaraTheme.shapes.small, showTitle = false) },
        trailing = onDownload?.let { click ->
            {
                SpotifyDownloadBubble(
                    onClick = click,
                    downloaded = downloaded,
                    progress = progress,
                    contentDescription = if (downloaded) "Playlist descargada" else "Descargar ${playlist.title}",
                )
            }
        },
    )
}

/** Fila de artista: la portada es circular, como en Spotify. */
@Composable
fun SpotifyArtistRow(
    title: String,
    subtitle: String,
    imageUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
) {
    SpotifyMediaRow(
        title = title,
        subtitle = subtitle,
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        onLongClick = onLongClick,
        leading = { m -> Artwork(imageUrl, m, shape = CircleShape, sizePx = 160) },
    )
}
