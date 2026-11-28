package app.ondara.core.designsystem.component

import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.OndaraTheme

/** Altura (fracción de la pantalla) donde empieza el desenfoque progresivo inferior del reproductor. */
const val PROGRESSIVE_BLUR_START = 0.55f

/**
 * Desenfoque **progresivo** de la mitad inferior del contenido (REF 8‑F): nítido hasta [start] de la altura y
 * desenfocado con [radius] en el borde inferior. API 31+: una sola cadena de `RenderEffect` sobre la capa
 * (contenido + desenfoque enmascarado por un degradado vertical), así que funciona igual con portadas,
 * `TextureView` de canvas o vídeo, sin capturar la pantalla. El efecto se recrea solo al cambiar la altura:
 * O(1) por fotograma (el coste del desenfoque lo paga la GPU). API < 31 o temas mate (`materials.blur == 0`):
 * sin desenfoque, solo el oscurecido de [ProgressiveBottomScrim]. Medición en dispositivo:
 * `adb shell dumpsys gfxinfo app.ondara framestats` con el reproductor abierto.
 */
fun Modifier.progressiveBottomBlur(radius: Dp = 36.dp, start: Float = PROGRESSIVE_BLUR_START): Modifier = composed {
    val matte = OndaraTheme.materials.blur.value == 0f
    if (matte || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return@composed this
    var height by remember { mutableIntStateOf(0) }
    val radiusPx = with(LocalDensity.current) { radius.toPx() }
    val effect = remember(height, radiusPx, start) { if (height > 0) progressiveEffect(height.toFloat(), radiusPx, start) else null }
    onSizeChanged { height = it.height }.graphicsLayer { renderEffect = effect }
}

@RequiresApi(Build.VERSION_CODES.S)
private fun progressiveEffect(height: Float, radius: Float, start: Float): androidx.compose.ui.graphics.RenderEffect {
    // `createOffsetEffect(0, 0)` es la identidad: representa el contenido original como entrada.
    val content = RenderEffect.createOffsetEffect(0f, 0f)
    val blurred = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
    val mask = RenderEffect.createShaderEffect(
        LinearGradient(0f, height * start, 0f, height, android.graphics.Color.TRANSPARENT, android.graphics.Color.BLACK, Shader.TileMode.CLAMP),
    )
    // SRC_IN: el desenfoque solo donde la máscara es opaca; SRC_OVER: encima del contenido nítido.
    val maskedBlur = RenderEffect.createBlendModeEffect(mask, blurred, BlendMode.SRC_IN)
    return RenderEffect.createBlendModeEffect(content, maskedBlur, BlendMode.SRC_OVER).asComposeRenderEffect()
}

/**
 * Oscurecido degradado inferior teñido con el color dominante de la portada, desde [start] de la altura.
 * Va encima del fondo (desenfocado o no) y debajo de la información y los controles.
 */
@Composable
fun ProgressiveBottomScrim(modifier: Modifier = Modifier, start: Float = PROGRESSIVE_BLUR_START, strength: Float = 0.78f) {
    val tint = lerp(OndaraTheme.artwork.dominant, Color.Black, 0.72f)
    Box(
        modifier.fillMaxSize().background(
            Brush.verticalGradient(
                0f to Color.Transparent,
                start to Color.Transparent,
                (start + 1f) / 2 to tint.copy(alpha = strength * 0.55f),
                1f to tint.copy(alpha = strength),
            ),
        ),
    )
}
