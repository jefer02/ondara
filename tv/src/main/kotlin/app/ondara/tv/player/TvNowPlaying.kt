package app.ondara.tv.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import android.os.SystemClock
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.VideoModeState
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvCard
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvMessage
import app.ondara.core.tvui.TvRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.formatDuration
import app.ondara.core.ui.formatPosition
import app.ondara.tv.LocalTvImmersive
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

@HiltViewModel
class TvNowPlayingViewModel @Inject constructor(
    private val player: PlayerController,
    private val lyricsRepository: LyricsRepository,
    val background: TvVideoBackground,
) : ViewModel() {
    val state = player.state
    val position = player.positionFlow(POSITION_TICK_MS)

    /** Letra de la canción actual; solo se busca con el panel encendido. Cambiar de canción cancela la búsqueda. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val lyrics: StateFlow<TvLyricsState> = combine(
        player.state.map { it.current }.distinctUntilChanged { a, b -> a?.id == b?.id },
        background.lyricsEnabled,
    ) { song, enabled -> song.takeIf { enabled } }
        .transformLatest { song ->
            if (song == null || !song.canShowLyrics) {
                emit(TvLyricsState.None)
                return@transformLatest
            }
            emit(TvLyricsState.Loading)
            val found = try {
                lyricsRepository.lyrics(song)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            emit(if (found == null || found.lines.isEmpty()) TvLyricsState.None else TvLyricsState.Ready(found))
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), TvLyricsState.Loading)

    fun toggle() = player.togglePlayPause()
    fun next() = player.next()
    fun previous() = player.previous()
    fun skipTo(index: Int) = player.skipToIndex(index)

    private companion object {
        const val POSITION_TICK_MS = 500L
        const val STOP_MS = 5_000L
    }
}

/** Acciones del reproductor de TV (las pruebas y capturas las sustituyen). */
class TvPlayerActions(
    val toggle: () -> Unit = {},
    val next: () -> Unit = {},
    val previous: () -> Unit = {},
    val skipTo: (Int) -> Unit = {},
    val toggleVideo: () -> Unit = {},
    val toggleLyrics: () -> Unit = {},
    val setSurface: (Any?) -> Unit = {},
    val clearSurface: (Any) -> Unit = {},
)

/** Lo que se ve detrás y al lado de la canción: vídeo, su tamaño, letra y los dos interruptores. */
@Immutable
data class TvStage(
    val video: VideoModeState = VideoModeState.Off,
    val videoSize: Pair<Int, Int> = 0 to 0,
    val videoEnabled: Boolean = true,
    val lyricsEnabled: Boolean = true,
    val lyrics: TvLyricsState = TvLyricsState.None,
)

@Composable
fun TvNowPlayingScreen(onContentReady: () -> Unit, viewModel: TvNowPlayingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val position = viewModel.position.collectAsStateWithLifecycle(0L)
    val bg = viewModel.background
    val video by bg.state.collectAsStateWithLifecycle()
    val videoSize by bg.videoSize.collectAsStateWithLifecycle()
    val videoEnabled by bg.videoEnabled.collectAsStateWithLifecycle()
    val lyricsEnabled by bg.lyricsEnabled.collectAsStateWithLifecycle()
    val lyrics by viewModel.lyrics.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { onContentReady() }
    // Visible = en pantalla y con la app delante: al salir o pasar a segundo plano el vídeo se suelta.
    LifecycleStartEffect(bg) {
        bg.setScreenVisible(true)
        onStopOrDispose { bg.setScreenVisible(false) }
    }
    val actions = remember(viewModel) {
        TvPlayerActions(
            viewModel::toggle, viewModel::next, viewModel::previous, viewModel::skipTo,
            bg::toggleVideo, bg::toggleLyrics, bg::setSurface, bg::clearSurface,
        )
    }
    TvNowPlayingContent(state, position, actions, TvStage(video, videoSize, videoEnabled, lyricsEnabled, lyrics))
}

/**
 * «Reproduciendo» como escenario de cine. Detrás, el vídeo oficial de la canción (si existe) o la portada desenfocada,
 * con un fundido entre ambos. A la izquierda, abajo, la canción en grande con su progreso y los controles; a la derecha
 * la letra sincronizada. Debajo asoma «A continuación» (la cola).
 *
 * Modo ambiente: con el vídeo sonando y sin tocar el control unos segundos, los controles se apagan y queda el vídeo
 * con el título y la letra. La primera tecla solo los devuelve (no actúa), así nadie pausa sin querer a oscuras.
 *
 * La posición se lee solo en la barra de progreso y en la letra (con `derivedStateOf`), así que cada tic no recompone la
 * pantalla.
 */
@Composable
fun TvNowPlayingContent(state: PlayerState, position: State<Long>, actions: TvPlayerActions, stage: TvStage = TvStage()) {
    val song = state.current
    if (song == null) {
        Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background).padding(start = TvSpacing.contentStart), contentAlignment = Alignment.Center) {
            TvMessage(OndaraIcons.Note, "No suena nada", "Elige una canción en Inicio y aparecerá aquí.")
        }
        return
    }
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
    val videoOn = stage.videoEnabled && stage.video.requested
    val videoVisible = videoOn && stage.video is VideoModeState.Playing
    val lyricsShown = stage.lyricsEnabled && song.canShowLyrics
    // Modo vídeo (puesto desde Videos): el ambiente llega antes y, sin letra, deja el vídeo limpio, sin velos ni título.
    val watching = state.watching
    val clean = watching && !lyricsShown
    val ambient = rememberAmbient(enabled = videoVisible, list = list, delayMs = if (watching) WATCH_AMBIENT_DELAY_MS else AMBIENT_DELAY_MS)
    val chrome = animateFloatAsState(if (ambient.hidden) 0f else 1f, tween(if (TvTheme.effects.screenMs == 0) 0 else CHROME_FADE_MS), label = "controles")
    val floor = if (clean) 0f else AMBIENT_SCRIM
    val scrim = remember(floor) { derivedStateOf { floor + (1f - floor) * chrome.value } }

    Box(Modifier.fillMaxSize().then(ambient.modifier)) {
        if (videoOn) TvVideoSurface(stage.videoSize, actions.setSurface, actions.clearSurface)
        StageBackdrop(song.thumbnailUrl, ambientVisible = !videoVisible, lyrics = lyricsShown, scrim = scrim)
        StageList(song, state, position, actions, stage, memory, list, lyricsShown, videoVisible, chrome, clean)
    }
}

@Composable
@Suppress("LongParameterList")
private fun StageList(
    song: Song,
    state: PlayerState,
    position: State<Long>,
    actions: TvPlayerActions,
    stage: TvStage,
    memory: TvFocusMemory,
    list: LazyListState,
    lyricsShown: Boolean,
    videoVisible: Boolean,
    chrome: State<Float>,
    clean: Boolean,
) {
    val scope = rememberCoroutineScope()

    // La tarjeta elegida en «A continuación» desaparece de la fila (pasa a sonar): el foco vuelve a Pausar arriba,
    // donde ya se ve la canción nueva, en vez de perderse.
    fun skipTo(index: Int) {
        actions.skipTo(index)
        scope.launch {
            list.scrollToItem(0)
            repeat(FOCUS_RETRY_FRAMES) {
                withFrameNanos { }
                if (memory.focus(PLAY_KEY)) return@launch
            }
        }
    }

    val animate = TvTheme.effects.screenMs != 0
    val upcoming = state.queue.withIndex().drop(state.currentIndex + 1).take(UPCOMING_MAX)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val stageHeight = maxHeight - if (upcoming.isEmpty()) 0.dp else QUEUE_PEEK
        ProvideColumnPivot(0.3f) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties { onEnter = { if (!memory.restore()) memory.focus(PLAY_KEY) } }
                    .focusGroup(),
                contentPadding = PaddingValues(bottom = TvSpacing.safeVertical + 24.dp),
            ) {
                item(key = "stage") {
                    Stage(
                        song, state, position, actions, stage, memory, lyricsShown, videoVisible, chrome, clean,
                        Modifier.height(stageHeight).onFocusChanged { if (it.hasFocus) scope.launch { showWholeStage(list, animate) } },
                    )
                }
                if (upcoming.isNotEmpty()) {
                    item(key = "next") {
                        Box(Modifier.graphicsLayer { alpha = chrome.value }) {
                            TvRow("A continuación", upcoming, key = { "${it.index}/${it.value.id}" }) { entry, focusModifier ->
                                TvCard(
                                    title = entry.value.title,
                                    subtitle = entry.value.artistLine.ifBlank { null },
                                    artworkUrl = entry.value.thumbnailUrl,
                                    onClick = { skipTo(entry.index) },
                                    modifier = focusModifier.rememberFocus(memory, "next/${entry.value.id}"),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Al volver de «A continuación» a los controles, el pivote del foco solo desplaza lo justo para verlos y el escenario
 * quedaba cortado por arriba (sin portada). Aquí se lleva siempre al principio. Se espera un fotograma para que este
 * desplazamiento llegue después del del foco y lo sustituya, en vez de pelear con él.
 */
private suspend fun showWholeStage(list: LazyListState, animate: Boolean) {
    withFrameNanos { }
    if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) return
    if (animate) list.animateScrollToItem(0) else list.scrollToItem(0)
}

@Composable
@Suppress("LongParameterList")
private fun Stage(
    song: Song,
    state: PlayerState,
    position: State<Long>,
    actions: TvPlayerActions,
    stage: TvStage,
    memory: TvFocusMemory,
    lyricsShown: Boolean,
    videoVisible: Boolean,
    chrome: State<Float>,
    clean: Boolean,
    modifier: Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal, top = TvSpacing.safeVertical + 8.dp, bottom = 20.dp),
    ) {
        Column(
            Modifier.width(if (lyricsShown) INFO_WIDTH_LYRICS else INFO_WIDTH).fillMaxHeight(),
            verticalArrangement = Arrangement.Bottom,
        ) {
            StageArtwork(song, hidden = videoVisible)
            StageGap(22.dp)
            Box(Modifier.graphicsLayer { alpha = chrome.value }) { StatusLine(state, stage, song) }
            StageGap(10.dp)
            // Modo ambiente: el título se encoge y baja a la esquina, al sitio de los controles, para dejar ver el vídeo.
            // Solo escala y traslación de capa: no se vuelve a medir nada.
            var controlsHeight by remember { mutableIntStateOf(0) }
            val gapPx = with(LocalDensity.current) { 18.dp.toPx() }
            Column(
                Modifier.graphicsLayer {
                    val hidden = 1f - chrome.value
                    val scale = 1f - (1f - AMBIENT_TITLE_SCALE) * hidden
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 1f)
                    translationY = (controlsHeight + gapPx) * hidden
                    // Modo vídeo sin letra: el título también se va y queda solo el vídeo.
                    if (clean) alpha = chrome.value
                },
            ) { SongTitle(song) }
            StageGap(18.dp)
            Column(Modifier.onSizeChanged { controlsHeight = it.height }.graphicsLayer { alpha = chrome.value }) {
                Progress(position, durationMs = state.durationMs.takeIf { it > 0 } ?: song.durationSec * 1000L)
                StageGap(18.dp)
                Controls(state, stage, actions, memory, song.canShowLyrics)
            }
        }
        if (lyricsShown) {
            Spacer(Modifier.width(48.dp))
            // «Sin letra» no aporta nada en el modo ambiente: se apaga con los controles. La letra, en cambio, se queda.
            val quiet = stage.lyrics !is TvLyricsState.Ready
            TvLyricsPanel(
                stage.lyrics,
                position,
                durationMs = state.durationMs.takeIf { it > 0 } ?: song.durationSec * 1000L,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(bottom = 12.dp)
                    .graphicsLayer { if (quiet) alpha = chrome.value },
            )
        }
    }
}

/** Portada nítida sobre el fondo desenfocado; con el vídeo en pantalla se desvanece (el vídeo ya es la imagen). */
@Composable
private fun StageArtwork(song: Song, hidden: Boolean) {
    val ms = if (TvTheme.effects.screenMs == 0) 0 else CHROME_FADE_MS
    val alpha = animateFloatAsState(if (hidden) 0f else 1f, tween(ms), label = "portada")
    val px = with(LocalDensity.current) { ART_SIZE.roundToPx() }
    val shape = OndaraTheme.shapes.large
    Box(
        Modifier
            .size(ART_SIZE)
            .graphicsLayer { this.alpha = alpha.value }
            .border(1.dp, Color.White.copy(alpha = 0.14f), shape)
            .clip(shape),
    ) {
        Artwork(song.thumbnailUrl, Modifier.fillMaxSize(), shape = shape, sizePx = px)
    }
}

/** «● REPRODUCIENDO · MIX …» y, si toca, la píldora del vídeo. */
@Composable
private fun StatusLine(state: PlayerState, stage: TvStage, song: Song) {
    val colors = OndaraTheme.colors
    val error = state.error != null
    Row(verticalAlignment = Alignment.CenterVertically) {
        StageDot(if (error) colors.onMuted else colors.accent)
        Spacer(Modifier.width(10.dp))
        Text(
            statusLine(state).uppercase(),
            style = TvTheme.type.label.copy(letterSpacing = 2.sp, fontWeight = FontWeight.SemiBold),
            color = colors.onBackground.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        videoBadge(stage, song)?.let {
            Spacer(Modifier.width(12.dp))
            StageBadge(it)
        }
    }
}

/**
 * Píldora del vídeo: solo con el interruptor encendido y algo que contar. Un vídeo subido por un usuario se reproduce tal
 * cual y no se presenta como oficial.
 */
internal fun videoBadge(stage: TvStage, song: Song? = null): String? = when {
    !stage.videoEnabled -> null
    stage.video is VideoModeState.Playing && song?.videoType == MusicVideoType.USER_VIDEO -> "VIDEO"
    stage.video is VideoModeState.Playing -> "VIDEO OFICIAL"
    stage.video is VideoModeState.Loading -> "BUSCANDO VIDEO"
    else -> null
}

/** Título enorme si es corto (una línea a 52 sp); si es largo, 36 sp en dos líneas. */
@Composable
private fun SongTitle(song: Song) {
    val colors = OndaraTheme.colors
    val short = song.title.length <= SHORT_TITLE
    Text(
        song.title,
        style = if (short) TvTheme.type.hero else TvTheme.type.display,
        color = colors.onBackground,
        maxLines = if (short) 1 else 2,
        overflow = TextOverflow.Ellipsis,
    )
    if (song.artistLine.isNotBlank()) {
        StageGap(6.dp)
        Text(song.artistLine, style = TvTheme.type.headline, color = colors.onBackground.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Controls(state: PlayerState, stage: TvStage, actions: TvPlayerActions, memory: TvFocusMemory, canShowLyrics: Boolean) {
    Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        StageIconButton(OndaraIcons.Previous, "Anterior", actions.previous, Modifier.rememberFocus(memory, "player/previous"))
        StagePlayButton(state.isPlayingOrBuffering, actions.toggle, Modifier.rememberFocus(memory, PLAY_KEY))
        StageIconButton(OndaraIcons.Next, "Siguiente", actions.next, Modifier.rememberFocus(memory, "player/next"), enabled = state.canSkipNext)
        Spacer(Modifier.width(18.dp))
        if (canShowLyrics) {
            StageToggle(
                OndaraIcons.Lyrics, "Letra", if (stage.lyricsEnabled) "Ocultar letra" else "Mostrar letra", stage.lyricsEnabled,
                actions.toggleLyrics, Modifier.rememberFocus(memory, "player/lyrics"),
            )
        }
        StageToggle(
            OndaraIcons.Video, "Video", if (stage.videoEnabled) "Quitar video" else "Ver video", stage.videoEnabled,
            actions.toggleVideo, Modifier.rememberFocus(memory, "player/video"),
        )
    }
}

/** Qué está pasando, en una línea: error, carga o de dónde viene la cola. */
private fun statusLine(state: PlayerState): String = when {
    state.error != null -> "No se pudo reproducir: ${state.error}"
    state.isBuffering -> "Cargando…"
    state.context != null -> "Reproduciendo · ${state.context?.title}"
    else -> "Reproduciendo"
}

@Composable
private fun Progress(position: State<Long>, durationMs: Long) {
    val colors = OndaraTheme.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(formatPosition(position.value), style = TvTheme.type.label, color = colors.onBackground.copy(alpha = 0.8f))
        Spacer(Modifier.width(14.dp))
        Box(
            Modifier
                .weight(1f)
                .height(4.dp)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo(fraction(position.value, durationMs), 0f..1f) }
                .clip(CircleShape)
                .drawBehind {
                    // Se lee la posición en la fase de dibujo: cada tic redibuja la barra, no la pantalla.
                    drawRoundRect(TRACK, cornerRadius = CornerRadius(size.height / 2))
                    val f = fraction(position.value, durationMs)
                    drawRoundRect(colors.accent, size = Size(size.width * f, size.height), cornerRadius = CornerRadius(size.height / 2))
                },
        )
        Spacer(Modifier.width(14.dp))
        Text(if (durationMs > 0) formatDuration((durationMs / 1000).toInt()) else "", style = TvTheme.type.label, color = colors.onBackground.copy(alpha = 0.8f))
    }
}

private fun fraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

/** Estado del modo ambiente y el modificador que lo maneja con las teclas. */
private class Ambient(val hidden: Boolean, val modifier: Modifier)

/**
 * Modo ambiente: solo con el vídeo visible, el foco dentro de la pantalla y la lista arriba (no mientras se mira la
 * cola). Tras [delayMs] (4 s; 2 s en modo vídeo) sin teclas se ocultan los controles; la primera tecla los devuelve y se consume
 * (también su tecla soltada, para que Atrás no salga de la pantalla). La hora de la última tecla no es estado de
 * Compose: pulsar teclas con los controles a la vista no recompone nada.
 */
@Composable
private fun rememberAmbient(enabled: Boolean, list: LazyListState, delayMs: Long): Ambient {
    var hidden by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    val lastKey = remember { LongArray(1) }
    val swallowed = remember { arrayOfNulls<Key>(1) }
    val atTop by remember { derivedStateOf { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 } }
    val active = enabled && focused && atTop
    LaunchedEffect(active, delayMs) {
        hidden = false
        if (!active) return@LaunchedEffect
        lastKey[0] = SystemClock.uptimeMillis()
        while (true) {
            val wait = lastKey[0] + delayMs - SystemClock.uptimeMillis()
            if (wait > 0) {
                delay(wait)
            } else {
                hidden = true
                snapshotFlow { hidden }.first { !it }
            }
        }
    }
    val immersive = LocalTvImmersive.current
    SideEffect { immersive.value = hidden }
    DisposableEffect(immersive) { onDispose { immersive.value = false } }
    val modifier = Modifier
        .onFocusChanged { focused = it.hasFocus }
        .onPreviewKeyEvent { event ->
            when {
                event.type == KeyEventType.KeyUp && event.key == swallowed[0] -> {
                    swallowed[0] = null
                    true
                }
                event.type != KeyEventType.KeyDown -> false
                else -> {
                    lastKey[0] = SystemClock.uptimeMillis()
                    if (hidden) {
                        swallowed[0] = event.key
                        hidden = false
                    }
                    swallowed[0] == event.key
                }
            }
        }
    return Ambient(hidden, modifier)
}

const val PLAY_KEY = "player/play"
private const val UPCOMING_MAX = 20
private const val FOCUS_RETRY_FRAMES = 6
private const val SHORT_TITLE = 18
private const val CHROME_FADE_MS = 500
private const val AMBIENT_DELAY_MS = 4_000L

/** En modo vídeo (desde Videos) los controles se apartan antes: se vino a ver el vídeo. */
private const val WATCH_AMBIENT_DELAY_MS = 2_000L

/** En modo ambiente los velos bajan al 60 %: se ve más vídeo y el título (ya pequeño, abajo) y la letra se leen. */
private const val AMBIENT_SCRIM = 0.6f

/** Tamaño del título en modo ambiente respecto al normal. */
private const val AMBIENT_TITLE_SCALE = 0.62f
private val ART_SIZE = 120.dp
private val INFO_WIDTH = 560.dp
private val INFO_WIDTH_LYRICS = 380.dp
private val QUEUE_PEEK = 44.dp
private val TRACK = Color.White.copy(alpha = 0.22f)
