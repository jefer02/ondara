package app.ondara.core.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme

@Immutable
data class TvDialogAction(val label: String, val onClick: () -> Unit)

/**
 * Diálogo de TV: título, explicación y acciones en fila. El foco entra en la primera acción (la recomendada) y no
 * puede salir del diálogo; Atrás lo cierra con [onDismiss].
 */
@Composable
fun TvDialog(
    title: String,
    body: String,
    actions: List<TvDialogAction>,
    onDismiss: () -> Unit,
) {
    // La ventana del diálogo trae la densidad del sistema: se vuelve a dar la del lienzo de TV (ver TvTheme).
    val density = LocalDensity.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides density) { DialogBody(title, body, actions) }
    }
}

@Composable
private fun DialogBody(title: String, body: String, actions: List<TvDialogAction>) {
    val first = remember { FocusRequester() }
    Column(
        Modifier
            .widthIn(max = 800.dp)
            .semantics { paneTitle = title }
            .background(OndaraTheme.colors.surface, RoundedCornerShape(28.dp))
            .padding(36.dp),
    ) {
        Text(title, style = TvTheme.type.title, color = OndaraTheme.colors.onBackground)
        Spacer(Modifier.height(12.dp))
        Text(body, style = TvTheme.type.body, color = OndaraTheme.colors.onMuted)
        Spacer(Modifier.height(28.dp))
        // FlowRow: si las acciones no caben (textos largos u otro idioma) pasan a otra línea en vez de cortarse.
        FlowRow(
            Modifier.focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            actions.forEachIndexed { index, action ->
                TvButton(action.label, action.onClick, if (index == 0) Modifier.focusRequester(first) else Modifier)
            }
        }
    }
    FocusOnEnterEffect(first)
}
