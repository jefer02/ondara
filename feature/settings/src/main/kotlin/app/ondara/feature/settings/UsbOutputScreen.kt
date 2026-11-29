package app.ondara.feature.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.AudioEffectsController
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.BitPerfectState
import app.ondara.core.model.QualityBadge
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

internal data class UsbOutputUiState(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val dac: AudioOutputRoute? = null,
    val state: BitPerfectState = BitPerfectState.UNVERIFIABLE,
    val note: String? = null,
    val outputSampleRateHz: Int? = null,
    /** Efectos que el usuario tiene encendidos y que la ruta bit a bit desactiva. */
    val affected: List<String> = emptyList(),
)

internal sealed interface UsbOutputEvent {
    data class Toggle(val enabled: Boolean) : UsbOutputEvent
}

@HiltViewModel
internal class UsbOutputViewModel @Inject constructor(
    private val routes: AudioRouteMonitor,
    private val settings: SettingsRepository,
    effects: AudioEffectsController,
) : MviViewModel<UsbOutputUiState, UsbOutputEvent, Nothing>(UsbOutputUiState(supported = routes.bitPerfectSupported)) {
    init {
        viewModelScope.launch {
            combine(routes.usbDac, routes.bitPerfect, routes.bitPerfectNote, routes.outputSampleRateHz) { dac, state, note, rate ->
                UsbOutputUiState(routes.bitPerfectSupported, false, dac, state, note, rate)
            }.collect { next -> setState { next.copy(enabled = enabled, affected = affected) } }
        }
        viewModelScope.launch {
            combine(settings.settings, effects.state) { prefs, fx ->
                prefs.usbBitPerfect to buildList {
                    if (fx.enabled) add("Ecualizador")
                    if (prefs.normalizeVolume) add("Normalización de volumen")
                    if (fx.spatial.systemSpatializer) add("Espacialidad del sistema")
                    if (prefs.skipSilence) add("Saltar silencios")
                    if (prefs.crossfadeSeconds > 0) add("Crossfade")
                }
            }.collect { (enabled, affected) -> setState { copy(enabled = enabled, affected = affected) } }
        }
    }

    override fun onEvent(event: UsbOutputEvent) {
        when (event) {
            is UsbOutputEvent.Toggle -> viewModelScope.launch { settings.update { it.copy(usbBitPerfect = event.enabled) } }
        }
    }

    companion object {
        fun stateLabel(state: BitPerfectState): String = when (state) {
            BitPerfectState.BIT_PERFECT -> "Bit-perfect activo (confirmado por Android)"
            BitPerfectState.DIRECT -> "Salida directa, sin confirmación bit a bit"
            BitPerfectState.RESAMPLED -> "El sistema re-muestrea: no es bit-perfect"
            BitPerfectState.UNVERIFIABLE -> "No verificable"
        }

        fun capabilities(dac: AudioOutputRoute): String = listOfNotNull(
            dac.sampleRatesHz.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " kHz") { QualityBadge.formatKhz(it) },
            dac.bitDepths.takeIf { it.isNotEmpty() }?.joinToString(", ") { if (it < 0) "32 float" else "$it bits" },
            dac.channelCounts.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " canales"),
        ).joinToString(" · ").ifEmpty { "El sistema no declara sus capacidades" }
    }
}

/** Ajustes › Audio › Salida USB (v6, REF 9‑B): DAC conectado, capacidades y ruta bit a bit oficial de Android 14. */
@Composable
fun UsbOutputScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier) {
    val vm: UsbOutputViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val spacing = OndaraTheme.spacing
    val text = Modifier.padding(horizontal = spacing.screen, vertical = spacing.xs)
    ScreenScaffold("Salida USB", modifier = modifier, onBack = { onNavigate(Nav.Back) }) {
        item(key = "dac") {
            val dac = state.dac
            SettingRow(
                dac?.let { listOfNotNull(it.manufacturer, it.name).distinct().joinToString(" ") } ?: "Ningún DAC USB conectado",
                subtitle = dac?.let(UsbOutputViewModel::capabilities) ?: "Conecta un DAC o un adaptador USB‑C con DAC",
                icon = OndaraIcons.Equalizer,
            )
        }
        item(key = "switch") {
            SettingRow(
                "Bit-perfect (DAC USB)",
                subtitle = if (state.supported) "Envía la pista al DAC sin mezclar ni re-muestrear" else "Tu versión de Android no permite bit-perfect oficial",
                icon = OndaraIcons.Note,
            ) { OndaraSwitch(state.enabled, { vm.onEvent(UsbOutputEvent.Toggle(it)) }, enabled = state.supported) }
        }
        if (state.supported && state.enabled) item(key = "state") {
            SettingRow(
                UsbOutputViewModel.stateLabel(state.state),
                subtitle = state.note ?: state.outputSampleRateHz?.let { "Mezclador a ${QualityBadge.formatKhz(it)} kHz" },
            )
        }
        item(key = "explain-title") { SectionTitle("Qué cambia") }
        item(key = "explain") {
            Text(
                "Con bit-perfect, Android entrega las muestras al DAC tal cual (Android 14 o superior, si el DAC lo admite " +
                    "con el formato de la pista). Para no alterarlas se desactivan el ecualizador, la normalización de " +
                    "volumen, la velocidad, la espacialidad, saltar silencios y el crossfade, y el volumen lo controla el DAC. " +
                    "Al cambiar a una pista con otra frecuencia hay un corte breve mientras se reconfigura la salida.",
                modifier = text, style = OndaraTheme.type.body, color = OndaraTheme.colors.onMuted,
            )
        }
        if (state.affected.isNotEmpty()) item(key = "affected") {
            Text("Ahora tienes encendido: ${state.affected.joinToString(", ")}.", modifier = text,
                style = OndaraTheme.type.body, color = OndaraTheme.colors.onMuted)
        }
    }
}
