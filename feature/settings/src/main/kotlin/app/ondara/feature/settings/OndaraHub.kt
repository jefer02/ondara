package app.ondara.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.PerformanceMode
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.Nav

@Composable
fun OndaraHub(onNavigate: (Nav) -> Unit, viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    OndaraHubContent(state.settings, onNavigate) { update -> viewModel.onEvent(SettingsEvent.Update(update)) }
}

private enum class HubSheet { PERFORMANCE, WIFI, MOBILE }

@Composable
internal fun OndaraHubContent(settings: UserSettings, onNavigate: (Nav) -> Unit, update: ((UserSettings) -> UserSettings) -> Unit) {
    var sheet by rememberSaveable { mutableStateOf<HubSheet?>(null) }
    val modes = listOf(PerformanceMode.AUTO to "Automático", PerformanceMode.LITE to "Siempre activo", PerformanceMode.FULL to "Desactivado")
    ScreenScaffold("Audio y ajustes rápidos", onBack = { onNavigate(Nav.Back) }, actions = {
        AvatarButton(onClick = { onNavigate(Nav.Account) })
    }) {
        section("Laboratorio de audio")
        item { SettingRow("Ecualizador y efectos", icon = OndaraIcons.Wave, onClick = { onNavigate(Nav.AudioEffects) }) }
        item { SettingRow("Velocidad", icon = OndaraIcons.Speed, onClick = { onNavigate(Nav.AudioLabSpeed) }) }
        item { SettingRow("Motor de audio", onClick = { onNavigate(Nav.AudioEngine) }) }
        section("Ajustes rápidos")
        item { SettingRow("Tema", onClick = { onNavigate(Nav.Themes) }) }
        item { SettingRow("Modo ligero", subtitle = modes.first { it.first == PerformanceMode.from(settings.performanceMode) }.second,
            onClick = { sheet = HubSheet.PERFORMANCE }) }
        item { SettingRow("Desactivar desenfoque") {
            OndaraSwitch(settings.blurDisabled, { value -> update { it.copy(blurDisabled = value) } })
        } }
        item { SettingRow("Calidad con Wi-Fi", subtitle = qualityLabel(settings.streamQuality), onClick = { sheet = HubSheet.WIFI }) }
        item { SettingRow("Calidad con datos", subtitle = qualityLabel(settings.streamQualityMobile), onClick = { sheet = HubSheet.MOBILE }) }
    }
    sheet?.let { target ->
        val title = when (target) {
            HubSheet.PERFORMANCE -> "Modo ligero"
            HubSheet.WIFI -> "Calidad con Wi-Fi"
            HubSheet.MOBILE -> "Calidad con datos"
        }
        OndaraSheet({ sheet = null }, title = title) {
            if (target == HubSheet.PERFORMANCE) {
                modes.forEach { (mode, label) ->
                    SettingRow(label, icon = OndaraIcons.Check.takeIf { mode == PerformanceMode.from(settings.performanceMode) }, onClick = {
                        update { it.copy(performanceMode = mode.name) }
                        sheet = null
                    })
                }
            } else {
                val wifi = target == HubSheet.WIFI
                val current = if (wifi) settings.streamQuality else settings.streamQualityMobile
                SettingsViewModel.QUALITIES.forEach { (quality, label, details) ->
                    SettingRow(label, subtitle = details, icon = OndaraIcons.Check.takeIf { quality == current }, onClick = {
                        update { if (wifi) it.copy(streamQuality = quality) else it.copy(streamQualityMobile = quality) }
                        sheet = null
                    })
                }
            }
        }
    }
}
