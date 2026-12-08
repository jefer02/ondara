// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · settings/CrossmixSettingsScreen.kt
package app.ondara.feature.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.Nav
import kotlin.math.roundToInt

@Composable
fun CrossmixSettingsScreen(onNavigate: (Nav) -> Unit, vm: SettingsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    CrossmixContent(state.settings, { change -> vm.onEvent(SettingsEvent.Update(change)) }, onNavigate)
}

@Composable
internal fun CrossmixContent(settings: UserSettings, update: ((UserSettings) -> UserSettings) -> Unit, onNavigate: (Nav) -> Unit) {
    val seconds = settings.crossfadeSeconds
    val mode = when {
        settings.autoMix || seconds == 0 -> CrossmixMode.OFF
        settings.transitionStyle == "auto" -> CrossmixMode.AUTO_CROSSFADE
        settings.transitionStyle == "crossmix" -> CrossmixMode.CROSSMIX
        else -> CrossmixMode.MANUAL_CROSSFADE
    }
    ScreenScaffold("Transiciones", onBack = { onNavigate(Nav.Back) }) {
        item {
            SettingRow("Auto Mix", subtitle = "Ajusta el cruce al pulso y a la duración de las canciones", trailing = {
                OndaraSwitch(settings.autoMix, { enabled -> update { it.copy(autoMix = enabled) } })
            })
        }
        item { SettingRow("Sin fundido", subtitle = if (!settings.autoMix && seconds == 0) "Activo · reproducción sin pausas" else "Reproducción sin pausas",
            onClick = { update { it.copy(autoMix = false, crossfadeSeconds = 0) } }) }
        item {
            TransitionModeGrid(mode, Modifier.padding(horizontal = OndaraTheme.spacing.screen)) { card, opened ->
                val auto = card == CrossmixMode.AUTO_CROSSFADE
                val crossmix = card == CrossmixMode.CROSSMIX
                val title = if (auto) "Automático" else if (crossmix) "CrossMix" else "Manual"
                val range = if (crossmix) 8f..12f else 1f..12f
                TransitionModeCard(title, mode == card, opened, onSelect = {
                    update { it.copy(autoMix = false, crossfadeSeconds = if (auto) 5 else if (crossmix) 12 else 5,
                        transitionStyle = if (auto) "auto" else if (crossmix) "crossmix" else "manual") }
                }, picture = {
                    TransitionPicture(if (auto) TransitionStyle.Auto else if (crossmix) TransitionStyle.CrossMix else TransitionStyle.Manual,
                        if (mode == card) 0.22f + seconds / 24f else 0.45f, mode == card)
                }) {
                    Text("Solapamiento · $seconds s", style = OndaraTheme.type.caption)
                    if (!auto) OndaraValueSlider(seconds.toFloat().coerceIn(range), { value -> update { it.copy(autoMix = false, crossfadeSeconds = value.roundToInt()) } },
                        range, steps = (range.endInclusive - range.start).toInt(), description = "Duración del fundido")
                }
            }
        }
    }
}
