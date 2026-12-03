// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/search/SearchDesign.kt (SearchField, SearchCategoryRow, SearchSectionHeader, SearchArtwork,
// searchCardBorder) y OnlineSearchResult.kt (TopResultCard).
package app.ondara.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicItem
import app.ondara.core.model.SearchFilter
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.SoftBlurArtwork

/** Márgenes y medidas de la referencia (SearchDesign.kt). */
internal val MochySearchPadding = 24.dp
private val MochyFieldHeight = 48.dp
private val MochyChipHeight = 34.dp
private val MochyCardRadius = 16.dp

/** Chips del tema Ondara: «Todo · Música · Artista · Video · Álbum · Playlist». */
internal val MOCHY_FILTERS = listOf(
    SearchFilter.ALL to "Todo", SearchFilter.SONGS to "Música", SearchFilter.ARTISTS to "Artista",
    SearchFilter.VIDEOS to "Video", SearchFilter.ALBUMS to "Álbum", SearchFilter.PLAYLISTS to "Playlist",
)

/**
 * Barra redondeada de 48 dp: flecha atrás a la izquierda (borra la búsqueda) mientras hay texto, lupa si está vacía.
 * Los colores salen de la paleta del tema (en oscuro equivalen a los grises de la referencia).
 */
@Composable
internal fun MochySearchField(state: SearchUiState, onEvent: (SearchEvent) -> Unit, onSubmit: () -> Unit) {
    val colors = OndaraTheme.colors
    val active = state.query.isNotEmpty() || state.submitted.isNotEmpty()
    Row(
        Modifier.padding(horizontal = MochySearchPadding).fillMaxWidth().height(MochyFieldHeight)
            .clip(RoundedCornerShape(50)).background(colors.surface).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (active) {
            OndaraIconButton(OndaraIcons.Back, "Borrar búsqueda", { onEvent(SearchEvent.Clear) }, tint = colors.onMuted, size = 20.dp)
        } else {
            Box(Modifier.size(OndaraTheme.spacing.touch), contentAlignment = Alignment.Center) {
                Icon(OndaraIcons.Search, null, tint = colors.onMuted, size = 20.dp)
            }
        }
        Box(Modifier.weight(1f).padding(end = 12.dp), contentAlignment = Alignment.CenterStart) {
            if (state.query.isEmpty()) {
                Text("Artistas, canciones, letras y más", style = OndaraTheme.type.body.copy(fontSize = 15.sp),
                    color = colors.onMuted.copy(alpha = 0.8f), maxLines = 1)
            }
            BasicTextField(
                value = state.query,
                onValueChange = { onEvent(SearchEvent.QueryChanged(it)) },
                singleLine = true,
                textStyle = OndaraTheme.type.body.merge(TextStyle(color = colors.onBackground, fontSize = 15.sp)),
                cursorBrush = SolidColor(colors.onBackground),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** Fila de chips de 34 dp: el elegido en el color del texto con letra del fondo (blanco y negro en oscuro). */
@Composable
internal fun MochyFilterChips(selected: SearchFilter, onSelect: (SearchFilter) -> Unit) {
    val colors = OndaraTheme.colors
    LazyRow(
        Modifier.fillMaxWidth().padding(vertical = 14.dp),
        contentPadding = PaddingValues(horizontal = MochySearchPadding),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        items(MOCHY_FILTERS, key = { it.first }, contentType = { "chip" }) { (filter, label) ->
            val on = filter == selected
            Box(
                Modifier.height(MochyChipHeight).clip(RoundedCornerShape(50))
                    .background(if (on) colors.onBackground else colors.surface)
                    .pressable(role = Role.Tab) { onSelect(filter) }
                    .semantics { this.selected = on }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = OndaraTheme.type.label.copy(fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    color = if (on) colors.background else colors.onBackground, maxLines = 1)
            }
        }
    }
}

/** Título de sección de 22 sp en negrita con una regla de 1 dp encima (salvo el primero). */
@Composable
internal fun MochySectionHeader(title: String, ruleAbove: Boolean) {
    Column(Modifier.fillMaxWidth().padding(horizontal = MochySearchPadding)) {
        if (ruleAbove) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(OndaraTheme.colors.outline))
            Spacer(Modifier.height(18.dp))
        } else {
            Spacer(Modifier.height(8.dp))
        }
        Text(title, style = OndaraTheme.type.title.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
            color = OndaraTheme.colors.onBackground, maxLines = 1)
        Spacer(Modifier.height(16.dp))
    }
}

/**
 * Tarjeta grande de «Resultados principales»: portada desenfocada al 55 % con degradado negro 35→62→88 %,
 * carátula de 108 dp (círculo si es artista), título 17 sp y botón blanco de 46 dp con «Reproducir» si no es artista.
 * El desenfoque es el de [SoftBlurArtwork] (una vez en CPU), que en el nivel mínimo o sin desenfoque es un degradado.
 */
@Composable
internal fun MochyTopResultCard(item: MusicItem, onClick: () -> Unit, onPlay: (() -> Unit)?) {
    val colors = OndaraTheme.colors
    val shape = RoundedCornerShape(MochyCardRadius)
    val artist = item is MusicItem.ArtistItem
    Box(
        // 22 dp bajo la tarjeta antes de la siguiente sección, como la referencia.
        Modifier.padding(start = MochySearchPadding, end = MochySearchPadding, bottom = 22.dp).fillMaxWidth().clip(shape)
            .background(colors.surface).border(Dp.Hairline, Color.White.copy(alpha = 0.05f), shape).pressable(onClick = onClick),
    ) {
        val thumb = item.thumbnail()
        if (thumb != null) {
            SoftBlurArtwork(thumb, Modifier.matchParentSize().graphicsLayer { alpha = 0.55f })
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.35f), 0.55f to Color.Black.copy(alpha = 0.62f), 1f to Color.Black.copy(alpha = 0.88f),
            )))
        }
        Column(Modifier.padding(16.dp)) {
            Artwork(thumb, Modifier.size(108.dp), shape = if (artist) CircleShape else RoundedCornerShape(8.dp), sizePx = 384)
            Spacer(Modifier.height(14.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    // Sobre la portada oscurecida el texto va en blanco, como en la referencia.
                    val ink = if (thumb != null) Color.White else colors.onBackground
                    Text(item.title(), style = OndaraTheme.type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.Bold), color = ink, maxLines = 1)
                    Spacer(Modifier.height(2.dp))
                    Text(item.detail(), style = OndaraTheme.type.caption.copy(fontSize = 12.sp),
                        color = if (thumb != null) Color.White.copy(alpha = 0.62f) else colors.onMuted, maxLines = 1)
                }
                if (onPlay != null) {
                    Spacer(Modifier.width(12.dp))
                    OndaraIconButton(OndaraIcons.Play, "Reproducir", onPlay, tint = Color.Black, container = Color.White,
                        size = 22.dp, containerSize = 46.dp)
                }
            }
        }
    }
}

private fun MusicItem.thumbnail(): String? = when (this) {
    is MusicItem.SongItem -> song.thumbnailUrl
    is MusicItem.ArtistItem -> artist.thumbnailUrl
    is MusicItem.AlbumItem -> album.thumbnailUrl
    is MusicItem.PlaylistItem -> playlist.thumbnailUrl
}

private fun MusicItem.title(): String = when (this) {
    is MusicItem.SongItem -> song.title
    is MusicItem.ArtistItem -> artist.name
    is MusicItem.AlbumItem -> album.title
    is MusicItem.PlaylistItem -> playlist.title
}

/** «Artista», «Canción · Autor», «Álbum · Autor · Año», «Playlist · Autor», separados con « • » como la referencia. */
private fun MusicItem.detail(): String = when (this) {
    is MusicItem.SongItem -> listOf(if (song.isMusicVideo()) "Video" else "Canción", song.artistLine).filter { it.isNotBlank() }
    is MusicItem.ArtistItem -> listOf("Artista")
    is MusicItem.AlbumItem -> listOfNotNull("Álbum", album.artists.joinToString(", ") { it.name }.takeIf { it.isNotBlank() }, album.year?.toString())
    is MusicItem.PlaylistItem -> listOfNotNull("Playlist", playlist.author?.takeIf { it.isNotBlank() })
}.joinToString("  •  ")
