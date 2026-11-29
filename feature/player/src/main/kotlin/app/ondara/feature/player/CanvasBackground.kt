// Adaptado de Echo Music (https://github.com/EchoMusicApp/Echo-Music), GPL-3.0.
package app.ondara.feature.player

import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import app.ondara.core.designsystem.component.MeshGradientBackground
import app.ondara.core.designsystem.component.twoToneDither
import app.ondara.core.designsystem.theme.DevicePerformance
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.CanvasState
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.CanvasSurfaces
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.SoftBlurArtwork

/** Parte superior de la pantalla que ocupa la imagen (o el clip) nítida; debajo queda su versión desenfocada. */
internal const val BACKDROP_SHARP_FRACTION = 0.62f

/**
 * Fondo del reproductor (REF de Echo Music): la portada o el clip **nítidos arriba** (62 % del alto, así una
 * imagen 16:9 se recorta mucho menos que a pantalla completa) que se **funden hacia abajo** con la misma
 * imagen muy desenfocada a pantalla completa. Sin animación de zoom: la imagen queda quieta y nítida.
 * Las animaciones solo se leen durante el dibujo, sin recomposición por fotograma.
 */
@Composable
internal fun CanvasBackground(
    state: CanvasState, surfaces: CanvasSurfaces, artworkUrl: String?,
    onSurface: (slot: Int, surface: Any?) -> Unit, modifier: Modifier = Modifier, dither: Boolean = false,
) {
    val motion = OndaraTheme.motion
    val colors = OndaraTheme.colors
    val duration = motion.slowMs.coerceIn(300, 400)
    ArtworkBackdrop(artworkUrl, modifier.then(if (dither) Modifier.twoToneDither(colors.onBlock, colors.blockLight) else Modifier)) {
        when {
            !canvasAllowed() -> Unit
            OndaraTheme.tier == PerformanceTier.LIGHT -> {
                // Una ranura, sin animar el alfa del vídeo: una capa de portada encima se desvanece al primer fotograma.
                val visible = state is CanvasState.Ready && 0 in surfaces.firstFrame
                val cover = animateFloatAsState(if (visible) 0f else 1f, motion.fade(duration), label = "canvas portada")
                CanvasTexture(0, surfaces, onSurface, Modifier.fillMaxSize())
                Artwork(
                    artworkUrl, Modifier.fillMaxSize().graphicsLayer { alpha = cover.value },
                    shape = RectangleShape, playing = true, sizePx = 1080,
                )
            }
            else -> repeat(2) { slot ->
                val visible = state is CanvasState.Ready && slot == surfaces.active && slot in surfaces.firstFrame
                val opacity = animateFloatAsState(if (visible) 1f else 0f, motion.fade(duration), label = "canvas $slot")
                CanvasTexture(slot, surfaces, onSurface, Modifier.fillMaxSize().graphicsLayer { alpha = opacity.value })
            }
        }
    }
}

/**
 * ¿Se reproduce el clip de fondo? FULL siempre; LIGHT solo en equipos capaces (en gama baja es el modo ligero de
 * v5: portada fija); MINIMAL y "reducir movimiento" nunca.
 */
@Composable
internal fun canvasAllowed(): Boolean {
    val context = LocalContext.current
    val lowEnd = remember { DevicePerformance.isLowEnd(context) }
    return !OndaraTheme.motion.reduced && when (OndaraTheme.tier) {
        PerformanceTier.FULL -> true
        PerformanceTier.LIGHT -> !lowEnd
        PerformanceTier.MINIMAL -> false
    }
}

/**
 * Composición común del fondo: capa desenfocada a pantalla completa + bloque nítido superior con máscara en
 * degradado ([sharpContent] se dibuja encima de la portada nítida, p. ej. el clip). La capa desenfocada usa
 * una miniatura de 96 px: ya es borrosa por sí misma, así que el efecto también existe antes de Android 12,
 * donde `Modifier.blur` no hace nada.
 */
@Composable
internal fun ArtworkBackdrop(artworkUrl: String?, modifier: Modifier = Modifier, sharpContent: @Composable BoxScope.() -> Unit = {}) {
    val blur = OndaraTheme.blurEffects
    Box(modifier.clipToBounds()) {
        MeshGradientBackground(OndaraTheme.artwork, Modifier.fillMaxSize())
        if (blur) {
            Artwork(
                artworkUrl,
                Modifier.fillMaxSize().graphicsLayer { scaleX = 1.25f; scaleY = 1.25f }.blur(48.dp),
                shape = RectangleShape, playing = true, sizePx = 96,
            )
        } else {
            // Sin blur en tiempo real (Android < 12 o modo ligero): desenfoque calculado una vez en CPU.
            SoftBlurArtwork(artworkUrl, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.25f; scaleY = 1.25f })
        }
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(BACKDROP_SHARP_FRACTION)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(Brush.verticalGradient(0f to Color.Black, 0.6f to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                },
        ) {
            Artwork(artworkUrl, Modifier.fillMaxSize(), shape = RectangleShape, playing = true, sizePx = 1080)
            sharpContent()
        }
    }
}

@Composable
private fun CanvasTexture(slot: Int, surfaces: CanvasSurfaces, onSurface: (Int, Any?) -> Unit, modifier: Modifier) {
    val callback by rememberUpdatedState(onSurface)
    val target = remember { arrayOfNulls<Surface>(1) }
    // Conserva las dimensiones de cada ranura durante el cruce con un vídeo de otra proporción.
    var streamWidth by remember { mutableIntStateOf(0) }
    var streamHeight by remember { mutableIntStateOf(0) }
    LaunchedEffect(surfaces.active, surfaces.width, surfaces.height) {
        if (surfaces.active == slot) { streamWidth = surfaces.width; streamHeight = surfaces.height }
    }
    DisposableEffect(slot) {
        onDispose { callback(slot, null); target[0]?.release(); target[0] = null }
    }
    AndroidView(factory = { context ->
        TextureView(context).apply {
            isOpaque = false
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, viewWidth: Int, viewHeight: Int) {
                    target[0] = Surface(texture)
                    callback(slot, target[0])
                    crop(streamWidth, streamHeight)
                }
                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, viewWidth: Int, viewHeight: Int) { crop(streamWidth, streamHeight) }
                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    callback(slot, null)
                    target[0]?.release()
                    target[0] = null
                    return true
                }
            }
        }
    }, update = { it.crop(streamWidth, streamHeight) }, modifier = modifier)
}

/** Búfer a resolución del stream y transformación center crop, equivalente a RESIZE_MODE_ZOOM. O(1). */
internal fun TextureView.crop(videoWidth: Int, videoHeight: Int) {
    if (videoWidth <= 0 || videoHeight <= 0 || width <= 0 || height <= 0) return
    surfaceTexture?.setDefaultBufferSize(videoWidth, videoHeight)
    val scale = centerCropScale(videoWidth, videoHeight, width, height)
    setTransform(Matrix().apply { setScale(scale.first, scale.second, width / 2f, height / 2f) })
}
