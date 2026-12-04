package app.ondara.feature.player

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PerformanceTier
import app.ondara.core.ui.SoftBlurArtwork

/**
 * Fondo del reproductor Ondara: el color de la portada arriba (donde la portada nítida es opaca y se funde en
 * [base]) y, desde la mitad, la propia portada muy desenfocada asomando con suavidad detrás del progreso y los
 * controles, como un desenfoque progresivo derivado de la carátula.
 *
 * La portada desenfocada es [SoftBlurArtwork] (64 px, Dual‑Kawase en CPU una vez y cacheada): coste cero por
 * fotograma y sin `RenderEffect`, así que vale también en el nivel LIGHT. Con el desenfoque desactivado (ajuste o
 * accesibilidad) o en MINIMAL queda el [base] sólido de siempre. El velo se calcula con [ondaraBackdropScrim]
 * para que el texto blanco atenuado mantenga AA aunque la portada sea muy clara.
 */
@Composable
internal fun OndaraPlayerBackdrop(
    url: String?, base: Color, blurDisabled: Boolean, coverHeightPx: () -> Int, modifier: Modifier = Modifier,
) {
    val enabled = url != null && !blurDisabled && !OndaraTheme.blurDisabled && OndaraTheme.tier != PerformanceTier.MINIMAL
    Box(modifier.clipToBounds().background(base)) {
        if (!enabled) return@Box
        val artwork = OndaraTheme.artwork
        val scrim = remember(base, artwork.dominant, artwork.vibrant, artwork.top) {
            ondaraBackdropScrim(base, listOf(artwork.dominant, artwork.vibrant, artwork.top))
        }
        val saturation = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(BACKDROP_SATURATION) }) }
        val reduced = OndaraTheme.motion.reduced
        Crossfade(url, Modifier.fillMaxSize(), if (reduced) snap() else tween(BACKDROP_FADE_MS), label = "Fondo de la portada") {
            SoftBlurArtwork(it, Modifier.fillMaxSize(), colorFilter = saturation)
        }
        Box(Modifier.fillMaxSize().drawWithCache {
            // El velo empieza donde termina la portada, también al aparecer o desaparecer la siguiente canción.
            val start = (coverHeightPx() / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val end = start + (1f - start) * BACKDROP_REVEAL_FRACTION
            val veil = Brush.verticalGradient(
                0f to base,
                start to base,
                end to base.copy(alpha = scrim),
                1f to base.copy(alpha = (scrim + BACKDROP_FOOT).coerceAtMost(1f)),
            )
            onDrawBehind { drawRect(veil) }
        })
    }
}

/**
 * Opacidad mínima de [base] sobre la portada desenfocada para que el blanco al [BACKDROP_TEXT_ALPHA] alcance AA
 * (el umbral con el que se oscureció [base]: con opacidad 1 siempre se cumple). La portada se aproxima por el
 * más claro de sus [colors] de paleta (la saturación conserva la luminancia). Nunca baja de [BACKDROP_MIN_SCRIM]:
 * el tono propio de Ondara sigue mandando. O(1) (≤ 45 pasos).
 */
internal fun ondaraBackdropScrim(base: Color, colors: List<Color>): Float {
    val brightest = (colors.maxByOrNull { it.luminance() } ?: base).copy(alpha = 1f)
    val text = Color.White.copy(alpha = BACKDROP_TEXT_ALPHA)
    var alpha = BACKDROP_MIN_SCRIM
    while (alpha < 1f) {
        val backdrop = base.copy(alpha = alpha).compositeOver(brightest)
        if (ColorMath.contrast(text.compositeOver(backdrop).toArgb(), backdrop.toArgb()) >= ColorMath.AA_TEXT) return alpha
        alpha += SCRIM_STEP
    }
    return 1f
}

internal const val BACKDROP_MIN_SCRIM = 0.55f
internal const val BACKDROP_TEXT_ALPHA = 0.55f
private const val SCRIM_STEP = 0.01f
private const val BACKDROP_REVEAL_FRACTION = 0.4f
private const val BACKDROP_FOOT = 0.12f
private const val BACKDROP_SATURATION = 1.2f
private const val BACKDROP_FADE_MS = 450
