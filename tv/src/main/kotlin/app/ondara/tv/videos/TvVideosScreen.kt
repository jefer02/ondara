package app.ondara.tv.videos

import app.ondara.tv.rememberRevealTopOnFocus
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Song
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
import app.ondara.core.ui.formatDuration
import app.ondara.core.ui.rememberArtworkPalette

@Composable
fun TvVideosScreen(onContentReady: () -> Unit, viewModel: TvVideosViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    TvVideosContent(state, onPlay = viewModel::play, onRetry = viewModel::retry, onContentReady = onContentReady)
}

/**
 * Videos sin ViewModel (también lo usan las pruebas). Arriba, el cartel con un vídeo a todo el ancho; debajo, filas de
 * tarjetas 16:9 con su duración. OK reproduce el vídeo con el resto de su fila en la cola y abre «Reproduciendo» en modo
 * vídeo. La columna recuerda la tarjeta con foco, igual que Inicio.
 */
@Composable
fun TvVideosContent(state: TvVideosState, onPlay: (TvVideoRow, Int) -> Unit, onRetry: () -> Unit, onContentReady: () -> Unit) {
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
    val revealTop = rememberRevealTopOnFocus(list)
    val featured = state.featured
    val featuredRow = state.featuredRow
    val tint = rememberArtworkPalette(featured?.thumbnailUrl)?.dominant
    val ready = !state.loading
    LaunchedEffect(ready) { if (ready) onContentReady() }
    TvBackdrop(tint) {
        when {
            state.loading -> VideosSkeleton()
            state.error != null -> Centered {
                TvMessage(OndaraIcons.Wave, "Sin conexión", "Los videos necesitan internet. Revisa la red del televisor.", action = "Reintentar", onAction = onRetry)
            }
            state.rows.isEmpty() -> Centered {
                TvMessage(OndaraIcons.Video, "No encontramos videos", "YouTube Music no devolvió videos ahora mismo. Prueba otra vez en un rato.", action = "Actualizar", onAction = onRetry)
            }
            else -> ProvideColumnPivot(0.32f) {
                LazyColumn(
                    state = list,
                    modifier = Modifier
                        .fillMaxSize()
                        .focusProperties { onEnter = { if (!memory.restore()) memory.focus(VIDEO_HERO_KEY) } }
                        .focusGroup(),
                    contentPadding = PaddingValues(top = if (featured != null) 0.dp else TvSpacing.safeVertical, bottom = TvSpacing.safeVertical + 40.dp),
                    verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap),
                ) {
                    if (featured != null && featuredRow != null) {
                        item(key = "hero") {
                            VideoHero(
                                featured,
                                onPlay = { onPlay(featuredRow, featuredRow.videos.indexOf(featured).coerceAtLeast(0)) },
                                modifier = Modifier.rememberFocus(memory, VIDEO_HERO_KEY),
                                containerModifier = revealTop,
                            )
                        }
                    }
                    items(state.rows, key = { it.key }) { row ->
                        TvRow(row.title, row.videos, key = { it.id }, subtitle = row.subtitle) { video, focusModifier ->
                            TvCard(
                                title = video.title,
                                subtitle = video.artistLine.ifBlank { null },
                                artworkUrl = video.thumbnailUrl,
                                size = TvCardSize.Video,
                                badge = video.durationSec.takeIf { it > 0 }?.let(::formatDuration),
                                onClick = { onPlay(row, row.videos.indexOf(video)) },
                                modifier = focusModifier.rememberFocus(memory, row.key + "/" + video.id),
                            )
                        }
                    }
                }
            }
        }
    }
}

const val VIDEO_HERO_KEY = "videos/hero"

/**
 * Cartel del vídeo destacado: su miniatura nítida, grande, a la derecha y hasta el borde superior, fundida con el fondo
 * hacia la izquierda y hacia abajo. A la izquierda, el título, artista, duración y «Ver video» (su cola es su fila). Fondo y
 * máscaras en una capa fuera de pantalla (como el cartel de Inicio): al desplazar la lista solo se mueve una textura.
 */
@Composable
private fun VideoHero(video: Song, onPlay: () -> Unit, modifier: Modifier = Modifier, containerModifier: Modifier = Modifier) {
    val colors = OndaraTheme.colors
    Box(containerModifier.fillMaxWidth().height(HERO_HEIGHT)) {
        HeroImage(video.thumbnailUrl, Modifier.align(Alignment.TopEnd))
        Column(
            Modifier
                .fillMaxHeight()
                .width(HERO_TEXT_WIDTH + TvSpacing.contentStart)
                .padding(start = TvSpacing.contentStart, top = TvSpacing.safeVertical, bottom = 12.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            Text(
                "VIDEO DESTACADO",
                style = TvTheme.type.label.copy(letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
                color = colors.onBackground.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            val short = video.title.length <= SHORT_TITLE
            Text(
                video.title,
                style = if (short) TvTheme.type.hero else TvTheme.type.display,
                color = colors.onBackground,
                maxLines = if (short) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            heroMeta(video)?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = TvTheme.type.headline, color = colors.onBackground.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(20.dp))
            TvButton("Ver video", onPlay, modifier, icon = OndaraIcons.Play)
        }
    }
}

/** «Artista · 3:45 · Video oficial»: solo lo que se sabe. */
internal fun heroMeta(video: Song): String? = listOfNotNull(
    video.artistLine.ifBlank { null },
    video.durationSec.takeIf { it > 0 }?.let(::formatDuration),
    "Video oficial".takeIf { video.videoType == MusicVideoType.OFFICIAL_VIDEO },
).joinToString(" · ").ifBlank { null }

/** Miniatura 16:9 del cartel con su fundido: hacia la izquierda (donde va el texto) y hacia abajo (la primera fila). */
@Composable
private fun HeroImage(url: String?, modifier: Modifier) {
    val background = OndaraTheme.colors.background
    BoxWithConstraints(modifier.fillMaxWidth(HERO_IMAGE_FRACTION).fillMaxHeight()) {
        val px = with(LocalDensity.current) { maxWidth.roundToPx() }
        Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
            Artwork(url, Modifier.fillMaxSize(), shape = RectangleShape, sizePx = px)
            Box(
                Modifier.fillMaxSize().drawWithCache {
                    val dim = Brush.horizontalGradient(0f to background.copy(alpha = 0.5f), 0.6f to Color.Transparent, endX = size.width)
                    val left = Brush.horizontalGradient(0f to Color.Transparent, 0.45f to Color.Black, endX = size.width)
                    val bottom = Brush.verticalGradient(0.55f to Color.Black, 1f to Color.Transparent, endY = size.height)
                    onDrawBehind {
                        drawRect(dim)
                        drawRect(left, blendMode = BlendMode.DstIn)
                        drawRect(bottom, blendMode = BlendMode.DstIn)
                    }
                },
            )
        }
    }
}

@Composable
private fun VideosSkeleton() {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap)) {
        Box(Modifier.fillMaxWidth().height(HERO_HEIGHT)) {
            Skeleton(Modifier.align(Alignment.TopEnd).fillMaxWidth(HERO_IMAGE_FRACTION).fillMaxHeight(), shape = RectangleShape)
            Column(Modifier.align(Alignment.BottomStart).padding(start = TvSpacing.contentStart, bottom = 12.dp)) {
                Skeleton(Modifier.size(width = 160.dp, height = 16.dp))
                Spacer(Modifier.height(14.dp))
                Skeleton(Modifier.size(width = 380.dp, height = 48.dp))
                Spacer(Modifier.height(12.dp))
                Skeleton(Modifier.size(width = 260.dp, height = 24.dp))
                Spacer(Modifier.height(24.dp))
                Skeleton(Modifier.size(width = 180.dp, height = 52.dp), shape = OndaraTheme.shapes.large)
            }
        }
        TvSkeletonRow(cardWidth = TvCardSize.Video.width, cardHeight = TvCardSize.Video.height, count = 4)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(start = TvSpacing.contentStart), contentAlignment = Alignment.Center) { content() }
}

/** El cartel y la primera fila caben juntos en 540 dp: al bajar a la primera fila no se desplaza nada. */
private val HERO_HEIGHT = 250.dp
private val HERO_TEXT_WIDTH = 440.dp
private const val HERO_IMAGE_FRACTION = 0.6f
private const val SHORT_TITLE = 22
