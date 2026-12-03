package app.ondara.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.*
import app.ondara.core.ui.Nav

@Composable
fun ProviderOrderScreen(onNavigate: (Nav) -> Unit, vm: SettingsViewModel = hiltViewModel(), servers: ServersViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val catalogs by servers.state.collectAsStateWithLifecycle()
    ProviderOrderContent(state.settings, catalogs.servers, { order -> vm.onEvent(SettingsEvent.Update { it.copy(audioProviderOrder = order) }) }, onNavigate)
}

@Composable
internal fun ProviderOrderContent(settings: UserSettings, servers: List<ServerConfig>, reorder: (List<String>) -> Unit, onNavigate: (Nav) -> Unit) {
    val catalogs = servers.filter { it.kind != ServerKind.ADDON }.associateBy { it.providerId }
    val order = settings.orderedProviders(listOf("local", "extension", "youtube") + catalogs.keys)
    ScreenScaffold("Orden de proveedores", onBack = { onNavigate(Nav.Back) }) {
        item { SettingRow("Preferencia de fuente", subtitle = "Arrastra las filas. Los archivos y las pistas de un servidor conservan su origen.") }
        item { Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen)) {
            ProviderOrder(
                order = order,
                name = { when (it) {
                    "youtube" -> "YouTube Music"
                    "extension" -> "Servidor de extensión"
                    "local" -> "Archivos locales"
                    else -> catalogs.getValue(it).name
                } },
                usable = { when (it) {
                    "extension" -> settings.extensionEndpoint.isNotBlank()
                    else -> catalogs[it]?.enabled ?: true
                } },
                status = { when (it) {
                    "extension" -> if (settings.extensionEndpoint.isBlank()) "Sin configurar" else "Streaming"
                    "local" -> "En este dispositivo"
                    "youtube" -> "Streaming"
                    else -> if (catalogs.getValue(it).enabled) "Biblioteca propia" else "Desactivado"
                } },
                onReorder = reorder,
                onTap = { id -> reorder(listOf(id) + order.filterNot { it == id }) },
            )
        } }
        item { SettingRow("Configurar servidores personales", onClick = { onNavigate(Nav.Servers) }) }
    }
}
