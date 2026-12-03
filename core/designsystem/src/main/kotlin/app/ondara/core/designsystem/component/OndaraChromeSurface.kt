// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/component/FrostedGlass.kt y ui/component/GlassKit.kt
package app.ondara.core.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.OndaraTheme
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

private val ChromeShadow = Shadow(radius = 6.3.dp, spread = 2.dp, color = Color.Black.copy(alpha = 0.12f))

@Composable
fun OndaraChromeSurface(modifier: Modifier, shape: Shape, content: @Composable BoxScope.() -> Unit) {
    val colors = OndaraTheme.colors
    val haze = LocalHazeState.current
    val density = LocalDensity.current
    val glass = if (haze != null && OndaraTheme.blurEffects) {
        Modifier.hazeEffect(haze, HazeStyle(
            backgroundColor = colors.chromeSurface,
            blurRadius = with(density) { 48f.toDp() },
            tints = listOf(HazeTint(colors.chromeSurface.copy(alpha = 0.78f))),
            fallbackTint = HazeTint(colors.chromeSurface),
            noiseFactor = 0.035f,
        ))
    } else Modifier.background(colors.chromeSurface)
    val shadow = if (OndaraTheme.lite) Modifier else Modifier.dropShadow(shape, ChromeShadow)
    Box(modifier.then(shadow).clip(shape).then(glass)
        .border(with(density) { 2f.toDp() }, colors.chromeInk.copy(alpha = 0.05f), shape)) {
        CompositionLocalProvider(LocalContentColor provides colors.chromeInk) { content() }
    }
}
