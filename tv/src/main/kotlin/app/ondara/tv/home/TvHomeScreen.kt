package app.ondara.tv.home

import app.ondara.tv.rememberRevealTopOnFocus
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicItem
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvButton
import app.ondara.core.tvui.TvCard
import app.ondara.core.tvui.TvCardSize
import app.ondara.core.tvui.TvMessage
import app.ondara.core.tvui.TvRow
import app.ondara.core.tvui.TvSkeletonRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.rememberArtworkPalette
import app.ondara.core.ui.SoftBlurArtwork
import androidx.compose.foundation.border
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import app.ondara.tv.player.vividDim
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import app.ondara.tv.LocalTvNavigate
import app.ondara.tv.TvRoutes

@Composable
fun TvHomeScreen(onContentReady: () -> Unit, onMessage: (String) -> Unit, viewModel: TvHomeViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(viewModel) { viewModel.messages.collect(onMessage) }
    TvHomeContent(state, onPlay = viewModel::play, onRetry = viewModel::retry, onContentReady = onContentReady)
}

/**
 * Inicio sin ViewModel (también lo usan las capturas). La columna recuerda la tarjeta con foco: al volver a Inicio, o
 * al entrar desde la barra lateral, el foco regresa al mismo elemento. Si esa tarjeta ya no existe, va al botón del
 * destacado.
 */
@Composable
fun TvHomeContent(state: TvHomeState, onPlay: (MusicItem) -> Unit, onRetry: () -> Unit, onContentReady: () -> Unit) {
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
    val featured = state.featured
    val revealTop = rememberRevealTopOnFocus(list)
    val tint = rememberArtworkPalette(featured?.artworkUrl)?.dominant
    val ready = state.shelves.isNotEmpty() || state.error != null || !state.loading
    LaunchedEffect(ready) { if (ready) onContentReady() }
    TvBackdrop(tint) {
        when {
            state.loading -> HomeSkeleton()
            state.error != null -> Centered {
                TvMessage(OndaraIcons.Wave, "Sin conexión", "Ondara TV necesita internet para cargar tu música. Revisa la red del televisor.", action = "Reintentar", onAction = onRetry)
            }
            state.shelves.isEmpty() -> Centered {
                TvMessage(OndaraIcons.Note, "Todavía no hay nada aquí", "Cuando escuches música en este televisor aparecerá en Continuar escuchando.", action = "Actualizar", onAction = onRetry)
            }
            else -> ProvideColumnPivot(0.32f) {
                LazyColumn(
                    state = list,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties { onEnter = { if (!memory.restore()) memory.focus(HERO_KEY) } }
                        .focusGroup(),
                    // Con destacado, su cartel llega hasta el borde superior; el margen seguro va dentro del cartel.
                    contentPadding = PaddingValues(top = if (featured != null) 0.dp else TvSpacing.safeVertical, bottom = TvSpacing.safeVertical + 40.dp),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap),
                ) {
                    if (featured != null) {
                        item(key = "hero") {
                            val navigate = LocalTvNavigate.current
                            Hero(
                                featured,
                                playing = state.featuredPlaying,
                                paused = state.featuredPaused,
                                onPlay = { if (state.featuredPlaying) navigate(TvRoutes.NOW) else onPlay(featured) },
                                modifier = Modifier.rememberFocus(memory, HERO_KEY),
                                containerModifier = revealTop,
                            )
                        }
                    }
                    items(state.shelves, key = { it.key }) { shelf ->
                        TvRow(shelf.title, shelf.items, key = { it.key }) { item, focusModifier ->
                            TvCard(
                                title = item.title,
                                subtitle = item.subtitle,
                                artworkUrl = item.artworkUrl,
                                round = item is MusicItem.ArtistItem,
                                onClick = { onPlay(item) },
                                modifier = focusModifier.rememberFocus(memory, shelf.key + "/" + item.key),
                            )
                        }
                    }
                }
            }
        }
    }
}

const val HERO_KEY = "hero/play"

/**
 * Cartel del destacado: la portada muy desenfocada a todo el ancho detrás del título, fundida con el fondo por abajo.
 * Va en una capa fuera de pantalla: se pinta una vez y al desplazar la lista solo se mueve la textura.
 */
@Composable
private fun Hero(item: MusicItem, playing: Boolean, paused: Boolean, onPlay: () -> Unit, modifier: Modifier = Modifier, containerModifier: Modifier = Modifier) {
    // El destacado y la primera fila caben juntos en 540 dp: al bajar a la primera fila nada se desplaza.
    val size = 180.dp
    val px = with(LocalDensity.current) { size.roundToPx() }
    val colors = OndaraTheme.colors
    Box(containerModifier.fillMaxWidth()) {
        HeroBackdrop(item.artworkUrl, Modifier.matchParentSize())
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal, top = TvSpacing.safeVertical, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(size).border(1.dp, Color.White.copy(alpha = 0.14f), OndaraTheme.shapes.large).clip(OndaraTheme.shapes.large)) {
                Artwork(item.artworkUrl, Modifier.fillMaxSize(), shape = OndaraTheme.shapes.large, sizePx = px)
            }
            Spacer(Modifier.width(36.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        paused -> "EN PAUSA"
                        playing -> "SONANDO AHORA"
                        else -> "PARA ESCUCHAR AHORA"
                    },
                    style = TvTheme.type.label.copy(letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.onBackground.copy(alpha = 0.78f),
                )
                Spacer(Modifier.height(8.dp))
                Text(item.title, style = TvTheme.type.hero, color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
                item.subtitle?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = TvTheme.type.headline, color = colors.onBackground.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(24.dp))
                if (playing) {
                    TvButton("Ver reproductor", onPlay, modifier, icon = OndaraIcons.Headphones)
                } else {
                    TvButton("Reproducir", onPlay, modifier, icon = OndaraIcons.Play)
                }
            }
        }
    }
}

/** El cartel se desvanece hacia abajo con una máscara (`DstIn`): debajo sigue el fondo teñido sin costura. */
@Composable
private fun HeroBackdrop(url: String?, modifier: Modifier) {
    val background = OndaraTheme.colors.background
    Box(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        SoftBlurArtwork(url, Modifier.fillMaxSize(), colorFilter = HERO_DIM, allowMinimal = true)
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val side = Brush.horizontalGradient(0f to background.copy(alpha = 0.55f), 0.5f to Color.Transparent, endX = size.width)
                val mask = Brush.verticalGradient(0.3f to Color.Black, 1f to Color.Transparent, endY = size.height)
                onDrawBehind {
                    drawRect(side)
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            },
        )
    }
}

/** La portada del cartel, más saturada y al 78 % de brillo: el título blanco encima se lee con holgura. */
private val HERO_DIM = vividDim(0.78f)

@Composable
private fun HomeSkeleton() {
    Column(Modifier.fillMaxSize().padding(top = TvSpacing.safeVertical), verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap)) {
        Row(Modifier.padding(start = TvSpacing.contentStart), verticalAlignment = Alignment.CenterVertically) {
            Skeleton(Modifier.size(180.dp), shape = OndaraTheme.shapes.large)
            Spacer(Modifier.width(36.dp))
            Column {
                Skeleton(Modifier.size(width = 160.dp, height = 16.dp))
                Spacer(Modifier.height(14.dp))
                Skeleton(Modifier.size(width = 420.dp, height = 48.dp))
                Spacer(Modifier.height(12.dp))
                Skeleton(Modifier.size(width = 260.dp, height = 24.dp))
                Spacer(Modifier.height(28.dp))
                Skeleton(Modifier.size(width = 180.dp, height = 52.dp), shape = OndaraTheme.shapes.large)
            }
        }
        TvSkeletonRow(cardWidth = TvCardSize.Square.width)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(start = TvSpacing.contentStart), contentAlignment = Alignment.Center) { content() }
}

/** Texto de tarjeta para cada tipo de elemento. */
val MusicItem.title: String
    get() = when (this) {
        is MusicItem.SongItem -> song.title
        is MusicItem.AlbumItem -> album.title
        is MusicItem.ArtistItem -> artist.name
        is MusicItem.PlaylistItem -> playlist.title
    }

val MusicItem.subtitle: String?
    get() = when (this) {
        is MusicItem.SongItem -> song.artistLine.ifBlank { null }
        is MusicItem.AlbumItem -> album.artists.joinToString(", ") { it.name }.ifBlank { album.year?.toString() }
        is MusicItem.ArtistItem -> "Artista"
        is MusicItem.PlaylistItem -> playlist.author?.ifBlank { null } ?: "Playlist"
    }

val MusicItem.artworkUrl: String?
    get() = when (this) {
        is MusicItem.SongItem -> song.thumbnailUrl
        is MusicItem.AlbumItem -> album.thumbnailUrl
        is MusicItem.ArtistItem -> artist.thumbnailUrl
        is MusicItem.PlaylistItem -> playlist.thumbnailUrl
    }
