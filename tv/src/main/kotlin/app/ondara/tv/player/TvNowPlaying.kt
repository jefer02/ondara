package app.ondara.tv.player

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.PlayerController
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvButton
import app.ondara.core.tvui.TvCard
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvIconButton
import app.ondara.core.tvui.TvMessage
import app.ondara.core.tvui.TvRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.formatDuration
import app.ondara.core.ui.formatPosition
import app.ondara.core.ui.rememberArtworkPalette
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

@HiltViewModel
class TvNowPlayingViewModel @Inject constructor(private val player: PlayerController) : ViewModel() {
    val state = player.state
    val position = player.positionFlow(POSITION_TICK_MS)

    fun toggle() = player.togglePlayPause()
    fun next() = player.next()
    fun previous() = player.previous()
    fun skipTo(index: Int) = player.skipToIndex(index)

    private companion object {
        const val POSITION_TICK_MS = 500L
    }
}

/** Acciones del reproductor de TV (las pruebas y capturas las sustituyen). */
class TvPlayerActions(
    val toggle: () -> Unit = {},
    val next: () -> Unit = {},
    val previous: () -> Unit = {},
    val skipTo: (Int) -> Unit = {},
)

@Composable
fun TvNowPlayingScreen(onContentReady: () -> Unit, viewModel: TvNowPlayingViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val position = viewModel.position.collectAsStateWithLifecycle(0L)
    LaunchedEffect(Unit) { onContentReady() }
    TvNowPlayingContent(
        state = state,
        position = position,
        actions = TvPlayerActions(viewModel::toggle, viewModel::next, viewModel::previous, viewModel::skipTo),
    )
}

/**
 * «Reproduciendo»: portada, título, artista, progreso y Anterior · Pausa · Siguiente, que funcionan con cualquier
 * control (muchos no tienen botones multimedia). Debajo, «A continuación» con la cola: OK salta a esa canción. El foco
 * entra en Pausa/Reproducir y vuelve al último elemento usado. La posición se lee solo en la barra de progreso, así que
 * cada tic no recompone la pantalla.
 */
@Composable
fun TvNowPlayingContent(state: PlayerState, position: State<Long>, actions: TvPlayerActions) {
    val song = state.current
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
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

    val tint = rememberArtworkPalette(song?.thumbnailUrl)?.dominant
    TvBackdrop(tint) {
        if (song == null) {
            Box(Modifier.fillMaxSize().padding(start = TvSpacing.contentStart), contentAlignment = Alignment.Center) {
                TvMessage(OndaraIcons.Note, "No suena nada", "Elige una canción en Inicio y aparecerá aquí.")
            }
            return@TvBackdrop
        }
        val upcoming = state.queue.withIndex().drop(state.currentIndex + 1).take(UPCOMING_MAX)
        ProvideColumnPivot(0.3f) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties { onEnter = { if (!memory.restore()) memory.focus(PLAY_KEY) } }
                    .focusGroup(),
                contentPadding = PaddingValues(top = TvSpacing.safeVertical + 12.dp, bottom = TvSpacing.safeVertical + 40.dp),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap + 8.dp),
            ) {
                item(key = "now") {
                    NowPlaying(song, state, position, actions, memory)
                }
                if (upcoming.isNotEmpty()) {
                    item(key = "next") {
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

const val PLAY_KEY = "player/play"
private const val UPCOMING_MAX = 20
private const val FOCUS_RETRY_FRAMES = 6
private val ART_SIZE = 240.dp

@Composable
private fun NowPlaying(
    song: Song,
    state: PlayerState,
    position: State<Long>,
    actions: TvPlayerActions,
    memory: TvFocusMemory,
) {
    val colors = OndaraTheme.colors
    val px = with(LocalDensity.current) { ART_SIZE.roundToPx() }
    Row(
        Modifier.fillMaxWidth().padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(song.thumbnailUrl, Modifier.size(ART_SIZE).clip(OndaraTheme.shapes.large), shape = OndaraTheme.shapes.large, sizePx = px)
        Spacer(Modifier.width(40.dp))
        Column(Modifier.weight(1f)) {
            Text(statusLine(state), style = TvTheme.type.label, color = colors.onMuted, maxLines = 1)
            Spacer(Modifier.height(8.dp))
            Text(song.title, style = TvTheme.type.display, color = colors.onBackground, maxLines = 2)
            if (song.artistLine.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(song.artistLine, style = TvTheme.type.headline, color = colors.onMuted, maxLines = 1)
            }
            Spacer(Modifier.height(24.dp))
            Progress(position, durationMs = state.durationMs.takeIf { it > 0 } ?: song.durationSec * 1000L)
            Spacer(Modifier.height(24.dp))
            Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                TvIconButton(OndaraIcons.Previous, "Anterior", actions.previous, Modifier.rememberFocus(memory, "player/previous"))
                TvButton(
                    text = if (state.isPlayingOrBuffering) "Pausar" else "Reproducir",
                    onClick = actions.toggle,
                    modifier = Modifier.rememberFocus(memory, PLAY_KEY),
                    icon = if (state.isPlayingOrBuffering) OndaraIcons.Pause else OndaraIcons.Play,
                )
                TvIconButton(OndaraIcons.Next, "Siguiente", actions.next, Modifier.rememberFocus(memory, "player/next"), enabled = state.canSkipNext)
            }
        }
    }
}

/** Qué está pasando, en una línea: error, carga o de dónde viene la cola. */
private fun statusLine(state: PlayerState): String = when {
    state.error != null -> "No se pudo reproducir: ${state.error}"
    state.isBuffering -> "Cargando…"
    state.context != null -> "Reproduciendo desde ${state.context?.title}"
    else -> "Reproduciendo"
}

@Composable
private fun Progress(position: State<Long>, durationMs: Long) {
    val colors = OndaraTheme.colors
    Column(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction(position.value, durationMs), 0f..1f)
                }
                .clip(CircleShape)
                .background(colors.surfaceHigh)
                .drawBehind {
                    // Se lee la posición en la fase de dibujo: cada tic redibuja la barra, no la pantalla.
                    val f = fraction(position.value, durationMs)
                    drawRoundRect(colors.accent, size = Size(size.width * f, size.height), cornerRadius = CornerRadius(size.height / 2))
                },
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(formatPosition(position.value), style = TvTheme.type.label, color = colors.onMuted)
            Spacer(Modifier.weight(1f))
            Text(if (durationMs > 0) formatDuration((durationMs / 1000).toInt()) else "", style = TvTheme.type.label, color = colors.onMuted)
        }
    }
}

private fun fraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
