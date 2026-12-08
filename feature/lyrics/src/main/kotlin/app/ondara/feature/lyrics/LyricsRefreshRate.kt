package app.ondara.feature.lyrics

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

/** Solicita un modo de la resolución actual solo mientras se muestra el karaoke. */
@Composable
internal fun LyricsRefreshRate(targetHz: Int) {
    val window = LocalActivity.current?.window
    val display = LocalView.current.display
    DisposableEffect(window, display, targetHz) {
        if (window == null || display == null) return@DisposableEffect onDispose {}
        val current = display.mode
        val modes = display.supportedModes.filter {
            it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight
        }
        val mode = modes.filter { it.refreshRate <= targetHz + .5f }.maxByOrNull { it.refreshRate }
            ?: modes.minByOrNull { it.refreshRate }
            ?: return@DisposableEffect onDispose {}
        val previous = window.attributes.preferredDisplayModeId
        window.attributes = window.attributes.apply { preferredDisplayModeId = mode.modeId }
        onDispose {
            if (window.attributes.preferredDisplayModeId == mode.modeId) {
                window.attributes = window.attributes.apply { preferredDisplayModeId = previous }
            }
        }
    }
}
