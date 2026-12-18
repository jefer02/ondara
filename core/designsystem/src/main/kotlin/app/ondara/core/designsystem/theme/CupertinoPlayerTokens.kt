package app.ondara.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp

/** Tokens del reproductor inmersivo de Cupertino, comunes a ambas apariencias. */
object CupertinoPlayerTokens {
    val foreground = Color.White
    val muted = foreground.copy(alpha = 0.70f)
    val track = foreground.copy(alpha = 0.28f)
    val progress = foreground.copy(alpha = 0.85f)
    val backdropBase = Color.Black

    /** Velo normal (Apple Music): la portada se ve con sus colores, no lavada ni gris. */
    const val minScrim = 0.20f

    /** Tope del velo, solo para portadas casi blancas. */
    const val maxScrim = 0.72f

    /** El fondo más claro posible (portada blanca con su velo adaptativo): referencia AA del acento. */
    val lightestBackground: Color by lazy { backdropBase.copy(alpha = scrimAlpha(foreground, foreground)).compositeOver(foreground) }

    /**
     * Velo adaptativo: el mínimo en [minScrim, maxScrim] con el que el texto secundario ([muted]) alcanza AA sobre la
     * portada desenfocada, aproximada por su color más claro entre dominante y vibrante. Portadas oscuras o
     * coloridas quedan con el 20 %; solo las muy claras se oscurecen más. O(1) (≤ 53 pasos de 1 %).
     */
    fun scrimAlpha(dominant: Color, vibrant: Color): Float {
        val base = if (dominant.luminance() >= vibrant.luminance()) dominant else vibrant
        var alpha = minScrim
        while (alpha < maxScrim) {
            val backdrop = backdropBase.copy(alpha = alpha).compositeOver(base.copy(alpha = 1f))
            val text = muted.compositeOver(backdrop)
            if (ColorMath.contrast(text.toArgb(), backdrop.toArgb()) >= ColorMath.AA_TEXT + AA_MARGIN) return alpha
            alpha += SCRIM_STEP
        }
        return maxScrim
    }

    private const val SCRIM_STEP = 0.01f
    private const val AA_MARGIN = 0.2
    const val saturation = 1.30f
    val blur = 90.dp
    const val backdropImagePx = 240
    const val driftPeriodMs = 26_000
    const val backdropScale = 1.14f
    const val scaleDrift = 0.04f
    const val translationDrift = 0.03f
    val artworkShape = RoundedCornerShape(12.dp)
    val artworkElevation = 12.dp
    const val pausedScale = 0.82f

    /** iOS 26: pausa de ~40 dp y saltos de ~34 dp (docs/v9/REFERENCIAS_APPLE_MUSIC.md §5.12). */
    val playGlyph = 40.dp
    val skipGlyph = 34.dp
}
