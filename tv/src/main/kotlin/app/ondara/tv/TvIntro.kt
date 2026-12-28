package app.ondara.tv

import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraBrandMark
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.perf.TvProbe
import app.ondara.core.tvui.TvTheme
import app.ondara.core.ui.perf.BlurProbe
import app.ondara.core.ui.perf.FrameProbeRecorder

/**
 * Primer inicio: la marca de Ondara sobre un fondo vivo. Ese fondo **es** la prueba corta y oculta: color animado,
 * desenfoque en vivo (Android 12+) y tarjetas que escalan, lo mismo que pide el nivel alto. Durante [PROBE_MS] se
 * miden los fotogramas reales y el resultado decide el nivel en Automático. Solo ocurre una vez por instalación.
 */
@Composable
fun TvIntro(onMeasured: (TvProbe) -> Unit) {
    val context = LocalContext.current
    val done by rememberUpdatedState(onMeasured)
    LaunchedEffect(Unit) {
        val recorder = FrameProbeRecorder(BlurProbe.refreshRate(context))
        val end = withFrameNanos { it } + PROBE_MS * 1_000_000L
        while (true) {
            val now = withFrameNanos { it }
            recorder.onFrame(now)
            if (now >= end) break
        }
        val result = recorder.result()
        done(TvProbe(result.frames, result.slowFrames))
    }
    Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background), contentAlignment = Alignment.Center) {
        ProbeBackdrop()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            OndaraBrandMark(size = 96.dp, contentDescription = "Ondara")
            Spacer(Modifier.height(28.dp))
            Text("Ondara", style = TvTheme.type.hero, color = OndaraTheme.colors.onBackground)
            Spacer(Modifier.height(8.dp))
            Text("Preparando la app para este televisor", style = TvTheme.type.body, color = OndaraTheme.colors.onMuted)
        }
    }
}

const val PROBE_MS = 2_400L

@Composable
private fun ProbeBackdrop() {
    val transition = rememberInfiniteTransition(label = "prueba")
    val t by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(2_000, easing = LinearEasing), RepeatMode.Reverse), label = "t")
    val accent = OndaraTheme.colors.accent
    val surface = OndaraTheme.colors.surfaceHigh
    val blur = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        RenderEffect.createBlurEffect(48f, 48f, Shader.TileMode.DECAL).asComposeRenderEffect()
    } else {
        null
    }
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                alpha = 0.5f
                renderEffect = blur
            }
            .drawBehind {
                val center = Offset(size.width * (0.3f + 0.4f * t), size.height * (0.4f + 0.2f * t))
                drawRect(Brush.radialGradient(listOf(accent.copy(alpha = 0.35f), surface.copy(alpha = 0f)), center, size.width * 0.5f))
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            repeat(5) { i ->
                Box(
                    Modifier
                        .size(150.dp)
                        .graphicsLayer {
                            val phase = (t + i * 0.2f) % 1f
                            scaleX = 0.9f + 0.16f * phase
                            scaleY = scaleX
                            translationY = -40f * phase
                        }
                        .background(surface, OndaraTheme.shapes.medium),
                )
            }
        }
    }
}
