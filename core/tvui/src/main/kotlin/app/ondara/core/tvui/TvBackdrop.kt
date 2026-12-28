package app.ondara.core.tvui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import app.ondara.core.designsystem.theme.OndaraTheme

/**
 * Fondo de pantalla de TV teñido suavemente por la portada.
 *
 * - Alto: degradado radial del color dominante que deriva despacio (60 s por vuelta), leído en la fase de dibujo.
 * - Medio: el mismo degradado, fijo.
 * - Bajo: negro sólido.
 *
 * El tinte se limita al 26 % sobre el negro: el texto blanco y gris sigue por encima de 4,5:1 con cualquier portada.
 */
@Composable
fun TvBackdrop(tint: Color?, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val effects = TvTheme.effects
    val background = OndaraTheme.colors.background
    val target = if (effects.artworkTint && tint != null) tint.copy(alpha = TINT_ALPHA).compositeOver(background) else background
    val color = animateColorAsState(target, tween(if (effects.screenMs == 0) 0 else TINT_MS), label = "tinte")
    val drift: State<Float> = if (effects.animatedBackground) {
        rememberInfiniteTransition(label = "fondo").animateFloat(
            0f, 1f, infiniteRepeatable(tween(DRIFT_MS, easing = LinearEasing), RepeatMode.Reverse), label = "deriva",
        )
    } else {
        remember { ZeroState }
    }
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                drawRect(background)
                val c = color.value
                if (c != background) {
                    val d = drift.value
                    val center = Offset(size.width * (0.18f + 0.22f * d), size.height * (0.1f + 0.15f * d))
                    drawRect(Brush.radialGradient(listOf(c, background), center = center, radius = size.width * 0.75f))
                }
            },
    ) { content() }
}

private object ZeroState : State<Float> { override val value = 0f }

private const val TINT_ALPHA = 0.26f
private const val TINT_MS = 600
private const val DRIFT_MS = 30_000
