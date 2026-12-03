package app.ondara.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp

/** Tokens del reproductor inmersivo de Cupertino, comunes a ambas apariencias. */
object CupertinoPlayerTokens {
    val foreground = Color.White
    val muted = foreground.copy(alpha = 0.70f)
    val track = foreground.copy(alpha = 0.28f)
    val progress = foreground.copy(alpha = 0.85f)
    val backdropBase = Color.Black
    const val artworkOpacity = 0.40f
    val scrim = backdropBase.copy(alpha = 0.20f)
    val lightestBackground = scrim.compositeOver(foreground.copy(alpha = artworkOpacity).compositeOver(backdropBase))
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
    val playGlyph = 48.dp
    val skipGlyph = 36.dp
}
