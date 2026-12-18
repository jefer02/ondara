package app.ondara.feature.home

import app.ondara.core.designsystem.icon.OndaraBrandMark
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.delay

/**
 * La marca, ya completa como la deja el splash (que la traza en Android 12+), viaja desde el centro hasta el hueco
 * del encabezado: la identidad pasa del arranque a la app sin repetir el gesto.
 */
@Composable
internal fun HomeLogoIntro(ink: Color, onFinished: () -> Unit) {
    val progress = remember { Animatable(0f) }
    val finish by rememberUpdatedState(onFinished)
    val colors = OndaraTheme.colors
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val dockTop = status + HomeHeaderTop + (OndaraTheme.spacing.touch - HomeLogoSize) / 2
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1f else -1f

    LaunchedEffect(Unit) {
        delay(180)
        progress.animateTo(1f, tween(460, easing = FastOutSlowInEasing))
        finish()
    }

    BoxWithConstraints(Modifier.fillMaxSize().drawBehind {
        drawRect(colors.background.copy(alpha = (1f - progress.value * 1.7f).coerceAtLeast(0f)))
    }) {
        val x = (maxWidth / 2 - HomeLogoStart - HomeLogoSize / 2) * direction
        val y = maxHeight / 2 - dockTop - HomeLogoSize / 2
        OndaraBrandMark(
            Modifier.align(Alignment.TopStart).padding(start = HomeLogoStart, top = dockTop).graphicsLayer {
                val remaining = 1f - progress.value
                translationX = x.toPx() * remaining
                translationY = y.toPx() * remaining
                scaleX = 1f + 1.6f * remaining
                scaleY = scaleX
            },
            size = HomeLogoSize,
            color = ink,
            animate = false,
        )
    }
}
