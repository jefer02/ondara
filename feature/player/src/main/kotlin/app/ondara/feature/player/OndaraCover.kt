// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/MorphingCover.kt y SongCarousel.kt
package app.ondara.feature.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.progressiveBottomBlur
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.Artwork

@Composable
internal fun OndaraCover(
    state: PlayerUiState, base: Color, onEvent: (PlayerEvent) -> Unit, artworkModifier: Modifier, showBlur: Boolean, canvasEnabled: Boolean, onEdit: () -> Unit,
) {
    val player = state.player
    val song = player.current ?: return
    val reduced = OndaraTheme.motion.reduced
    val blur = showBlur && OndaraTheme.blurEffects && !state.settings.blurDisabled
    val edit by rememberUpdatedState(onEdit)
    val events by rememberUpdatedState(onEvent)
    val fling = with(LocalDensity.current) { 500.dp.toPx() }
    var width by remember { mutableIntStateOf(0) }
    var offset by remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { delta -> offset = (offset + delta).coerceIn(-width.toFloat(), width.toFloat()) }
    val neighbor by remember { derivedStateOf { if (offset < 0f) 1 else if (offset > 0f) -1 else 0 } }
    Box(Modifier.fillMaxSize().clipToBounds().onSizeChanged { width = it.width }.semantics {
        onLongClick("Ajustes del reproductor") { edit(); true }
    }.pointerInput(Unit) { detectTapGestures(onLongPress = { edit() }) }
        .draggable(drag, Orientation.Horizontal, onDragStopped = { velocity ->
            val event = coverSkip(offset, width, player.canSkipNext, velocity, fling)
            val target = when (event) {
                PlayerEvent.Next -> -width.toFloat()
                PlayerEvent.Previous -> if (player.currentIndex > 0) width.toFloat() else 0f
                else -> 0f
            }
            if (!reduced) drag.drag {
                animate(offset, target, animationSpec = spring(1f, 324f)) { value, _ -> offset = value }
            }
            event?.let(events)
            offset = 0f
        })) {
        val layer = if (blur) Modifier.progressiveBottomBlur() else Modifier
        Box(artworkModifier.fillMaxSize().graphicsLayer { translationX = if (reduced) 0f else offset }.then(layer)) {
            Artwork(song.thumbnailUrl, Modifier.fillMaxSize(), RectangleShape, sizePx = 1080,
                contentDescription = "Portada de ${song.title}", playing = true)
            if (canvasEnabled) CanvasLayers(state.canvas, state.canvasSurfaces, song.thumbnailUrl) { slot, surface ->
                onEvent(PlayerEvent.CanvasSurface(slot, surface))
            }
        }
        if (!reduced && neighbor != 0) player.queue.getOrNull(player.currentIndex + neighbor)?.let {
            Artwork(it.thumbnailUrl, Modifier.fillMaxSize().graphicsLayer { translationX = width * neighbor + offset }.then(layer),
                RectangleShape, sizePx = 1080, playing = true)
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .55f to Color.Transparent, .84f to base.copy(alpha = .72f), 1f to base,
        )))
    }
}
