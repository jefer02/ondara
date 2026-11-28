package app.ondara.core.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.AnchoredDraggableDefaults
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.rememberHaptics
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.SwipeQueueLogic
import app.ondara.core.model.Song
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlin.math.roundToInt

/**
 * Acción de "deslizar a la derecha" en las filas de canción. La app la provee (reproducir a continuación +
 * snackbar con Deshacer); la cola la sustituye por "mover a actual+1". `null` = sin gesto (previews, pruebas).
 */
val LocalSongSwipe = staticCompositionLocalOf<((Song) -> Unit)?> { null }

private enum class SwipeAnchor { Rest, Queued }

/**
 * Envoltorio del gesto (v5): `AnchoredDraggable` horizontal entre reposo y el 50 % del ancho; soltar más
 * allá del 30 % (o lanzar) encola y la fila vuelve con un spring. El panel de acento solo pinta la franja
 * descubierta. Al cruzar el umbral hay un toque háptico y el icono crece. Solo consume arrastres
 * horizontales (tras la pendiente táctil), así que no interfiere con el scroll vertical ni con el asa de
 * reordenar de la cola. Coste: O(1) por fotograma, el desplazamiento se lee en la fase de layout.
 */
@Composable
fun SwipeToQueue(song: Song, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val action = LocalSongSwipe.current
    if (action == null) {
        Box(modifier) { content() }
        return
    }
    val onQueue by rememberUpdatedState { action(song) }
    val haptics = rememberHaptics()
    val motion = OndaraTheme.motion
    val accent = OndaraTheme.colors.accent
    var width by remember { mutableIntStateOf(0) }
    val state = remember { AnchoredDraggableState(SwipeAnchor.Rest) }
    LaunchedEffect(width) {
        if (width > 0) state.updateAnchors(DraggableAnchors { SwipeAnchor.Rest at 0f; SwipeAnchor.Queued at width * SwipeQueueLogic.MAX_REVEAL })
    }
    // Llegar al ancla "encolada" dispara la acción una vez y vuelve a reposo.
    LaunchedEffect(state) {
        snapshotFlow { state.settledValue }.filter { it == SwipeAnchor.Queued }.collect {
            onQueue()
            state.animateTo(SwipeAnchor.Rest, motion.spring())
        }
    }
    val armedState = remember(state) { androidx.compose.runtime.derivedStateOf { SwipeQueueLogic.crossed(state.offset, width.toFloat()) } }
    LaunchedEffect(armedState) {
        snapshotFlow { armedState.value }.distinctUntilChanged().drop(1).collect { if (it) haptics.tick() }
    }
    val armed by armedState
    val iconScale by animateFloatAsState(if (armed) 1.25f else 0.85f, motion.bouncy(0.5f, 600f), label = "swipeIcon")
    val fling = AnchoredDraggableDefaults.flingBehavior(state, positionalThreshold = { it * SwipeQueueLogic.POSITIONAL }, animationSpec = motion.spring())
    Box(
        modifier
            .onSizeChanged { width = it.width }
            .semantics {
                customActions = listOf(CustomAccessibilityAction("Reproducir a continuación") { onQueue(); true })
            },
    ) {
        Box(
            Modifier.matchParentSize().drawBehind {
                val x = state.offset.takeIf { !it.isNaN() } ?: 0f
                if (x > 0f) drawRect(accent.copy(alpha = if (armed) 1f else 0.75f), size = Size(x, size.height))
            },
            contentAlignment = Alignment.CenterStart,
        ) {
            Icon(
                OndaraIcons.Queue, null, tint = OndaraTheme.colors.onAccent, size = 22.dp,
                modifier = Modifier.padding(start = OndaraTheme.spacing.screen).graphicsLayer {
                    val progress = ((state.offset.takeIf { !it.isNaN() } ?: 0f) / (width * SwipeQueueLogic.THRESHOLD).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    alpha = progress
                    scaleX = iconScale * (0.6f + 0.4f * progress)
                    scaleY = scaleX
                },
            )
        }
        Box(
            Modifier
                .offset { IntOffset((state.offset.takeIf { !it.isNaN() } ?: 0f).roundToInt(), 0) }
                .anchoredDraggable(state, Orientation.Horizontal, flingBehavior = fling),
        ) { content() }
    }
}
