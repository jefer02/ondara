package app.ondara.feature.settings

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraValueSlider
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Surface
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.audio.engine.BluetoothOptions
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.domain.audio.engine.PreampConfig
import app.ondara.core.ui.Nav

@Composable
fun AudioEngineScreen(onNavigate: (Nav) -> Unit, viewModel: AudioEngineViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    AudioEngineContent(state, viewModel::onEvent, onNavigate, onBluetoothOptions = {
        runCatching { context.startActivity(Intent(BluetoothOptions.SETTINGS_ACTION)) }
            .onFailure { Toast.makeText(context, "No se pudieron abrir las opciones de Bluetooth", Toast.LENGTH_SHORT).show() }
    })
}

@Composable
fun SignalPathScreen(onNavigate: (Nav) -> Unit, viewModel: AudioEngineViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    ScreenScaffold("Ruta de la señal", onBack = { onNavigate(Nav.Back) }) {
        item(key = "signal", contentType = "signal") { SignalPathPanel(state.signal, showTitle = false) }
    }
}

@Composable
internal fun AudioEngineContent(
    state: AudioEngineUiState,
    onEvent: (AudioEngineEvent) -> Unit,
    onNavigate: (Nav) -> Unit,
    onBluetoothOptions: () -> Unit,
) {
    ScreenScaffold("Motor de audio", onBack = { onNavigate(Nav.Back) }) {
        item(key = "signal", contentType = "signal") { SignalPathPanel(state.signal) }
        item(key = "outputs", contentType = "outputs") {
            Column {
                SectionTitle("Salida")
                Row(
                    Modifier.fillMaxWidth().selectableGroup().horizontalScroll(rememberScrollState())
                        .padding(horizontal = OndaraTheme.spacing.screen),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
                ) {
                    state.outputs.forEach { output ->
                        val selected = output.key == state.selected?.key
                        OndaraChip(output.label, selected, { onEvent(AudioEngineEvent.Select(output.key)) },
                            Modifier.heightIn(min = OndaraTheme.spacing.touch)
                                .controlSemantics("Salida: ${output.label}", selectionState(selected)))
                    }
                }
            }
        }
        val output = state.selected
        val config = state.config
        if (output?.key?.kind == OutputKind.USB_DAC || state.outputs.none { it.connected }) {
            item(key = "usb-diagnostics", contentType = "setting") {
                EngineAction("Salida USB", "Diagnóstico y acceso al DAC USB") { onNavigate(Nav.UsbOutput) }
            }
        }
        if (output != null && config != null) {
            item(key = output.key.value, contentType = "config") {
                key(output.key) {
                    OutputSettings(output, config, state.advanced, onEvent, onBluetoothOptions)
                }
            }
        }
        if (output?.editable == false) {
            item(key = "unavailable", contentType = "setting") {
                if (output.key.kind == OutputKind.USB_DAC) {
                    EngineNote("Concede acceso al DAC en Salida USB para identificarlo y editar su configuración.")
                } else {
                    BluetoothSettings(onBluetoothOptions)
                    EngineNote("Conecta un dispositivo Bluetooth para editar su configuración.")
                }
            }
        }
    }
}

@Composable
private fun OutputSettings(
    output: EngineOutput,
    config: OutputConfig,
    advanced: Boolean,
    onEvent: (AudioEngineEvent) -> Unit,
    onBluetoothOptions: () -> Unit,
) {
    fun edit(transform: (OutputConfig) -> OutputConfig) = onEvent(AudioEngineEvent.Update(output.key, transform))
    val kind = output.key.kind
    ChoiceSetting("Modo", config.mode, modeOptions(kind)) { mode -> edit { it.copy(mode = mode) } }
    modeNote(kind, config.mode)?.let { EngineNote(it) }
    if (kind == OutputKind.BLUETOOTH) {
        BluetoothSettings(onBluetoothOptions)
    }
    ChoiceSetting("Volumen", config.volume, volumeOptions(output.hardwareVolume)) { volume -> edit { it.copy(volume = volume) } }
    volumeNote(kind, config.volume)?.let { EngineNote(it) }

    SectionTitle("Preamp")
    EngineSlider("Ganancia", config.preamp.gainDb, PreampConfig.MIN_DB.toFloat()..PreampConfig.MAX_DB.toFloat(), 64, "dB") { gain ->
        edit { it.copy(preamp = it.preamp.copy(gainDb = gain)) }
    }
    ChoiceSetting("Destino", config.preamp.target, preampTargets) { target -> edit { it.copy(preamp = it.preamp.copy(target = target)) } }
    EngineToggle("Automático desde el EQ", config.preamp.autoFromEq) { auto -> edit { it.copy(preamp = it.preamp.copy(autoFromEq = auto)) } }
    EngineSlider("Techo del limitador", config.preamp.limiterCeilingDbtp,
        PreampConfig.MIN_CEILING_DBTP.toFloat()..PreampConfig.MAX_CEILING_DBTP.toFloat(), 29, "dBTP") { ceiling ->
        edit { it.copy(preamp = it.preamp.copy(limiterCeilingDbtp = ceiling).normalized()) }
    }
    preampNote(kind, config, output.hardwareVolume)?.let { EngineNote(it) }

    SectionTitle("ReplayGain")
    EngineNote(PendingNotes.REPLAY_GAIN)
    ChoiceSetting("ReplayGain", config.replayGain, replayGainOptions) { mode -> edit { it.copy(replayGain = mode) } }
    EngineSlider("Preamp de ReplayGain", config.replayGainPreampDb, -20f..12f, 64, "dB") { gain ->
        edit { it.copy(replayGainPreampDb = gain) }
    }

    SectionTitle("Conversión de formato")
    ChoiceSetting("Calidad del SRC", config.srcQuality, srcOptions) { quality -> edit { it.copy(srcQuality = quality) } }
    ChoiceSetting("Mantener frecuencia fija", config.fixedSampleRateHz, rateOptions(output, config.fixedSampleRateHz)) { rate ->
        edit { it.copy(fixedSampleRateHz = rate) }
    }
    ChoiceSetting("Dither", config.dither, ditherOptions) { mode -> edit { it.copy(dither = mode) } }
    ChoiceSetting("DSD", config.dsd, dsdOptions) { mode -> edit { it.copy(dsd = mode) } }

    if (kind == OutputKind.USB_DAC) {
        EngineAction("Avanzado del DAC USB", if (advanced) "Expandido" else "Plegado") { onEvent(AudioEngineEvent.ToggleAdvanced) }
        if (advanced) UsbAdvanced(config, ::edit)
    } else {
        EngineToggle("AAudio exclusivo", checked = false, unavailable = "Próximamente") {}
    }
    EngineAction("Restablecer esta salida") { onEvent(AudioEngineEvent.Reset(output.key)) }
}

@Composable
private fun BluetoothSettings(onBluetoothOptions: () -> Unit) {
    EngineNote("Bluetooth siempre recomprime.")
    EngineNote(BluetoothOptions.EXPLANATION)
    EngineAction("Opciones de Bluetooth", onClick = onBluetoothOptions)
}

@Composable
private fun UsbAdvanced(config: OutputConfig, edit: ((OutputConfig) -> OutputConfig) -> Unit) {
    EngineSlider("Búfer", config.bufferMs, 50f..500f, 450, "ms", decimals = false) { value -> edit { it.copy(bufferMs = value.toInt()) } }
    EngineSlider("URB en vuelo", config.urbsInFlight, 2f..16f, 14, "", decimals = false) { value -> edit { it.copy(urbsInFlight = value.toInt()) } }
    EngineSlider("Duración de URB", config.urbDurationMs, 1f..8f, 7, "ms", decimals = false) { value -> edit { it.copy(urbDurationMs = value.toInt()) } }
    EngineNote(PendingNotes.URB)
    EngineToggle("Usar el mezclador bit-perfect de Android 14 en lugar del controlador propio", config.useAndroidBitPerfectMixer) { enabled ->
        edit { it.copy(useAndroidBitPerfectMixer = enabled) }
    }
    EngineToggle("Usar el controlador propio automáticamente", config.autoUseDriver) { enabled -> edit { it.copy(autoUseDriver = enabled) } }
    EngineSlider("Volumen de arranque seguro", config.safeStartVolumeDb, -60f..-10f, 50, "dB") { value ->
        edit { it.copy(safeStartVolumeDb = value) }
    }
}

@Composable
internal fun SignalPathPanel(signal: SignalPathUi, showTitle: Boolean = true) {
    val spacing = OndaraTheme.spacing
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = spacing.screen, vertical = spacing.sm),
        shape = OndaraTheme.shapes.large,
    ) {
        Column(Modifier.padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.md)) {
            if (showTitle) Text("Ruta de la señal", style = OndaraTheme.type.headline)
            Text(signal.headline, style = OndaraTheme.type.body)
            signal.verificationDuration?.let { SignalDetail(it) }
            signal.decoderCheck?.let { SignalDetail(it) }
            signal.stages.forEach { (stage, loss) ->
                Column(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(stage.label, style = OndaraTheme.type.body,
                        color = if (stage.altersSamples) OndaraTheme.colors.accent else OndaraTheme.colors.onBackground)
                    stage.detail?.let { SignalDetail(it) }
                    if (stage.altersSamples) SignalDetail("Altera muestras")
                    if (loss != null) SignalDetail("Se pierde aquí · $loss")
                }
            }
            if (signal.diagnostics.isNotEmpty()) {
                Text("Diagnóstico del motor USB", style = OndaraTheme.type.headline)
                signal.diagnostics.forEach { SignalDetail(it) }
            }
        }
    }
}

@Composable
private fun SignalDetail(text: String) =
    Text(text, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted)

@Composable
private fun EngineNote(text: String) {
    Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm)) {
        SignalDetail(text)
    }
}

@Composable
private fun <T> ChoiceSetting(label: String, value: T, options: List<EngineOption<T>>, onSelect: (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val current = options.firstOrNull { it.value == value }
    val subtitle = current?.let { listOfNotNull(it.label, it.unavailable).joinToString(" · ") } ?: "Opción no disponible"
    EngineAction(label, subtitle) { open = true }
    if (open) OndaraSheet({ open = false }, title = label, scrollContent = false) {
        Column(Modifier.selectableGroup().verticalScroll(rememberScrollState())) {
            options.forEach { option ->
                val selected = option.value == value
                val state = listOfNotNull(selectionState(selected), option.unavailable).joinToString(" · ")
                SettingRow(option.label, subtitle = option.unavailable ?: option.detail, modifier = Modifier
                    .controlSemantics("$label: ${option.label}", state)
                    .selectable(selected = selected, enabled = option.unavailable == null, role = Role.RadioButton) {
                        onSelect(option.value)
                        open = false
                    },
                    trailing = if (selected) ({ Icon(OndaraIcons.Check, null, tint = OndaraTheme.colors.accent) }) else null,
                )
            }
        }
    }
}

@Composable
internal fun EngineToggle(label: String, checked: Boolean, unavailable: String? = null, onChange: (Boolean) -> Unit) {
    val state = unavailable ?: if (checked) "Activado" else "Desactivado"
    SettingRow(label, subtitle = state, modifier = Modifier.controlSemantics(label, state)
        .toggleable(checked, enabled = unavailable == null, role = Role.Switch, onValueChange = onChange))
}

@Composable
private fun EngineAction(label: String, subtitle: String? = null, onClick: () -> Unit) {
    SettingRow(label, subtitle = subtitle, modifier = Modifier.controlSemantics(label, subtitle), onClick = onClick)
}

@Composable
internal fun EngineSlider(
    label: String,
    value: Number,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    units: String,
    decimals: Boolean = true,
    onChange: (Double) -> Unit,
) {
    val display = sliderLabel(value, units, decimals)
    Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen)) {
        Text("$label · $display", style = OndaraTheme.type.body)
        OndaraValueSlider(value.toFloat(), { onChange(it.toDouble()) }, range,
            modifier = Modifier.controlSemantics(label, display), steps = steps, description = label)
    }
}

private fun Modifier.controlSemantics(label: String, state: String?) = semantics {
    contentDescription = label
    if (state != null) stateDescription = state
}
