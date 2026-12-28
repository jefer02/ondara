package app.ondara.tv.browse

import app.ondara.tv.rememberRevealTopOnFocus
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvButton
import app.ondara.core.tvui.TvCard
import app.ondara.core.tvui.TvCardSize
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvMessage
import app.ondara.core.tvui.TvRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.focusBorderColor
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberFocusProgress
import app.ondara.core.tvui.rememberFocusedState
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.core.tvui.tryFocus
import app.ondara.core.tvui.tvClickable
import app.ondara.core.tvui.tvFocusFrame
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.rememberArtworkPalette
import app.ondara.tv.player.vividDim

@Composable
fun rememberTvBrowseStack(): TvBrowseStack = rememberSaveable(saver = TvBrowseStack.Saver) { TvBrowseStack(emptyList()) }

/**
 * Raíz de una pantalla con detalles encima (Buscar, Biblioteca). Solo compone el nivel visible; cada nivel guarda su
 * estado (listas, memoria de foco) con un `SaveableStateHolder`, así que al cerrar un detalle la pantalla anterior
 * vuelve con la misma posición y el foco en la misma tarjeta. Atrás cierra el detalle solo si el foco está en el
 * contenido: desde la barra lateral sigue la regla general (Inicio, salir).
 */
@Composable
fun TvBrowseHost(
    stack: TvBrowseStack,
    root: @Composable () -> Unit,
    detail: @Composable (ref: TvDetailRef, back: () -> Unit) -> Unit,
) {
    val holder = rememberSaveableStateHolder()
    val entry = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val levelKey = stack.levelKey
    // Cerrar un nivel libera su estado guardado: la pila nunca acumula más de MAX_DEPTH niveles en memoria.
    val back: () -> Unit = remember(stack, holder) { { stack.pop()?.let(holder::removeState) } }
    BackHandler(enabled = focused && stack.top != null, onBack = back)
    Box(
        Modifier
            .fillMaxSize()
            .onFocusChanged { focused = it.hasFocus }
            .focusRequester(entry)
            .focusGroup(),
    ) {
        key(levelKey) {
            holder.SaveableStateProvider(levelKey) {
                val top = stack.top
                if (top == null) root() else detail(top, back)
            }
        }
    }
    // Al abrir o cerrar un detalle el foco entra en el nivel nuevo; cada nivel lo lleva a su último elemento. El primer
    // nivel lo enfoca la raíz de la TV (cuando el contenido está listo), no aquí.
    var shown by remember { mutableStateOf(levelKey) }
    LaunchedEffect(levelKey) {
        if (shown == levelKey) return@LaunchedEffect
        shown = levelKey
        repeat(FOCUS_FRAMES) {
            withFrameNanos { }
            if (tryFocus(entry)) return@LaunchedEffect
        }
    }
}

private const val FOCUS_FRAMES = 6

/** Detalle con datos reales: estado del [TvDetailViewModel] (en caché LRU) y sus acciones. */
@Composable
fun TvDetailRoute(ref: TvDetailRef, viewModel: TvDetailViewModel, open: (TvDetailRef) -> Unit, back: () -> Unit) {
    val flow = remember(ref) { viewModel.state(ref) }
    val state by flow.collectAsStateWithLifecycle()
    val actions = remember(ref, viewModel, open, back) {
        TvDetailActions(
            play = { index, shuffle -> viewModel.play(ref, index, shuffle) },
            item = { item ->
                val next = item.detailRef()
                if (next == null) {
                    viewModel.playItem(item)
                } else {
                    viewModel.recordOpened(item)
                    open(next)
                }
            },
            retry = { viewModel.retry(ref) },
            back = back,
        )
    }
    TvDetailContent(state, actions)
}

/** Fila de tarjetas: la portada se pide al tamaño exacto; vídeos en 16:9, artistas redondos. */
@Composable
fun TvTileRow(
    shelf: TvTileShelf,
    memory: TvFocusMemory,
    onClick: (TvTile) -> Unit,
    modifier: Modifier = Modifier,
) {
    TvRow(shelf.title, shelf.tiles, key = { it.key }, modifier, subtitle = shelf.subtitle) { tile, focusModifier ->
        TvCard(
            title = tile.title,
            subtitle = tile.subtitle,
            artworkUrl = tile.artworkUrl,
            onClick = { onClick(tile) },
            modifier = focusModifier.rememberFocus(memory, tileFocusKey(shelf.key, tile.key)),
            size = if (tile.wide) TvCardSize.Wide else TvCardSize.Square,
            round = tile.round,
        )
    }
}

fun tileFocusKey(shelf: String, tile: String) = "$shelf/$tile"

/**
 * Canción en una lista vertical (detalle). Enfocable en todo su ancho; con foco se ilumina el fondo y aparece el borde,
 * sin escalar (las listas largas no bailan). [number] = número de pista (álbum); sin él, miniatura.
 */
@Composable
fun TvSongRow(song: Song, number: Int?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val idle = colors.surface.copy(alpha = 0f)
    val active = colors.surfaceHigh
    val border = focusBorderColor
    val thumbPx = with(LocalDensity.current) { SONG_THUMB.roundToPx() }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .semantics(mergeDescendants = true) { contentDescription = listOf(song.title, song.artistLine).filter { it.isNotBlank() }.joinToString(", ") }
            .tvClickable(onClick = onClick, onFocus = { focused = it }, label = song.title)
            .tvFocusFrame(progress, RoundedCornerShape(14.dp), glow = false, borderColor = border, scale = 1f, border = 2.dp)
            .drawBehind { drawRoundRect(lerp(idle, active, progress.value), cornerRadius = CornerRadius(14.dp.toPx())) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (number != null) {
            Text(
                number.toString(),
                style = TvTheme.type.body,
                color = colors.onMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.width(SONG_THUMB),
            )
        } else {
            Artwork(song.thumbnailUrl, Modifier.size(SONG_THUMB), shape = OndaraTheme.shapes.small, sizePx = thumbPx)
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, style = TvTheme.type.bodyStrong, color = colors.onBackground, maxLines = 1)
            if (song.artistLine.isNotBlank()) {
                Text(song.artistLine, style = TvTheme.type.label, color = colors.onMuted, maxLines = 1)
            }
        }
        if (song.durationSec > 0) {
            Spacer(Modifier.width(18.dp))
            Text(formatDuration(song.durationSec), style = TvTheme.type.label, color = colors.onMuted, maxLines = 1)
        }
    }
}

private val SONG_THUMB = 44.dp

/** `m:ss` o `h:mm:ss`. Pura. */
fun formatDuration(seconds: Int): String {
    val s = seconds.coerceAtLeast(0)
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = s % 60
    fun two(n: Int) = n.toString().padStart(2, '0')
    return if (h > 0) "$h:${two(m)}:${two(sec)}" else "$m:${two(sec)}"
}

/** Acciones del detalle. Clase estable: pasarla no recompone. */
@Immutable
class TvDetailActions(
    val play: (index: Int, shuffle: Boolean) -> Unit = { _, _ -> },
    /** Tarjeta de una fila: canción o vídeo → reproducir; álbum, playlist o artista → abrir otro detalle. */
    val item: (MusicItem) -> Unit = {},
    val retry: () -> Unit = {},
    val back: () -> Unit = {},
)

const val DETAIL_PLAY_KEY = "detail/play"
const val DETAIL_SHUFFLE_KEY = "detail/shuffle"
private const val DETAIL_RETRY_KEY = "detail/retry"
private const val DETAIL_BACK_KEY = "detail/back"

fun songFocusKey(index: Int) = "song/$index"

/**
 * Detalle de álbum, playlist o artista para el mando: cabecera con la portada grande sobre su versión desenfocada,
 * Reproducir y Aleatorio, la lista de canciones (OK reproduce desde esa) y, en artistas, filas de álbumes, sencillos y
 * vídeos. Al entrar, el foco va al último elemento enfocado o a Reproducir.
 */
@Composable
fun TvDetailContent(state: TvDetailState, actions: TvDetailActions, modifier: Modifier = Modifier) {
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
    val firstShelf = state.shelves.firstOrNull()
    val revealTop = rememberRevealTopOnFocus(list)
    // Fondo teñido por la portada, como Inicio (el nivel visual decide si deriva, queda fijo o es negro).
    val tint = rememberArtworkPalette(state.artworkUrl)?.dominant
    TvBackdrop(tint) {
        ProvideColumnPivot(0.4f) {
            LazyColumn(
                state = list,
                modifier = modifier
                    .fillMaxSize()
                    .focusProperties {
                        onEnter = {
                            memory.restore() || memory.focus(DETAIL_PLAY_KEY) || memory.focus(DETAIL_RETRY_KEY) ||
                                memory.focus(DETAIL_BACK_KEY) || memory.focus(songFocusKey(0)) ||
                                (firstShelf != null && memory.focus(tileFocusKey(firstShelf.key, firstShelf.tiles.first().key)))
                        }
                    }
                    .focusGroup(),
                contentPadding = PaddingValues(bottom = TvSpacing.safeVertical + 40.dp),
            ) {
                item(key = "header", contentType = "header") {
                    Box(revealTop) { DetailHeader(state, actions, memory) }
                }
                when {
                    state.loading -> items(SKELETON_ROWS) { SongSkeleton() }
                    state.error -> item(key = "error") {
                        DetailNotice(
                            "No se pudo cargar",
                            "Revisa la conexión del televisor e inténtalo de nuevo.",
                            "Reintentar",
                            actions.retry,
                            memory,
                            DETAIL_RETRY_KEY,
                        )
                    }
                    state.empty -> item(key = "empty") {
                        DetailNotice(
                            "Aquí no hay canciones",
                            if (state.ref.kind == TvDetailKind.PLAYLIST) "Esta playlist está vacía." else "El catálogo no da canciones para esto.",
                            "Volver",
                            actions.back,
                            memory,
                            DETAIL_BACK_KEY,
                        )
                    }
                    else -> {
                        state.songsTitle?.takeIf { state.songs.isNotEmpty() }?.let { title ->
                            item(key = "songs-title", contentType = "title") { SectionTitle(title) }
                        }
                        itemsIndexed(state.songs, key = { index, song -> "s$index:${song.id}" }, contentType = { _, _ -> "song" }) { index, song ->
                            TvSongRow(
                                song,
                                number = if (state.numbered) index + 1 else null,
                                onClick = { actions.play(index, false) },
                                modifier = Modifier
                                    .padding(start = TvSpacing.contentStart - 16.dp, end = TvSpacing.safeHorizontal)
                                    .rememberFocus(memory, songFocusKey(index)),
                            )
                        }
                        items(state.shelves, key = { "shelf:" + it.key }, contentType = { "shelf" }) { shelf ->
                            TvTileRow(shelf, memory, onClick = { actions.item(it.item) }, Modifier.padding(top = TvSpacing.rowGap))
                        }
                    }
                }
            }
        }
    }
}

private const val SKELETON_ROWS = 6

@Composable
private fun SectionTitle(title: String) {
    Text(
        title,
        style = TvTheme.type.headline,
        color = OndaraTheme.colors.onBackground,
        maxLines = 1,
        modifier = Modifier.padding(start = TvSpacing.contentStart, top = 8.dp, bottom = 8.dp),
    )
}

/**
 * Cabecera: la portada desenfocada a todo el ancho (capa fuera de pantalla que se funde con el negro por abajo, como
 * el cartel de Inicio), portada nítida de 200 dp, tipo, título, datos y los dos botones.
 */
@Composable
private fun DetailHeader(state: TvDetailState, actions: TvDetailActions, memory: TvFocusMemory) {
    val artSize = 200.dp
    val px = with(LocalDensity.current) { artSize.roundToPx() }
    val colors = OndaraTheme.colors
    val round = state.ref.kind == TvDetailKind.ARTIST
    val shape = if (round) CircleShape else OndaraTheme.shapes.large
    Box(Modifier.fillMaxWidth()) {
        DetailBackdrop(state.artworkUrl, Modifier.matchParentSize())
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal, top = TvSpacing.safeVertical + 8.dp, bottom = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(artSize).border(1.dp, Color.White.copy(alpha = 0.14f), shape).clip(shape)) {
                Artwork(state.artworkUrl, Modifier.fillMaxSize(), shape = shape, sizePx = px)
            }
            Spacer(Modifier.width(36.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    state.label,
                    style = TvTheme.type.label.copy(letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.onBackground.copy(alpha = 0.78f),
                    maxLines = 1,
                )
                Spacer(Modifier.height(8.dp))
                Text(state.title, style = TvTheme.type.display, color = colors.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
                state.subtitle?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = TvTheme.type.body, color = colors.onBackground.copy(alpha = 0.72f), maxLines = 1)
                }
                Spacer(Modifier.height(22.dp))
                if (state.canPlay) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TvButton("Reproducir", { actions.play(0, false) }, Modifier.rememberFocus(memory, DETAIL_PLAY_KEY), icon = OndaraIcons.Play)
                        TvButton("Aleatorio", { actions.play(0, true) }, Modifier.rememberFocus(memory, DETAIL_SHUFFLE_KEY), icon = OndaraIcons.Shuffle)
                    }
                } else {
                    // Mismo alto que los botones: la cabecera no salta al terminar de cargar.
                    Spacer(Modifier.height(52.dp))
                }
            }
        }
    }
}

@Composable
private fun DetailBackdrop(url: String?, modifier: Modifier) {
    val background = OndaraTheme.colors.background
    Box(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        SoftBlurArtwork(url, Modifier.fillMaxSize(), colorFilter = DETAIL_DIM, allowMinimal = true)
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val side = Brush.horizontalGradient(0f to background.copy(alpha = 0.55f), 0.5f to Color.Transparent, endX = size.width)
                val mask = Brush.verticalGradient(0.35f to Color.Black, 1f to Color.Transparent, endY = size.height)
                onDrawBehind {
                    drawRect(side)
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            },
        )
    }
}

/** Igual que el cartel de Inicio: portada más saturada al 78 % de brillo, el texto blanco se lee con holgura. */
private val DETAIL_DIM = vividDim(0.78f)

@Composable
private fun DetailNotice(
    title: String,
    body: String,
    action: String,
    onAction: () -> Unit,
    memory: TvFocusMemory,
    focusKey: String,
) {
    Box(Modifier.fillMaxWidth().padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal), contentAlignment = Alignment.Center) {
        TvMessage(OndaraIcons.Info, title, body, action = action, onAction = onAction, actionModifier = Modifier.rememberFocus(memory, focusKey))
    }
}

@Composable
private fun SongSkeleton() {
    Row(
        Modifier.fillMaxWidth().padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Skeleton(Modifier.size(SONG_THUMB), shape = OndaraTheme.shapes.small)
        Spacer(Modifier.width(18.dp))
        Column {
            Skeleton(Modifier.size(width = 280.dp, height = 18.dp))
            Spacer(Modifier.height(8.dp))
            Skeleton(Modifier.size(width = 160.dp, height = 14.dp))
        }
    }
}
