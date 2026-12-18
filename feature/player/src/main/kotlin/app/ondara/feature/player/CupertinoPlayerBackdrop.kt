package app.ondara.feature.player

import app.ondara.core.designsystem.component.LocalPlaybackActive
import app.ondara.core.designsystem.component.rememberAmbientClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PerformanceTier
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.artworkCandidates
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun CupertinoPlayerBackdrop(url: String?, active: Boolean, modifier: Modifier = Modifier) {
    val tokens = OndaraTheme.cupertinoPlayer
    val artwork = OndaraTheme.artwork
    val realTimeBlur = OndaraTheme.blurEffects && OndaraTheme.tier == PerformanceTier.FULL
    // Deriva acumulativa: avanza solo con el reproductor abierto y la música sonando, y al reanudar sigue desde la
    // última fase (sin saltos). En pausa no pide fotogramas.
    val drifting = url != null && active && realTimeBlur && !OndaraTheme.motion.reduced
    val clock = rememberAmbientClock(drifting && LocalPlaybackActive.current)
    val period = tokens.driftPeriodMs / 1000f
    val phase = if (drifting) clock else null
    val saturation = remember(tokens.saturation) {
        ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(tokens.saturation) })
    }
    Box(modifier.clipToBounds().background(tokens.backdropBase)) {
        // La portada a plena intensidad; el velo se adapta a lo clara que sea (AA sin lavar los colores).
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(artwork.dominant, artwork.vibrant))))
            if (url != null && realTimeBlur) {
                val context = LocalContext.current
                val request = remember(context, url) {
                    ImageRequest.Builder(context)
                        .data(artworkCandidates(url, tokens.backdropImagePx).first())
                        .size(tokens.backdropImagePx)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val angle = phase?.let { (it.floatValue / period) * (2 * PI).toFloat() } ?: 0f
                        val scale = tokens.backdropScale + tokens.scaleDrift * sin(angle)
                        scaleX = scale
                        scaleY = scale
                        translationX = size.width * tokens.translationDrift * sin(angle)
                        translationY = size.height * tokens.translationDrift * cos(angle)
                    }.blur(tokens.blur, BlurredEdgeTreatment.Rectangle),
                    contentScale = ContentScale.Crop,
                    colorFilter = saturation,
                )
            } else if (url != null) {
                key(url) { SoftBlurArtwork(url, Modifier.fillMaxSize(), colorFilter = saturation) }
            }
        }
        val scrim = remember(artwork.dominant, artwork.vibrant) { tokens.scrimAlpha(artwork.dominant, artwork.vibrant) }
        Box(Modifier.fillMaxSize().background(tokens.backdropBase.copy(alpha = scrim)))
    }
}
