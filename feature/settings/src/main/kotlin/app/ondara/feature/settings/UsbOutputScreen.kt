package app.ondara.feature.settings

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.OndaraValueSlider
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.AudioEffectsController
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.UsbAccessStatus
import app.ondara.core.domain.UsbDirectState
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
    val directEnabled: Boolean = false,
    val dac: AudioOutputRoute? = null,
    val state: BitPerfectState = BitPerfectState.UNVERIFIABLE,
    val note: String? = null,
    val outputSampleRateHz: Int? = null,
    /** Efectos que el usuario tiene encendidos y que la ruta bit a bit desactiva. */
    val affected: List<String> = emptyList(),
)

internal sealed interface UsbOutputEvent {
    data class Toggle(val enabled: Boolean) : UsbOutputEvent
    data class ToggleDirect(val enabled: Boolean) : UsbOutputEvent
    data class Volume(val value: Float) : UsbOutputEvent
    data class Mute(val value: Boolean) : UsbOutputEvent
    data class RequestUsbAccess(val routeId: Int) : UsbOutputEvent
}

@HiltViewModel
internal class UsbOutputViewModel @Inject constructor(
    private val routes: AudioRouteMonitor,
    private val settings: SettingsRepository,
    effects: AudioEffectsController,
) : MviViewModel<UsbOutputUiState, UsbOutputEvent, Nothing>(UsbOutputUiState(supported = routes.bitPerfectSupported)) {
    val usbAccess = routes.usbAccess
    val usbDirect = routes.usbDirect

    init {
        viewModelScope.launch {
            combine(routes.usbDac, routes.bitPerfect, routes.bitPerfectNote, routes.outputSampleRateHz) { dac, state, note, rate ->
                UsbOutputUiState(supported = routes.bitPerfectSupported, dac = dac, state = state, note = note, outputSampleRateHz = rate)
            }.collect { next -> setState { next.copy(enabled = enabled, directEnabled = directEnabled, affected = affected) } }
        }
        viewModelScope.launch {
            combine(settings.settings, effects.state) { prefs, fx ->
                Triple(prefs.usbBitPerfect, prefs.usbDirect, buildList {
                    if (fx.enabled) add("Ecualizador")
                    if (prefs.normalizeVolume) add("Normalización de volumen")
                    if (fx.spatial.systemSpatializer) add("Espacialidad del sistema")
                    if (prefs.skipSilence) add("Saltar silencios")
                    if (prefs.crossfadeSeconds > 0) add("Crossfade")
                })
            }.collect { (enabled, directEnabled, affected) -> setState { copy(enabled = enabled, directEnabled = directEnabled, affected = affected) } }
        }
    }

    override fun onEvent(event: UsbOutputEvent) {
        when (event) {
            is UsbOutputEvent.Toggle -> viewModelScope.launch { settings.update { it.copy(usbBitPerfect = event.enabled) } }
            is UsbOutputEvent.ToggleDirect -> viewModelScope.launch { settings.update { it.copy(usbDirect = event.enabled) } }
            is UsbOutputEvent.Volume -> routes.setUsbDirectVolume(event.value)
            is UsbOutputEvent.Mute -> routes.setUsbDirectMute(event.value)
            is UsbOutputEvent.RequestUsbAccess -> routes.requestUsbAccess(event.routeId)
        }
    }

    companion object {
        fun stateLabel(state: BitPerfectState): String = when (state) {
            BitPerfectState.USB_DIRECT_BIT_PERFECT -> "Bit a bit (controlador propio)"
            BitPerfectState.BIT_PERFECT -> "Bit-perfect activo (confirmado por Android)"
            BitPerfectState.DIRECT -> "Salida directa, sin confirmación bit a bit"
            BitPerfectState.RESAMPLED -> "El sistema re-muestrea: no es bit-perfect"
            BitPerfectState.UNVERIFIABLE -> "No verificable"
        }

        fun capabilities(dac: AudioOutputRoute): String = listOfNotNull(
            dac.sampleRatesHz.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " kHz") { QualityBadge.formatKhz(it) },
            dac.bitDepths.takeIf { it.isNotEmpty() }?.joinToString(", ") { if (it < 0) "32 float" else "$it bits" },
            dac.channelCounts.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = " canales"),
        ).joinToString(" · ").let { if (it.isEmpty()) "Android no declara sus capacidades" else "Android · $it" }
    }
}

internal const val DIRECT_USB_TITLE = "Controlador USB propio (experimental)"
internal const val DIRECT_USB_EXPLANATION =
    "Mientras Ondara usa el DAC, Android, otras apps, llamadas y notificaciones no sonarán por él. " +
        "Usa el volumen del DAC o el control de Ondara cuando esté disponible. El PCM sale al 100 %."

/** Ajustes › Audio › Salida USB. */
@Composable
fun UsbOutputScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier) {
    val vm: UsbOutputViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val usbAccess by vm.usbAccess.collectAsStateWithLifecycle()
    val direct by vm.usbDirect.collectAsStateWithLifecycle()
    val debuggable = LocalContext.current.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val dac = state.dac
    val spacing = OndaraTheme.spacing
    val text = Modifier.padding(horizontal = spacing.screen, vertical = spacing.xs)
    ScreenScaffold("Salida USB", modifier = modifier, onBack = { onNavigate(Nav.Back) }) {
        item(key = "dac") {
            SettingRow(
                dac?.let { listOfNotNull(it.manufacturer, it.name).distinct().joinToString(" ") } ?: "Ningún DAC USB conectado",
                subtitle = dac?.let(UsbOutputViewModel::capabilities) ?: "Conecta un DAC o un adaptador USB‑C con DAC",
                icon = OndaraIcons.Equalizer,
            )
        }
        if (dac != null && usbAccess.routeId == dac.id) item(key = "usb-access") {
            if (usbAccess.status == UsbAccessStatus.CAN_REQUEST) {
                SettingRow(
                    "Permitir acceso USB",
                    subtitle = USB_ACCESS_EXPLANATION,
                    onClick = { vm.onEvent(UsbOutputEvent.RequestUsbAccess(dac.id)) },
                )
            } else {
                SettingRow("Acceso USB", subtitle = usbAccess.description())
            }
        }
        item(key = "switch") {
            SettingRow(
                "Salida bit a bit (DAC USB)",
                subtitle = if (state.supported) {
                    "Solicita la salida sin mezclar ni re-muestrear cuando el sistema admite el formato de la pista"
                } else {
                    "Disponible desde Android 14 en dispositivos compatibles"
                },
                icon = OndaraIcons.Note,
            ) { OndaraSwitch(state.enabled, { vm.onEvent(UsbOutputEvent.Toggle(it)) }, enabled = state.supported) }
        }
        item(key = "direct-switch") {
            SettingRow(DIRECT_USB_TITLE, subtitle = DIRECT_USB_EXPLANATION, icon = OndaraIcons.Equalizer) {
                OndaraSwitch(state.directEnabled, { vm.onEvent(UsbOutputEvent.ToggleDirect(it)) })
            }
        }
        if (state.directEnabled) item(key = "direct-state") {
            UsbDirectDetails(direct, usbAccess.status, debuggable, vm::onEvent)
        }
        if (state.supported && state.enabled && !direct.claimed) item(key = "state") {
            SettingRow(
                UsbOutputViewModel.stateLabel(state.state),
                subtitle = state.note ?: state.outputSampleRateHz?.let { "Mezclador a ${QualityBadge.formatKhz(it)} kHz" },
            )
        }
        item(key = "explain-title") { SectionTitle("Qué cambia") }
        item(key = "explain") {
            Text(
                "Las rutas bit a bit y USB directa desactivan el ecualizador, la normalización de volumen, la velocidad, " +
                    "la espacialidad, saltar silencios y el crossfade. El controlador propio convierte PCM flotante " +
                    "a entero con dither. Al cambiar de frecuencia puede haber un corte breve.",
                modifier = text, style = OndaraTheme.type.body, color = OndaraTheme.colors.onMuted,
            )
        }
        if (state.affected.isNotEmpty()) item(key = "affected") {
            Text("Ahora tienes encendido: ${state.affected.joinToString(", ")}.", modifier = text,
                style = OndaraTheme.type.body, color = OndaraTheme.colors.onMuted)
        }
    }
}

@Composable
private fun UsbDirectDetails(
    state: UsbDirectState,
    access: UsbAccessStatus,
    debuggable: Boolean,
    onEvent: (UsbOutputEvent) -> Unit,
) {
    val title = state.formatLabel ?: when {
        state.failure != null -> "Salida de Android"
        state.claimed -> "DAC reservado por Ondara"
        access == UsbAccessStatus.GRANTED -> "Se configurará al reproducir"
        else -> "Conecta y autoriza el DAC"
    }
    val label = state.formatLabel?.let {
        if (state.bitPerfect) "Bit a bit (controlador propio)" else "Directo al DAC"
    }
    SettingRow(title, subtitle = state.failure ?: label)
    if (state.claimed) {
        val volume = state.volume
        if (volume == null) {
            SettingRow("Volumen digital al 100 %", subtitle = "El DAC no ofrece un control de volumen USB utilizable. Ajusta el volumen en el equipo.")
        } else {
            SettingRow("Volumen del DAC", subtitle = "${(volume * 100).toInt()} % del rango del DAC")
            OndaraValueSlider(
                volume, { onEvent(UsbOutputEvent.Volume(it)) }, 0f..1f,
                Modifier.padding(horizontal = OndaraTheme.spacing.screen), description = "Volumen del DAC",
            )
        }
        state.muted?.let { muted ->
            SettingRow("Silenciar DAC") { OndaraSwitch(muted, { onEvent(UsbOutputEvent.Mute(it)) }) }
        }
    }
    if (debuggable && (state.claimed || state.failure != null)) {
        SettingRow("Diagnóstico USB", subtitle = "Underruns: ${state.underruns} · Errores URB: ${state.errors}")
    }
}
