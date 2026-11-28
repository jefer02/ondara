package app.ondara.core.designsystem.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.delay

/** Mensaje breve con acción opcional ("Deshacer"). [id] distingue dos mensajes iguales seguidos. */
data class SnackbarMessage(val text: String, val action: String? = null, val onAction: (() -> Unit)? = null, val id: Long = System.nanoTime())

/** Estado del snackbar de Ondara: un único mensaje visible; uno nuevo reemplaza al anterior. */
@Stable
class OndaraSnackbarState {
    var current by mutableStateOf<SnackbarMessage?>(null)
        private set

    fun show(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
        current = SnackbarMessage(text, action, onAction)
    }

    fun dismiss(message: SnackbarMessage? = current) {
        if (current?.id == message?.id) current = null
    }

    /** Ejecuta la acción del mensaje visible (una sola vez) y lo cierra. */
    fun performAction() {
        val message = current ?: return
        current = null
        message.onAction?.invoke()
    }
}

/** `null` fuera del árbol de la app (previews y pruebas): las llamadas simplemente no muestran nada. */
val LocalSnackbar = staticCompositionLocalOf<OndaraSnackbarState?> { null }

private const val SNACKBAR_MS = 4_000L

/** Píldora de vidrio inferior con texto y acción en color de acento; se cierra sola a los 4 s. */
@Composable
fun OndaraSnackbarHost(state: OndaraSnackbarState, modifier: Modifier = Modifier) {
    val message = state.current
    LaunchedEffect(message?.id) {
        if (message != null) {
            delay(SNACKBAR_MS)
            state.dismiss(message)
        }
    }
    // Se recuerda el último mensaje para que la salida se anime con su texto.
    var shown by remember { mutableStateOf(message) }
    if (message != null) shown = message
    AnimatedVisibility(
        message != null,
        modifier,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
        val last = shown ?: return@AnimatedVisibility
        GlassSurface(
            Modifier.padding(horizontal = OndaraTheme.spacing.md).widthIn(max = 560.dp).fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite },
            shape = OndaraTheme.shapes.medium,
        ) {
            Row(Modifier.padding(start = OndaraTheme.spacing.lg, end = OndaraTheme.spacing.xs), verticalAlignment = Alignment.CenterVertically) {
                Text(last.text, Modifier.weight(1f).padding(vertical = OndaraTheme.spacing.md), style = OndaraTheme.type.body, maxLines = 2)
                if (last.action != null) {
                    Text(
                        last.action,
                        Modifier.pressable(onClick = state::performAction).padding(OndaraTheme.spacing.md),
                        style = OndaraTheme.type.bodyStrong,
                        color = OndaraTheme.colors.accent,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
