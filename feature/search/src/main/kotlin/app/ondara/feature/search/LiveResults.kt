package app.ondara.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicItem
import app.ondara.core.model.SearchCorrection
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.SwipeToQueue

/** Título, subtítulo con tipo ("Canción · artista") y portada de cualquier elemento. O(1). */
internal fun MusicItem.searchDisplay(): Triple<String, String, String?> = when (this) {
    is MusicItem.SongItem -> Triple(song.title, "Canción · ${song.artistLine}", song.thumbnailUrl)
    is MusicItem.AlbumItem -> Triple(
        album.title,
        listOf("Álbum", album.artists.joinToString { it.name }).filter { it.isNotBlank() }.joinToString(" · "),
        album.thumbnailUrl,
    )
    is MusicItem.ArtistItem -> Triple(artist.name, "Artista", artist.thumbnailUrl)
    is MusicItem.PlaylistItem -> Triple(playlist.title, listOfNotNull("Playlist", playlist.author).joinToString(" · "), playlist.thumbnailUrl)
}

/**
 * Fila de "Mejor resultado" mientras se escribe (REF 8‑E): portada con ▶ superpuesto en las canciones
 * (reproduce sin salir de la búsqueda), título, tipo y artista, y ⋯.
 */
@Composable
internal fun LiveResultRow(item: MusicItem, onOpen: () -> Unit, onPlay: (() -> Unit)?, onMore: (() -> Unit)?) {
    if (item is MusicItem.SongItem) SwipeToQueue(item.song) { LiveResultRowContent(item, onOpen, onPlay, onMore) }
    else LiveResultRowContent(item, onOpen, onPlay, onMore)
}

@Composable
private fun LiveResultRowContent(item: MusicItem, onOpen: () -> Unit, onPlay: (() -> Unit)?, onMore: (() -> Unit)?) {
    val (title, subtitle, image) = item.searchDisplay()
    val spacing = OndaraTheme.spacing
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onOpen).padding(horizontal = spacing.screen, vertical = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = if (item is MusicItem.ArtistItem) CircleShape else OndaraTheme.shapes.small
        Box(Modifier.size(52.dp).clip(shape)) {
            Artwork(image, Modifier.size(52.dp), shape = shape, sizePx = 160)
            if (onPlay != null) {
                Box(
                    Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.32f)).pressable(onClick = onPlay)
                        .semantics { contentDescription = "Reproducir $title" },
                    contentAlignment = Alignment.Center,
                ) { Icon(OndaraIcons.Play, null, tint = Color.White, size = 22.dp) }
            }
        }
        Spacer(Modifier.width(spacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = OndaraTheme.type.headline, maxLines = 1)
            Label(subtitle, maxLines = 1)
        }
        if (onMore != null) OndaraIconButton(OndaraIcons.More, "Más opciones de $title", onMore, size = 18.dp)
    }
}

/** Búsqueda reciente (REF 8‑H): portada, título, tipo, ⊕ (a la cola, solo canciones) y ✕. */
@Composable
internal fun RecentItemRow(item: MusicItem, onOpen: () -> Unit, onQueue: (() -> Unit)?, onRemove: () -> Unit) {
    if (item is MusicItem.SongItem) SwipeToQueue(item.song) { RecentItemRowContent(item, onOpen, onQueue, onRemove) }
    else RecentItemRowContent(item, onOpen, onQueue, onRemove)
}

@Composable
private fun RecentItemRowContent(item: MusicItem, onOpen: () -> Unit, onQueue: (() -> Unit)?, onRemove: () -> Unit) {
    val (title, subtitle, image) = item.searchDisplay()
    val spacing = OndaraTheme.spacing
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onOpen).padding(start = spacing.screen, end = spacing.xs, top = spacing.xs, bottom = spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(image, Modifier.size(52.dp), shape = if (item is MusicItem.ArtistItem) CircleShape else OndaraTheme.shapes.small, sizePx = 160)
        Spacer(Modifier.width(spacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = OndaraTheme.type.headline, maxLines = 1)
            Label(subtitle, maxLines = 1)
        }
        if (onQueue != null) OndaraIconButton(OndaraIcons.Add, "Reproducir $title a continuación", onQueue, size = 18.dp)
        OndaraIconButton(OndaraIcons.Close, "Quitar $title de recientes", onRemove, size = 16.dp)
    }
}

/** Tarjeta grande de artista cuando la consulta coincide claramente con su nombre. */
@Composable
internal fun ArtistHeroCard(item: MusicItem.ArtistItem, onClick: () -> Unit) {
    val spacing = OndaraTheme.spacing
    Row(
        Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm).fillMaxWidth().clip(OndaraTheme.shapes.large)
            .background(OndaraTheme.colors.surface).pressable(onClick = onClick).padding(spacing.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(item.artist.thumbnailUrl, Modifier.size(96.dp), shape = CircleShape, sizePx = 320)
        Spacer(Modifier.width(spacing.lg))
        Column(Modifier.weight(1f)) {
            Label("Artista")
            Text(item.artist.name, style = OndaraTheme.type.title.copy(fontWeight = FontWeight.Bold), maxLines = 2)
            item.artist.subscribers?.let { Label(it, maxLines = 1) }
        }
        Icon(OndaraIcons.ChevronRight, null, tint = OndaraTheme.colors.onMuted, size = 20.dp)
    }
}

/** "Mostrando resultados para X · Buscar en su lugar Y". */
@Composable
internal fun CorrectionBanner(correction: SearchCorrection, onSearchInstead: () -> Unit) {
    val spacing = OndaraTheme.spacing
    Column(Modifier.fillMaxWidth().padding(horizontal = spacing.screen, vertical = spacing.sm)) {
        Text("Mostrando resultados para «${correction.corrected}»", style = OndaraTheme.type.body, maxLines = 2)
        Text(
            "Buscar en su lugar «${correction.original}»",
            Modifier.pressable(onClick = onSearchInstead).padding(vertical = spacing.xs),
            style = OndaraTheme.type.bodyStrong, color = OndaraTheme.colors.accent, maxLines = 2,
        )
    }
}
