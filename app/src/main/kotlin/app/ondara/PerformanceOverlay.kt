package app.ondara

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.labelEs

/** El dibujo lee las muestras sin invalidar ni la composición ni la medición del árbol. */
@Composable
internal fun PerformanceOverlay(governor: AppPerformanceGovernor) {
    val status = governor.status.collectAsStateWithLifecycle()
    val measurer = rememberTextMeasurer()
    val style = OndaraTheme.type.caption.copy(color = OndaraTheme.colors.onBackground)
    val background = OndaraTheme.colors.background
    val inset = OndaraTheme.spacing.xs
    Spacer(Modifier.fillMaxSize().statusBarsPadding().padding(OndaraTheme.spacing.sm).drawWithCache {
        val sample = status.value
        val percent = governor.overlayJank.intValue
        val text = measurer.measure("${governor.fps.intValue} FPS · $percent % lentos · ${sample.tier.labelEs}", style)
        val pad = inset.toPx()
        val width = text.size.width + 2 * pad
        val origin = Offset(size.width - width, 0f)
        val bounds = Size(width, text.size.height + 2 * pad)
        onDrawBehind {
            drawRect(background, origin, bounds)
            drawText(text, topLeft = origin + Offset(pad, pad))
        }
    })
}
