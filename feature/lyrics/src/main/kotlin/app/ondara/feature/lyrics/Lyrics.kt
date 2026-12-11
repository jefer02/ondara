package app.ondara.feature.lyrics

import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import app.ondara.core.designsystem.component.MarqueeText
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.rememberArtworkPalette
import androidx.compose.runtime.CompositionLocalProvider
import app.ondara.core.designsystem.theme.LocalOndaraColors
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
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
import app.ondara.core.designsystem.theme.rememberReduceMotion
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.LyricLine
import app.ondara.core.model.Lyrics
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.dismissOnPullDown
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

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
) : MviViewModel<LyricsUiState, LyricsEvent, Nothing>(LyricsUiState()) {
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            combine(
                player.state.map { it.current?.takeIf(Song::canShowLyrics) }.distinctUntilChanged { a, b -> a?.id == b?.id },
                settings.settings.map { it.translateLyrics }.distinctUntilChanged(),
            ) { song, translate -> song to translate }.collect { (song, translate) ->
                val translationChanged = state.value.translate != translate
                setState { copy(translate = translate) }
                reload(song, translationChanged)
            }
        }
        viewModelScope.launch {
            player.state.map { it.current?.takeUnless(Song::isLocal)?.id }.distinctUntilChanged().collectLatest { id ->
                setState { copy(favorite = false) }
                if (id != null) library.isFavorite(id).collect { setState { copy(favorite = it) } }
            }
        }
    }

    fun positionMs(): Long = player.positionMs()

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
 * Letra sincronizada: la línea activa viaja al centro con un spring y se ilumina palabra por palabra
 * con un barrido que avanza con el tiempo. El resto queda atenuado.
 *
 * Rendimiento: el índice activo se busca por búsqueda binaria (O(log n)) una vez por frame y solo
 * recompone cuando cambia de línea; el barrido de la palabra se pinta en la fase de dibujo.
 */
@Composable
fun LyricsView(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(vertical = 120.dp),
    showHeader: Boolean = true,
    onClose: (() -> Unit)? = null,
    viewModel: LyricsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LyricsContent(state, viewModel::onEvent, viewModel::positionMs, modifier, contentPadding, showHeader, onClose)
}

@Composable
internal fun LyricsContent(
    state: LyricsUiState, onEvent: (LyricsEvent) -> Unit, positionMs: () -> Long,
    modifier: Modifier = Modifier, contentPadding: PaddingValues = PaddingValues(vertical = 120.dp), showHeader: Boolean = true,
    onClose: (() -> Unit)? = null,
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
    val veil = Color(if (colors.isDark) ColorMath.darkenedForWhite(dominant.toArgb(), .55f) else {
        ColorMath.ensureContrast(dominant.toArgb(), colors.onBackground.toArgb(), 6.0)
    })
    val ink = Color(ColorMath.ensureContrast(colors.onBackground.toArgb(), veil.toArgb(), 6.0))
    val muted = Color(ColorMath.ensureContrast(colors.onMuted.toArgb(), veil.toArgb(), 6.0))
    val dismissGesture = Modifier.dismissOnPullDown(onClose)
    CompositionLocalProvider(LocalOndaraColors provides colors.copy(onBackground = ink, onMuted = muted), LocalContentColor provides ink) {
        Box(modifier.fillMaxSize().clipToBounds().background(colors.background)) {
            LyricsBackground(state.song?.thumbnailUrl, veil)
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                if (showHeader) LyricsHeader(state, onClose, onEvent)
                when {
                    state.loading -> Column(Modifier.fillMaxSize().padding(spacing.xxl), verticalArrangement = Arrangement.Center) {
                        repeat(5) { Skeleton(Modifier.padding(vertical = spacing.md).size((260 - it * 28).dp, 26.dp)) }
                    }
                    lyrics == null || lyrics.lines.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                        EmptyState(OndaraIcons.Lyrics, "Sin letra", message = "Ningún proveedor tiene la letra de esta canción.",
                            action = "Buscar de nuevo", onAction = { onEvent(LyricsEvent.Retry) })
                    }
                    !lyrics.synced -> PlainLyrics(lyrics, dismissGesture, padding)
                    else -> SyncedLyrics(lyrics, positionMs, { onEvent(LyricsEvent.Seek(it)) }, dismissGesture, padding)
                }
            }
        }
    }
}

@Composable
private fun LyricsBackground(url: String?, veil: Color) {
    if (url != null) {
        SoftBlurArtwork(url, Modifier.fillMaxSize().scale(1.25f))
    }
    Box(Modifier.fillMaxSize().background(veil.copy(alpha = .94f)))
}

@Composable
private fun LyricsHeader(state: LyricsUiState, onClose: (() -> Unit)?, onEvent: (LyricsEvent) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val close by rememberUpdatedState(onClose)
    val spacing = OndaraTheme.spacing
    val ondara = OndaraTheme.mochyChrome
    val drag = if (onClose == null) Modifier else Modifier.pointerInput(Unit) {
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = { if (distance > spacing.touch.toPx()) close?.invoke() },
        ) { change, delta -> change.consume(); distance += delta }
    }
    Row(Modifier.fillMaxWidth().then(drag).padding(horizontal = if (ondara) spacing.lg else spacing.sm, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
        if (onClose != null) OndaraIconButton(OndaraIcons.ChevronDown, "Cerrar letra", onClose)
        Artwork(state.song?.thumbnailUrl, Modifier.size(if (ondara) 60.dp else spacing.touch), shape = OndaraTheme.shapes.artwork)
        Column(Modifier.weight(1f).padding(start = spacing.sm)) {
            MarqueeText(state.song?.title.orEmpty(), OndaraTheme.type.headline.copy(color = OndaraTheme.colors.onBackground))
            MarqueeText(state.song?.artistLine.orEmpty(), OndaraTheme.type.caption.copy(color = OndaraTheme.colors.onMuted))
        }
        OndaraIconButton(if (state.favorite) OndaraIcons.StarFilled else OndaraIcons.Star,
            if (state.favorite) "Quitar de favoritas" else "Añadir a favoritas", { onEvent(LyricsEvent.ToggleFavorite) })
        OndaraIconButton(OndaraIcons.More, "Opciones de letra", { menu = true })
    }
    if (menu) OndaraSheet({ menu = false }, title = "Letra") {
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
    val index = activeLine(state.lyrics, viewModel)
    val lines = state.lyrics?.takeIf { it.synced }?.lines.orEmpty()
    val count = maxLines.coerceAtLeast(1)
    val start = (index - count / 2).coerceAtLeast(0).coerceAtMost((lines.size - count).coerceAtLeast(0))
    Column(modifier, verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
        when {
            state.loading -> Skeleton(Modifier.fillMaxWidth().size(OndaraTheme.spacing.touch))
            lines.isEmpty() -> Text("Sin letra sincronizada", style = OndaraTheme.type.body, color = Color.White.copy(alpha = .55f))
            else -> lines.subList(start, (start + count).coerceAtMost(lines.size)).forEachIndexed { i, line ->
                Text(line.text, style = OndaraTheme.type.headline, color = if (start + i == index) {
                    Color.White
                } else { Color.White.copy(alpha = .55f) })
            }
        }
    }
}

@Composable
private fun PlainLyrics(lyrics: Lyrics, modifier: Modifier, contentPadding: PaddingValues) {
    LazyColumn(modifier.fillMaxSize(), contentPadding = contentPadding) {
        itemsIndexed(lyrics.lines, key = { i, _ -> i }, contentType = { _, _ -> "line" }) { _, line ->
            Column(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.xxl, vertical = OndaraTheme.spacing.sm)) {
                Text(line.text, style = OndaraTheme.type.lyric.copy(fontWeight = FontWeight.Bold), textAlign = TextAlign.Start)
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
private fun SyncedLyrics(lyrics: Lyrics, positionMs: () -> Long, onSeek: (Long) -> Unit, modifier: Modifier, contentPadding: PaddingValues) {
    val listState = rememberLazyListState()
    val motion = OndaraTheme.motion
    val showGlow = !rememberReduceMotion()
    var active by remember(lyrics) { mutableIntStateOf(-1) }
    var position by remember { mutableLongStateOf(0L) }
    var userScrolling by remember { mutableStateOf(false) }

    val frameRate = if (OndaraTheme.tier.isLite) 60 else 120
    LyricsRefreshRate(frameRate)
    LaunchedEffect(lyrics, frameRate) {
        val interval = 1_000_000_000L / frameRate
        var nextFrame = 0L
        while (true) {
            withFrameNanos { frame ->
                // Sigue el vsync incluso si el sistema conserva una frecuencia superior a la pedida.
                if (frame + 500_000L < nextFrame) return@withFrameNanos
                nextFrame = if (frame - nextFrame >= interval) frame + interval else nextFrame + interval
                val now = positionMs()
                position = now // solo se lee en la fase de dibujo
                val index = lyrics.activeLineIndex(now)
                if (index != active) active = index
            }
        }
    }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collectLatest { interaction ->
            when (interaction) {
                is DragInteraction.Start -> userScrolling = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    delay(3_000)
                    userScrolling = false
                }
            }
        }
    }
    // La línea activa viaja al tercio superior con el spring del tema (salvo que el usuario esté explorando).
    LaunchedEffect(active, userScrolling) {
        if (active < 0 || userScrolling) return@LaunchedEffect
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == active }
        val target = info.viewportStartOffset + (info.viewportEndOffset - info.viewportStartOffset) * 0.32f
        if (item == null) {
            listState.scrollToItem(active, -(target - info.viewportStartOffset).toInt() + info.beforeContentPadding)
        } else {
            val delta = item.offset + item.size / 2f - target
            if (motion.reduced) listState.scrollBy(delta)
            else listState.animateScrollBy(delta, motion.fade(motion.fastMs))
        }
    }

    BoxWithConstraints(modifier.fillMaxSize().preferredFrameRate(frameRate.toFloat())) {
        val padding = if (OndaraTheme.mochyChrome) {
            PaddingValues(
                top = maxOf(contentPadding.calculateTopPadding(), maxHeight * .21f),
                bottom = maxOf(contentPadding.calculateBottomPadding(), maxHeight * .56f),
            )
        } else contentPadding
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
            itemsIndexed(lyrics.lines, key = { i, _ -> i }, contentType = { _, _ -> "line" }) { index, line ->
                LyricLineRow(line, distance = if (active < 0) 2 else abs(index - active), isActive = index == active,
                    position = { position }, showGlow = showGlow) {
                    onSeek(line.startMs)
                }
            }
            item(key = "provider", contentType = "provider") { Label("Letra: ${lyrics.provider}", Modifier.padding(OndaraTheme.spacing.xxl)) }
        }
    }
}

@Composable
private fun LyricLineRow(
    line: LyricLine, distance: Int, isActive: Boolean, position: () -> Long, showGlow: Boolean, onClick: () -> Unit,
) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val ondara = OndaraTheme.mochyChrome
    val style = OndaraTheme.type.lyric.copy(fontWeight = FontWeight.Bold).let {
        if (ondara) it.copy(fontSize = it.fontSize * 1.16f, lineHeight = it.lineHeight * 1.12f) else it
    }
    val emphasis by animateFloatAsState(if (isActive) 1f else 0f, motion.fade(motion.fastMs), label = "lyricEmphasis")
    val focusBlur = if (!isActive && OndaraTheme.blurEffects) (1.5f + distance.coerceIn(1, 4) * .75f).dp else 0.dp
    val inactiveAlpha = if (ondara) (0.48f - distance * 0.08f).coerceAtLeast(0.22f)
        else (0.62f - distance * 0.06f).coerceAtLeast(0.34f)
    val text = line.text.ifEmpty { "♪" }
    val timeline = remember(line) { if (line.text.isNotBlank()) KaraokeTimeline(line) else null }
    val sweep = isActive && timeline != null
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    Column(
        Modifier
            .fillMaxWidth()
            .pressable(onClickLabel = "Saltar a esta línea", onClick = onClick)
            .heightIn(min = OndaraTheme.spacing.touch)
            .padding(horizontal = if (ondara) 36.dp else OndaraTheme.spacing.xxl, vertical = OndaraTheme.spacing.md)
            .graphicsLayer {
                val s = 0.94f + 0.06f * emphasis
                scaleX = s
                scaleY = s
                transformOrigin = TransformOrigin(0f, 0.5f)
                alpha = inactiveAlpha + (1f - inactiveAlpha) * emphasis
            }
            .then(if (focusBlur > 0.dp) Modifier.blur(focusBlur) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(text, line.translation).joinToString(". ") },
    ) {
        BasicText(
            text,
            Modifier.clearAndSetSemantics { }.then(
                if (sweep) {
                    Modifier.karaokeSweep(
                        timeline, { layout }, position, colors.onBackground, showGlow,
                        mutedLayer = rememberGraphicsLayer(), brightLayer = rememberGraphicsLayer(),
                    )
                } else Modifier,
            ),
            style = style.copy(
                color = if (sweep) colors.onBackground.copy(alpha = .4f) else colors.onBackground,
                textAlign = TextAlign.Start,
            ),
            onTextLayout = { layout = it },
        )
        line.translation?.let {
            Text(it, Modifier.padding(top = OndaraTheme.spacing.sm).clearAndSetSemantics { },
                style = OndaraTheme.type.headline, color = colors.onBackground.copy(alpha = 0.75f), textAlign = TextAlign.Start)
        }
    }
}
