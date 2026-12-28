package app.ondara.feature.lyrics

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import app.ondara.core.designsystem.theme.LyricsEffectsTokens
import kotlinx.coroutines.flow.Flow
import app.ondara.core.designsystem.component.MarqueeText
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.rememberArtworkPalette
import androidx.compose.runtime.CompositionLocalProvider
import app.ondara.core.designsystem.theme.LocalOndaraColors
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.LyricsMotion
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.displayed
import app.ondara.core.domain.displayedPositionFlow
import app.ondara.core.domain.displayedPositionMs
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.LyricLine
import app.ondara.core.model.Lyrics
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.dismissOnPullDown
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

@androidx.compose.runtime.Immutable
data class LyricsUiState(
    val song: Song? = null,
    val loading: Boolean = false,
    val lyrics: Lyrics? = null,
    val favorite: Boolean = false,
    val translate: Boolean = false,
)

sealed interface LyricsEvent {
    data class Seek(val positionMs: Long) : LyricsEvent
    data object Retry : LyricsEvent
    data object ToggleFavorite : LyricsEvent
    data object ToggleTranslation : LyricsEvent
}

@HiltViewModel
class LyricsViewModel @Inject constructor(
    private val repository: LyricsRepository,
    private val player: PlayerController,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
    /** Con un televisor conectado la letra sigue la canción y la posición de la TV (decisión 170). */
    private val remote: RemotePlayback,
) : MviViewModel<LyricsUiState, LyricsEvent, Nothing>(LyricsUiState()) {
    private var loadJob: Job? = null
    private val shown = remote.displayed(player.state)

    init {
        viewModelScope.launch {
            combine(
                shown.map { it.current?.takeIf(Song::canShowLyrics) }.distinctUntilChanged { a, b -> a?.id == b?.id },
                settings.settings.map { it.translateLyrics }.distinctUntilChanged(),
            ) { song, translate -> song to translate }.collect { (song, translate) ->
                val translationChanged = state.value.translate != translate
                setState { copy(translate = translate) }
                reload(song, translationChanged)
            }
        }
        viewModelScope.launch {
            shown.map { it.current?.takeUnless(Song::isLocal)?.id }.distinctUntilChanged().collectLatest { id ->
                setState { copy(favorite = false) }
                if (id != null) library.isFavorite(id).collect { setState { copy(favorite = it) } }
            }
        }
    }

    fun positionMs(): Long = remote.displayedPositionMs(player)
    fun positions(periodMs: Long): Flow<Long> = remote.displayedPositionFlow(player, periodMs)

    override fun onEvent(event: LyricsEvent) {
        when (event) {
            is LyricsEvent.Seek -> player.seekTo(event.positionMs)
            LyricsEvent.Retry -> reload(state.value.song, true)
            LyricsEvent.ToggleFavorite -> state.value.song?.let { song ->
                viewModelScope.launch { library.toggleFavorite(song) }
            }
            LyricsEvent.ToggleTranslation -> viewModelScope.launch {
                settings.update { it.copy(translateLyrics = !it.translateLyrics) }
            }
        }
    }

    private fun reload(song: Song?, force: Boolean) {
        loadJob?.cancel()
        setState { copy(song = song, loading = song != null, lyrics = null) }
        if (song == null) return
        loadJob = viewModelScope.launch {
            val lyrics = try {
                repository.lyrics(song, force)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            setState { copy(loading = false, lyrics = lyrics) }
        }
    }
}

/**
 * La letra sincronizada sigue la voz cerca de la cabecera y barre las palabras con tiempos propios.
 *
 * Rendimiento: el índice activo se busca por búsqueda binaria (O(log n)) una vez por frame y solo
 * recompone cuando cambia de línea; el barrido de la palabra se pinta en la fase de dibujo.
 */
@Composable
fun LyricsView(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
    showHeader: Boolean = true,
    onClose: (() -> Unit)? = null,
    viewModel: LyricsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val period = if (OndaraTheme.tier == PerformanceTier.FULL) 8L else 16L
    val positions = remember(viewModel, period) { viewModel.positions(period) }
    LyricsContent(state, viewModel::onEvent, viewModel::positionMs, modifier, contentPadding, showHeader, onClose, positions)
}

@Composable
internal fun LyricsContent(
    state: LyricsUiState, onEvent: (LyricsEvent) -> Unit, positionMs: () -> Long,
    modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(), showHeader: Boolean = true,
    onClose: (() -> Unit)? = null,
    positions: Flow<Long>? = null,
) {
    val lyrics = state.lyrics
    val padding = PaddingValues(
        start = contentPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
        end = contentPadding.calculateRightPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
        top = contentPadding.calculateTopPadding(),
        bottom = contentPadding.calculateBottomPadding() + if (onClose == null) LocalBottomInset.current else 0.dp,
    )
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val dominant = rememberArtworkPalette(state.song?.thumbnailUrl)?.dominant ?: colors.background
    val veil = Color(ColorMath.darkenedForWhite(dominant.toArgb(), .64f))
    val ink = Color.White
    val muted = LyricsSecondaryInk
    val dismissGesture = Modifier.dismissOnPullDown(onClose)
    Box(modifier.fillMaxSize().clipToBounds().background(Color.Black)) {
        LyricsBackground(state.song?.thumbnailUrl, veil)
        Column(
            Modifier.align(Alignment.TopCenter).widthIn(max = 640.dp).fillMaxSize()
                .statusBarsPadding().navigationBarsPadding(),
        ) {
            if (showHeader) LyricsHeader(state, onClose, onEvent)
            CompositionLocalProvider(
                LocalOndaraColors provides colors.copy(onBackground = ink, onMuted = muted),
                LocalContentColor provides ink,
            ) {
                when {
                    state.loading -> Column(Modifier.fillMaxSize().padding(spacing.xxl), verticalArrangement = Arrangement.Center) {
                        repeat(5) { Skeleton(Modifier.padding(vertical = spacing.md).size((260 - it * 28).dp, 26.dp)) }
                    }
                    lyrics == null || lyrics.lines.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                        EmptyState(OndaraIcons.Lyrics, "Sin letra", message = "Ningún proveedor tiene la letra de esta canción.",
                            action = "Buscar de nuevo", onAction = { onEvent(LyricsEvent.Retry) })
                    }
                    !lyrics.synced -> PlainLyrics(lyrics, dismissGesture, padding)
                    else -> key(state.song?.id, lyrics) {
                        SyncedLyrics(lyrics, positionMs, positions, { onEvent(LyricsEvent.Seek(it)) }, dismissGesture, padding)
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsBackground(url: String?, veil: Color) {
    val showArtwork = url != null && OndaraTheme.tier == PerformanceTier.FULL &&
        !OndaraTheme.blurDisabled && !OndaraTheme.motion.reduced
    if (showArtwork) SoftBlurArtwork(url, Modifier.fillMaxSize().scale(1.25f))
    val center = veil.copy(alpha = if (showArtwork) .62f else 1f)
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
        0f to Color.Black.copy(alpha = .92f),
        .40f to center,
        1f to Color.Black.copy(alpha = .96f),
    )))
}

private val LyricsSecondaryInk = Color(0xffe3dce4)

@Composable
private fun LyricsHeader(state: LyricsUiState, onClose: (() -> Unit)?, onEvent: (LyricsEvent) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    val spacing = OndaraTheme.spacing
    val drag = if (onClose == null) Modifier else Modifier.pointerInput(Unit) {
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = { if (distance > spacing.touch.toPx()) close?.invoke() },
        ) { change, delta ->
            change.consume()
            distance += delta
        }
    }
    Column(Modifier.fillMaxWidth().then(drag)) {
        if (onClose != null) {
            Box(Modifier.align(Alignment.CenterHorizontally).size(72.dp, spacing.touch)
                .pressable(onClickLabel = "Cerrar letra", onClick = onClose)
                .semantics { contentDescription = "Cerrar letra" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).background(Color.White.copy(alpha = .38f), CircleShape))
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 36.dp, end = spacing.lg,
            top = if (onClose == null) spacing.lg else 0.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
            Artwork(state.song?.thumbnailUrl, Modifier.size(60.dp), shape = RoundedCornerShape(10.dp), sizePx = 180)
            Column(Modifier.weight(1f)) {
                MarqueeText(state.song?.title.orEmpty(), OndaraTheme.type.headline.copy(color = Color.White))
                MarqueeText(state.song?.artistLine.orEmpty(), OndaraTheme.type.caption.copy(color = LyricsSecondaryInk))
            }
            OndaraIconButton(OndaraIcons.More, "Opciones de letra", { menu = true }, tint = Color.White)
        }
    }
    if (menu) OndaraSheet({ menu = false }, title = "Letra") {
        if (state.song?.isLocal == false) {
            MenuAction(if (state.favorite) OndaraIcons.StarFilled else OndaraIcons.Star,
                if (state.favorite) "Quitar de favoritas" else "Añadir a favoritas",
                { menu = false; onEvent(LyricsEvent.ToggleFavorite) })
        }
        MenuAction(OndaraIcons.Search, "Buscar letra de nuevo", { menu = false; onEvent(LyricsEvent.Retry) })
        MenuAction(OndaraIcons.Translate, "Traducción: ${if (state.translate) "desactivar" else "activar"}",
            { menu = false; onEvent(LyricsEvent.ToggleTranslation) })
        Text("Proveedor: ${state.lyrics?.provider ?: "Sin letra"}", Modifier.padding(OndaraTheme.spacing.screen), style = OndaraTheme.type.body)
    }
}

/** Comprueba la siguiente entrada y vuelve a consultar periódicamente para detectar saltos de reproducción. */
@Composable
private fun activeLine(lyrics: Lyrics?, viewModel: LyricsViewModel): Int {
    var active by remember(lyrics) { mutableIntStateOf(-1) }
    LaunchedEffect(lyrics, viewModel) {
        if (lyrics?.synced != true) return@LaunchedEffect
        while (true) {
            val position = viewModel.positionMs()
            active = lyrics.activeLineIndex(position)
            val nextStart = lyrics.lines.getOrNull(active + 1)?.startMs
            delay(nextStart?.let { (it - position).coerceIn(16L, 100L) } ?: 100L)
        }
    }
    return active
}

/** Línea sincronizada actual, con fundido y desplazamiento corto al cambiar. */
@Composable
fun CurrentLyricLine(modifier: Modifier = Modifier, color: Color = Color.Unspecified, viewModel: LyricsViewModel = hiltViewModel()) {
    CurrentLyricLineContent(currentSyncedLine(viewModel), modifier, color)
}

@Composable
fun currentSyncedLine(viewModel: LyricsViewModel = hiltViewModel()): String {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val index = activeLine(state.lyrics, viewModel)
    return state.lyrics?.takeIf { it.synced }?.lines?.getOrNull(index)?.text.orEmpty()
}

/** Caja estable de tres líneas y búsqueda acotada del tamaño: O(8·n) para n caracteres. */
@Composable
fun CurrentLyricLineContent(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    val motion = OndaraTheme.motion
    val density = LocalDensity.current
    val style = OndaraTheme.type.lyric.copy(fontWeight = FontWeight.Bold)
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val height = with(density) { style.lineHeight.toDp() * 3 }
    val offset = with(density) { OndaraTheme.spacing.md.roundToPx() }
    val shadowRadius = with(density) { OndaraTheme.spacing.lg.toPx() }
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.height(height).clipToBounds(), contentAlignment = Alignment.BottomStart) {
        val constraints = androidx.compose.ui.unit.Constraints(
            maxWidth = with(density) { maxWidth.roundToPx() }, maxHeight = with(density) { height.roundToPx() },
        )
        AnimatedContent(text, Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomStart, transitionSpec = {
            ((fadeIn(motion.fade(motion.fastMs)) + slideInVertically(motion.fade(motion.fastMs)) { if (motion.reduced) 0 else offset }) togetherWith
                (fadeOut(motion.fade(motion.fastMs)) + slideOutVertically(motion.fade(motion.fastMs)) { if (motion.reduced) 0 else -offset }))
                .using(androidx.compose.animation.SizeTransform(clip = true) { _, _ -> androidx.compose.animation.core.snap() })
        }, label = "línea actual") { current ->
            val fitted = remember(current, style, constraints, density.density, density.fontScale) {
                if (!measurer.measure(current, style, maxLines = 3, constraints = constraints).hasVisualOverflow) return@remember style
                var low = .65f
                var high = 1f
                repeat(8) {
                    val scale = (low + high) / 2
                    val measured = measurer.measure(current, style.copy(fontSize = style.fontSize * scale,
                        lineHeight = style.lineHeight * scale), maxLines = 3, constraints = constraints)
                    if (measured.hasVisualOverflow) high = scale else low = scale
                }
                style.copy(fontSize = style.fontSize * low, lineHeight = style.lineHeight * low)
            }
            if (current.isNotEmpty()) BasicText(current, style = fitted.copy(
                color = if (color == Color.Unspecified) LocalContentColor.current else color,
                shadow = androidx.compose.ui.graphics.Shadow(Color.Black.copy(alpha = .45f), blurRadius = shadowRadius),
            ), maxLines = 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Ventana de O(maxLines) líneas alrededor de la activa, con estado vacío compacto. */
@Composable
fun LyricsPreview(modifier: Modifier = Modifier, maxLines: Int = 5, viewModel: LyricsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val lyrics = state.lyrics
    val positions = remember(viewModel) { viewModel.positions(16) }
    val position by rememberLyricPosition(lyrics, viewModel::positionMs, positions)
    val index by remember(lyrics) { derivedStateOf { lyrics?.activeLineIndex(position) ?: -1 } }
    val effects = lyricEffects()
    val lines = state.lyrics?.takeIf { it.synced }?.lines.orEmpty()
    val count = maxLines.coerceAtLeast(1)
    val start = (index - count / 2).coerceAtLeast(0).coerceAtMost((lines.size - count).coerceAtLeast(0))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
        when {
            state.loading -> Skeleton(Modifier.fillMaxWidth().size(OndaraTheme.spacing.touch))
            lines.isEmpty() -> Text("Sin letra sincronizada", style = OndaraTheme.type.body, color = Color.White.copy(alpha = .55f))
            else -> lines.subList(start, (start + count).coerceAtMost(lines.size)).forEachIndexed { i, line ->
                if (start + i == index) {
                    SweptLyricText(line, { position }, OndaraTheme.type.headline, Color.White, effects)
                } else {
                    Text(line.text, style = OndaraTheme.type.headline, color = Color.White.copy(alpha = .55f))
                }
            }
        }
    }
}

@Composable
private fun PlainLyrics(lyrics: Lyrics, modifier: Modifier, contentPadding: PaddingValues) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = contentPadding) {
        itemsIndexed(lyrics.lines, key = { i, _ -> i }, contentType = { _, _ -> "line" }) { _, line ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 44.dp, vertical = 16.dp)) {
                Text(line.text, style = lyricTextStyle(true), textAlign = TextAlign.Start)
                line.translation?.let {
                    Text(it, Modifier.padding(top = OndaraTheme.spacing.sm), style = OndaraTheme.type.headline,
                        color = OndaraTheme.colors.onBackground.copy(alpha = 0.75f), textAlign = TextAlign.Start)
                }
            }
        }
        item(key = "provider", contentType = "provider") { Label("Letra sin sincronizar · ${lyrics.provider}", Modifier.padding(OndaraTheme.spacing.xxl)) }
    }
}

@Composable
private fun rememberLyricPosition(lyrics: Lyrics?, read: () -> Long, positions: Flow<Long>?): State<Long> {
    val positionProvider by rememberUpdatedState(read)
    val position = remember(lyrics) { mutableLongStateOf(read()) }
    LaunchedEffect(lyrics, positions) {
        if (lyrics?.synced != true) return@LaunchedEffect
        if (positions != null) positions.collect { position.longValue = it }
        else while (true) withFrameNanos { position.longValue = positionProvider() }
    }
    return position
}

@Composable
private fun lyricEffects(): LyricsEffectsTokens? =
    OndaraTheme.spec.lyricsEffects.takeIf { !OndaraTheme.motion.reduced && (it.edge > 0f || it.flash > 0f || it.wave > 0f) }

@Composable
private fun SyncedLyrics(
    lyrics: Lyrics, positionMs: () -> Long, positions: Flow<Long>?, onSeek: (Long) -> Unit,
    modifier: Modifier, contentPadding: PaddingValues,
) {
    val motion = OndaraTheme.motion
    val effects = lyricEffects()
    val position by rememberLyricPosition(lyrics, positionMs, positions)
    val active by remember(lyrics) { derivedStateOf { lyrics.activeLineIndex(position) } }
    val listState = rememberLazyListState(lyricScrollTarget(active, lyrics.lines.size))
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var userScrolling by remember(lyrics) { mutableStateOf(false) }
    val frameRate = if (OndaraTheme.tier.isLite) 60 else 120
    if (!motion.reduced) LyricsRefreshRate(frameRate)
    LaunchedEffect(listState, dragged) {
        if (dragged) {
            userScrolling = true
        } else if (userScrolling) {
            snapshotFlow { listState.isScrollInProgress }.first { !it }
            delay(LyricsMotion.resumeDelayMs)
            userScrolling = false
        }
    }
    // O(v) sobre los renglones visibles. Los saltos largos se acercan antes de animar.
    LaunchedEffect(lyrics, active, userScrolling, motion.reduced) {
        if (userScrolling) return@LaunchedEffect
        val target = lyricScrollTarget(active, lyrics.lines.size)
        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        when {
            motion.reduced -> listState.scrollToItem(target)
            item != null -> {
                if (item.offset != 0) listState.animateScrollBy(item.offset.toFloat(), motion.lyricRecenter())
            }
            else -> {
                val staging = lyricStagingRow(listState.firstVisibleItemIndex, target, lyrics.lines.size)
                if (staging != null) listState.scrollToItem(staging)
                listState.animateScrollToItem(target)
            }
        }
    }

    val blurEnabled = !motion.reduced && !OndaraTheme.blurDisabled &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
    val refreshModifier = if (!motion.reduced) Modifier.preferredFrameRate(frameRate.toFloat()) else Modifier
    BoxWithConstraints(modifier.fillMaxSize().then(refreshModifier)) {
        val padding = PaddingValues(
            top = maxOf(contentPadding.calculateTopPadding(), maxHeight * .055f, (maxHeight * .30f).coerceAtMost(72.dp)),
            bottom = maxOf(contentPadding.calculateBottomPadding(), maxHeight * .55f),
        )
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
            itemsIndexed(lyrics.lines, key = { i, _ -> i }, contentType = { _, _ -> "line" }) { index, line ->
                LyricLineRow(
                    line, lyricFocus(index, active), { position }, effects, userScrolling,
                    blurEnabled = blurEnabled,
                ) {
                    userScrolling = false
                    onSeek(line.startMs)
                }
            }
            item(key = "provider", contentType = "provider") { Label("Letra: ${lyrics.provider}", Modifier.padding(OndaraTheme.spacing.xxl)) }
        }
    }
}

// Efectos compartidos a pasos de medio píxel para evitar asignaciones durante el dibujo.
private val LyricsBlurEffects by lazy {
    List((LyricsMotion.farBlurPx / LyricsMotion.blurStepPx).roundToInt() + 1) { step ->
        val radius = step * LyricsMotion.blurStepPx
        if (step == 0) null else BlurEffect(radius, radius, TileMode.Decal)
    }
}

@Composable
private fun lyricTextStyle(active: Boolean) = OndaraTheme.type.lyric.copy(
    fontSize = 32.sp, lineHeight = 40.sp, letterSpacing = (-.05).em, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Bold,
)

@Composable
private fun LyricLineRow(
    line: LyricLine, focus: LyricFocus, position: () -> Long,
    effects: LyricsEffectsTokens?, reading: Boolean, blurEnabled: Boolean, onClick: () -> Unit,
) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val title = lyricTextStyle(focus.active)
    val focusAnimation = motion.lyricFocus<Float>()
    val lineAlpha by animateFloatAsState(if (reading) 1f else focus.alpha, focusAnimation, label = "Opacidad del verso")
    val scale by animateFloatAsState(if (reading) 1f else focus.scale, focusAnimation, label = "Escala del verso")
    val riseEnabled = !motion.reduced && !OndaraTheme.lite && line.words.isEmpty()
    val drop by animateFloatAsState(
        if (riseEnabled && !reading && !focus.active) 1f else 0f,
        motion.lyricRise(), label = "Altura del verso",
    )
    val blurAllowed = !reading && blurEnabled
    val light = OndaraTheme.lite
    val blurRadius by animateFloatAsState(if (blurAllowed) focus.blur * (if (light) .25f else 1f) else 0f,
        if (!blurAllowed || light) snap() else motion.lyricBlur(), label = "Desenfoque del verso")
    val text = line.text.ifEmpty { "♪" }
    Column(
        Modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Saltar a esta línea", onClick = onClick)
            .heightIn(min = OndaraTheme.spacing.touch)
            .padding(start = 36.dp, end = 44.dp, top = 16.dp, bottom = 16.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
                alpha = lineAlpha
                translationY = LyricsMotion.waitingDrop.toPx() * drop
                renderEffect = if (blurAllowed) {
                    LyricsBlurEffects[(blurRadius / LyricsMotion.blurStepPx).roundToInt().coerceIn(LyricsBlurEffects.indices)]
                } else null
            }
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(text, line.translation).joinToString(". ") },
    ) {
        val style = title.copy(textAlign = TextAlign.Start)
        if (focus.active && line.text.isNotBlank()) {
            SweptLyricText(line, position, style, colors.onBackground, effects, Modifier.clearAndSetSemantics { })
        } else {
            BasicText(text, Modifier.clearAndSetSemantics { }, style.copy(color = colors.onBackground))
        }
        line.translation?.let {
            Text(it, Modifier.padding(top = OndaraTheme.spacing.sm).clearAndSetSemantics { },
                style = OndaraTheme.type.headline, color = colors.onBackground.copy(alpha = 0.75f), textAlign = TextAlign.Start)
        }
    }
}

@Composable
private fun SweptLyricText(
    line: LyricLine, position: () -> Long, style: androidx.compose.ui.text.TextStyle,
    ink: Color, effects: LyricsEffectsTokens?, modifier: Modifier = Modifier,
) {
    val timeline = remember(line) { KaraokeTimeline(line) }
    var layout by remember(line.text) { mutableStateOf<TextLayoutResult?>(null) }
    BasicText(
        line.text,
        modifier.karaokeSweep(timeline, { layout }, position, ink, effects, OndaraTheme.lite,
            mutedLayer = rememberGraphicsLayer(), brightLayer = rememberGraphicsLayer()),
        style = style.copy(color = ink.copy(alpha = .58f)),
        onTextLayout = { layout = it },
    )
}
