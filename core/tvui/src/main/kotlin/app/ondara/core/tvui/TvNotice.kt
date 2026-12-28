package app.ondara.core.tvui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.delay

/** Avisos breves ("No se pudo cargar…"): uno a la vez, 4 s, sin robar el foco. */
@Stable
class TvNoticeState {
    var message by mutableStateOf<String?>(null)
        private set
    private var serial by mutableIntStateOf(0)

    fun show(text: String) {
        message = text
        serial++
    }

    internal val id: Int get() = serial

    internal fun clear() {
        message = null
    }
}

@Composable
fun rememberTvNoticeState() = remember { TvNoticeState() }

@Composable
fun TvNoticeHost(state: TvNoticeState, modifier: Modifier = Modifier) {
    val text = state.message
    // El texto se conserva durante la animación de salida.
    var shown by remember { mutableStateOf("") }
    if (text != null) shown = text
    LaunchedEffect(state.id) {
        if (text != null) {
            delay(NOTICE_MS)
            state.clear()
        }
    }
    val ms = TvTheme.effects.screenMs
    Box(modifier.fillMaxSize().padding(bottom = TvSpacing.safeVertical + 8.dp), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = text != null,
            enter = fadeIn(tween(ms)) + slideInVertically(tween(ms)) { it / 2 },
            exit = fadeOut(tween(ms)) + slideOutVertically(tween(ms)) { it / 2 },
        ) {
            Text(
                shown,
                style = TvTheme.type.body,
                color = OndaraTheme.colors.onBackground,
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .background(OndaraTheme.colors.surfaceHigh, RoundedCornerShape(50))
                    .padding(horizontal = 28.dp, vertical = 14.dp),
            )
        }
    }
}

private const val NOTICE_MS = 4_000L
