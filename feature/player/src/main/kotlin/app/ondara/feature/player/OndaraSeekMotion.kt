// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/PlayerProgressSlider.kt y ui/utils/RubberBand.kt
package app.ondara.feature.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** Observa el dedo sin consumir eventos. El deslizador conserva el control de la búsqueda. */
internal fun Modifier.seekStretch(stretch: MutableFloatState): Modifier = pointerInput(stretch) {
    val reach = 26.dp.toPx()
    coroutineScope {
        var settle: Job? = null
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            settle?.cancel()
            do {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.first()
                if (change.pressed) {
                    val x = change.position.x
                    val over = x - x.coerceIn(0f, size.width.toFloat())
                    stretch.floatValue = sign(over) * (1f - 1f / (abs(over) * .55f / reach + 1f)) * reach
                }
            } while (change.pressed)
            if (stretch.floatValue != 0f) settle = launch {
                animate(stretch.floatValue, 0f, animationSpec = spring(.45f, 420f)) { value, _ -> stretch.floatValue = value }
            }
        }
    }
}.graphicsLayer {
    val distance = stretch.floatValue
    if (size.width > 0f) scaleX = 1f + abs(distance) / size.width
    scaleY = 1f - .18f * (abs(distance) / 26.dp.toPx()).coerceIn(0f, 1f)
    transformOrigin = TransformOrigin(if (distance > 0f) 0f else 1f, .5f)
}

internal fun Modifier.seekTimeMotion(open: State<Float>, stretch: MutableFloatState, end: Boolean): Modifier = graphicsLayer {
    translationX = if (end) stretch.floatValue.coerceAtLeast(0f) else stretch.floatValue.coerceAtMost(0f)
    translationY = 4.dp.toPx() * open.value
    scaleX = 1f + .1f * open.value
    scaleY = scaleX
    transformOrigin = TransformOrigin(if (end) 1f else 0f, .5f)
}
