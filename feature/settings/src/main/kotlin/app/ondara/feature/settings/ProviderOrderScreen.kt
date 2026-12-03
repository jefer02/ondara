package app.ondara.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.Nav

@Composable
fun ProviderOrderScreen(onNavigate: (Nav) -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    ProviderOrderContent(state.settings, { first -> vm.onEvent(SettingsEvent.Update { it.copy(youtubeFirst = first) }) }, onNavigate)
}

@Composable
internal fun ProviderOrderContent(settings: UserSettings, reorder: (Boolean) -> Unit, onNavigate: (Nav) -> Unit) {
    ScreenScaffold("Orden de proveedores", onBack = { onNavigate(Nav.Back) }) {
        item { SettingRow("Archivos locales", subtitle = "Las pistas de este dispositivo se abren directamente.") }
        item { SectionTitle("Prioridad de streaming") }
        item { Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen)) {
            ProviderOrder(
                order = if (settings.youtubeFirst) listOf("youtube", "server") else listOf("server", "youtube"),
                name = { if (it == "youtube") "YouTube Music" else "Servidor propio" },
                usable = { it == "youtube" || settings.extensionEndpoint.isNotBlank() },
                status = { if (it == "server" && settings.extensionEndpoint.isBlank()) "Sin configurar" else "Disponible" },
                onReorder = { reorder(it.first() == "youtube") },
                onTap = { if (it == "server") onNavigate(Nav.Servers) else reorder(true) },
            )
        } }
    }
}
