package app.ondara.tv.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.tvui.TvDialog
import app.ondara.core.tvui.TvDialogAction
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvInfoRow
import app.ondara.core.tvui.TvOptionRow
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Un teléfono emparejado tal como se lista (sin su secreto). */
@Immutable
data class TvPhoneRow(val id: String, val name: String, val pairedAtMs: Long, val connected: Boolean)

/** Datos de «Teléfonos conectados». Los da [app.ondara.tv.TvActivity]; sin ellos la sección no aparece. */
@Immutable
class TvConnectSettingsModel(val tvName: String, val phones: List<TvPhoneRow>, val onForget: (TvPhoneRow) -> Unit)

val LocalTvConnectSettings = staticCompositionLocalOf<TvConnectSettingsModel?> { null }

/** Sección de Ajustes con los teléfonos que pueden controlar este televisor. Un solo elemento de la lista. */
fun LazyListScope.connectedPhonesSection(memory: TvFocusMemory) {
    item(key = "connect") { ConnectedPhones(memory) }
}

@Composable
private fun ConnectedPhones(memory: TvFocusMemory) {
    val model = LocalTvConnectSettings.current ?: return
    var forgetting by remember { mutableStateOf<TvPhoneRow?>(null) }
    val colors = OndaraTheme.colors
    Column(Modifier.widthIn(max = 760.dp)) {
        Spacer(Modifier.height(28.dp))
        Text("Teléfonos conectados", style = TvTheme.type.title, color = colors.onBackground)
        Text(
            "En Ondara del teléfono, toca el icono de dispositivos y elige este televisor. La primera vez aparece un código aquí.",
            style = TvTheme.type.secondary,
            color = colors.onMuted,
        )
        Spacer(Modifier.height(10.dp))
        TvInfoRow("Nombre en la red", model.tvName)
        if (model.phones.isEmpty()) {
            Text(
                "Todavía no hay teléfonos emparejados.",
                Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                style = TvTheme.type.body,
                color = colors.onMuted,
            )
        }
        model.phones.forEach { phone ->
            TvOptionRow(
                title = phone.name,
                description = phone.describe(),
                trailing = "Olvidar",
                role = Role.Button,
                onClick = { forgetting = phone },
                modifier = Modifier.rememberFocus(memory, "phone-${phone.id}"),
            )
        }
    }
    forgetting?.let { phone ->
        TvDialog(
            title = "¿Olvidar «${phone.name}»?",
            body = "Ese teléfono ya no podrá controlar este televisor hasta que lo vuelvas a emparejar con un código nuevo.",
            actions = listOf(
                TvDialogAction("Olvidar") {
                    forgetting = null
                    model.onForget(phone)
                },
                TvDialogAction("Cancelar") { forgetting = null },
            ),
            onDismiss = { forgetting = null },
        )
    }
}

private fun TvPhoneRow.describe(): String {
    val date = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.forLanguageTag("es")).format(Date(pairedAtMs))
    return if (connected) "Conectado ahora · emparejado el $date" else "Emparejado el $date"
}
