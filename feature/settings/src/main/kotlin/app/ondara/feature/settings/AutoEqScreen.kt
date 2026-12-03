package app.ondara.feature.settings

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.Nav

@Composable
fun AutoEqScreen(onNavigate: (Nav) -> Unit, vm: AudioEffectsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    CollectEffects(vm.effects) { effect -> if (effect is AudioEffectsEffect.Message) snackbar?.show(effect.text) }
    AutoEqContent(state, vm::onEvent, onNavigate)
}

@Composable
internal fun AutoEqContent(state: AudioEffectsUiState, event: (AudioEffectsEvent) -> Unit, onNavigate: (Nav) -> Unit) {
    ScreenScaffold("AutoEQ", onBack = { onNavigate(Nav.Back) }) {
        item { OutputCard {
            Text(state.effects.output.name, style = OndaraTheme.type.caption)
            Text(state.effects.profile.name, style = OndaraTheme.type.title)
            Text("Mediciones de AutoEq · Jaakko Pasanen (MIT)", style = OndaraTheme.type.caption)
            OndaraTextField(state.autoEqQuery, { event(AudioEffectsEvent.AutoEqQuery(it)) },
                placeholder = "Modelo de auriculares", leading = OndaraIcons.Search)
        } }
        if (state.autoEqBusy) item { SettingRow("Cargando…") }
        else if (state.autoEqQuery.trim().length >= 2 && state.autoEqResults.isEmpty()) item { SettingRow("Sin resultados") }
        items(state.autoEqResults, key = { it.path }) { entry ->
            SettingRow(entry.model, subtitle = entry.source, onClick = { event(AudioEffectsEvent.AutoEqApply(entry)) })
        }
    }
}
