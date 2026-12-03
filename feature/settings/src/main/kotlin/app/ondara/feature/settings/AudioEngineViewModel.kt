package app.ondara.feature.settings

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.engine.AudioEngineSettings
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.ui.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@ConsistentCopyVisibility
data class AudioEngineUiState internal constructor(
    internal val signal: SignalPathUi = SignalPathUi(),
    internal val outputs: List<EngineOutput> = emptyList(),
    internal val selected: EngineOutput? = null,
    internal val config: OutputConfig? = null,
    internal val advanced: Boolean = false,
)

internal data class EngineOutput(
    val key: OutputKey,
    val name: String,
    val connected: Boolean = false,
    val active: Boolean = false,
    val rates: List<Int> = emptyList(),
    val hardwareVolume: Boolean = false,
    val editable: Boolean = true,
) {
    val label get() = when {
        connected && active -> "$name · conectado, activo"
        connected -> "$name · conectado"
        active -> "$name · activo"
        else -> name
    }
}

sealed interface AudioEngineEvent {
    data class Select(val key: OutputKey) : AudioEngineEvent
    data class Update(val key: OutputKey, val transform: (OutputConfig) -> OutputConfig) : AudioEngineEvent
    data class Reset(val key: OutputKey) : AudioEngineEvent
    data object ToggleAdvanced : AudioEngineEvent
}

@HiltViewModel
class AudioEngineViewModel @Inject constructor(
    @ApplicationContext context: Context,
    private val settings: AudioEngineSettings,
    routes: AudioRouteMonitor,
) : MviViewModel<AudioEngineUiState, AudioEngineEvent, Nothing>(AudioEngineUiState()) {
    private val usbManager = context.getSystemService(UsbManager::class.java)
    private var selectedKey: OutputKey? = null
    private val seenDevices = mutableSetOf<OutputKey>()

    init {
        viewModelScope.launch {
            combine(routes.route, routes.signalPath, routes.routeDecision, routes.usbDirect) { route, path, decision, usb ->
                signalPathUi(path, decision, usb.onRoute(route))
            }.distinctUntilChanged().collect { signal -> setState { copy(signal = signal) } }
        }
        viewModelScope.launch {
            val dac = combine(routes.usbDac, routes.route) { usb, active ->
                usb ?: active?.takeIf { it.kind == AudioRouteKind.USB_DAC }
            }.distinctUntilChanged().combine(routes.usbAccess) { usb, access ->
                usb to access.status
            }.distinctUntilChanged().map { (usb, _) ->
                usb to usb?.let { withContext(Dispatchers.IO) { usbManager?.connectedKey(it) } }
            }
            val hardware = routes.usbDirect.map { it.volumeRange != null }.distinctUntilChanged()
            combine(routes.route, dac, hardware, settings.configs, settings.dacVolumes) { active, (usb, connected), volume, configs, volumes ->
                connected?.let(seenDevices::add)
                if (active?.kind == AudioRouteKind.BLUETOOTH) seenDevices.add(OutputKey(OutputKind.BLUETOOTH, active.name))
                engineOutputs(active, usb, connected, volume, configs.keys + volumes.keys + seenDevices)
            }.collect { outputs ->
                val selected = outputs.firstOrNull { it.key == selectedKey } ?: outputs.firstOrNull()
                setState {
                    copy(outputs = outputs, selected = selected, config = selected?.takeIf { it.editable }?.let { settings.configFor(it.key) },
                        advanced = advanced && this.selected?.key == selected?.key)
                }
            }
        }
    }

    override fun onEvent(event: AudioEngineEvent) {
        when (event) {
            is AudioEngineEvent.Select -> {
                val output = state.value.outputs.firstOrNull { it.key == event.key } ?: return
                selectedKey = output.key
                setState { copy(selected = output, config = output.takeIf { it.editable }?.let { settings.configFor(it.key) },
                    advanced = advanced && selected?.key == output.key) }
            }
            is AudioEngineEvent.Update, is AudioEngineEvent.Reset -> applyEngineEdit(settings, event)
            AudioEngineEvent.ToggleAdvanced -> setState { copy(advanced = !advanced) }
        }
    }
}

internal fun applyEngineEdit(settings: AudioEngineSettings, event: AudioEngineEvent) {
    when (event) {
        is AudioEngineEvent.Update -> settings.update(event.key, event.transform)
        is AudioEngineEvent.Reset -> settings.update(event.key) { OutputConfig.defaultFor(event.key.kind) }
        else -> Unit
    }
}

internal fun UsbDirectState.onRoute(route: AudioOutputRoute?) =
    if (route?.kind == AudioRouteKind.USB_DAC) this else UsbDirectState()

/** Ordena primero la salida activa y reúne las claves USB persistidas. O(n) tiempo y espacio. */
internal fun engineOutputs(
    active: AudioOutputRoute?,
    dac: AudioOutputRoute?,
    connectedKey: OutputKey?,
    volume: Boolean,
    knownKeys: Set<OutputKey>,
): List<EngineOutput> {
    val usbKey = connectedKey ?: OutputKey(OutputKind.USB_DAC).takeIf { dac != null }
    val activeKind = active?.kind?.outputKind()
    val activeKey = when (activeKind) {
        OutputKind.USB_DAC -> usbKey
        OutputKind.BLUETOOTH -> OutputKey(activeKind, requireNotNull(active).name)
        null -> null
        else -> OutputKey(activeKind)
    }
    val keys = linkedSetOf<OutputKey>()
    activeKey?.let(keys::add)
    usbKey?.let(keys::add)
    keys.addAll(knownKeys.filter { it.kind == OutputKind.USB_DAC || it.kind == OutputKind.BLUETOOTH })
    keys.add(OutputKey(OutputKind.SPEAKER))
    keys.add(OutputKey(OutputKind.WIRED))
    if (keys.none { it.kind == OutputKind.BLUETOOTH }) keys.add(OutputKey(OutputKind.BLUETOOTH))
    return keys.map { key ->
        val connected = key == usbKey
        val route = if (connected) dac else active?.takeIf { key == activeKey }
        val kind = key.kind.title()
        val name = route?.name ?: key.id
        EngineOutput(key, if (name.isBlank() || name == kind) kind else "$kind · $name",
            connected = connected, active = key == activeKey, rates = route?.sampleRatesHz.orEmpty(),
            hardwareVolume = key == connectedKey && key == activeKey && volume,
            editable = key.editable(activeKey))
    }
}

/** Un DAC sin identificar (sin permiso) o un Bluetooth genérico no tienen configuración propia. O(1). */
private fun OutputKey.editable(activeKey: OutputKey?) = when (kind) {
    OutputKind.USB_DAC -> id.isNotEmpty()
    OutputKind.BLUETOOTH -> id.isNotEmpty() || this == activeKey
    else -> true
}

/** Resuelve el mismo VID/PID/serie que usa el controlador. O(d × i × e) para dispositivos, interfaces y endpoints. */
private fun UsbManager.connectedKey(route: AudioOutputRoute): OutputKey? {
    val devices = deviceList.values.filter(UsbDevice::hasUsbAudioOutput)
    val named = devices.filter { it.productName?.trim().equals(route.name.trim(), ignoreCase = true) }
    val device = if (route.id < 0) devices.singleOrNull { it.deviceId == -route.id }
        else named.ifEmpty { devices }.singleOrNull()
    // Sin permiso la serie puede estar oculta y la clave podría cambiar al abrir el DAC.
    if (device == null || !hasPermission(device)) return null
    return OutputKey.usb(device.vendorId, device.productId, runCatching { device.serialNumber }.getOrNull())
}

private fun UsbDevice.hasUsbAudioOutput() = (0 until interfaceCount).any { index ->
    val audio = getInterface(index)
    audio.interfaceClass == UsbConstants.USB_CLASS_AUDIO && audio.interfaceSubclass == 2 &&
        (0 until audio.endpointCount).any { endpoint ->
            val pipe = audio.getEndpoint(endpoint)
            pipe.direction == UsbConstants.USB_DIR_OUT && pipe.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                (pipe.attributes and 0x30) != 0x10
        }
}
