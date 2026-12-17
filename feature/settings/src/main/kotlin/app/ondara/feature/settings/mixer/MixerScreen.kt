package app.ondara.feature.settings.mixer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.audio.MixerReading
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.domain.audio.StereoLevel
import app.ondara.core.model.MixerChannel
import app.ondara.core.model.MixerEffect
import app.ondara.core.model.MixerFocus
import app.ondara.core.model.MixerSlot
import app.ondara.core.model.PerformanceTier
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.Nav
import app.ondara.feature.settings.EngineToggle
import java.util.Locale
import kotlinx.coroutines.delay
import kotlin.math.log10
import kotlin.math.sqrt

@Composable
fun MixerScreen(onNavigate: (Nav) -> Unit) {
    val vm: MixerViewModel = hiltViewModel()
    val state by vm.state.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val delayMs = when (OndaraTheme.tier) {
        PerformanceTier.FULL -> 34L
        PerformanceTier.LIGHT -> 67L
        PerformanceTier.MINIMAL -> 125L
    }
    val monitor = state.settings.enabled && state.route == MixerRoute.PCM
    LaunchedEffect(vm, lifecycle, monitor, delayMs) {
        if (!monitor) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            vm.observeMeters()
            try {
                while (true) {
                    vm.onEvent(MixerEvent.Poll)
                    delay(delayMs)
                }
            } finally { vm.stopMeters() }
        }
    }
    CollectEffects(vm.effects, onNavigate)
    MixerContent(state, vm::onEvent)
}

@Composable
internal fun MixerContent(state: MixerUiState, event: (MixerEvent) -> Unit) {
    val settings = state.settings
    val layout = settings.layout
    val visibleState = if (state.mixerStatus == null) state
        else state.copy(reading = MixerReading(), history = emptyList())
    ScreenScaffold("Mezclador de sonido", onBack = { event(MixerEvent.Back) }) {
        item { EngineToggle("Activar mezclador", settings.enabled) {
            event(MixerEvent.Enable(it))
        } }
        item {
            Text(state.mixerStatus?.let { "En derivación: $it" } ?: "Activo: procesando",
                Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                color = OndaraTheme.colors.onMuted)
        }
        item { Presets(state, event) }
        item {
            val spacing = OndaraTheme.spacing
            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = spacing.screen)) {
                val wide = maxWidth >= 620.dp
                if (wide) {
                    Row(horizontalArrangement = Arrangement.spacedBy(spacing.lg)) {
                        Column(Modifier.weight(1.45f)) { Channels(visibleState, event) }
                        Column(Modifier.weight(1f)) { Loudness(visibleState, event) }
                    }
                } else {
                    Column {
                        Channels(visibleState, event)
                        Loudness(visibleState, event)
                    }
                }
            }
        }
    }
    state.detail?.let { id ->
        val channel = if (id == MixerChannel.MASTER) layout.master else layout.channels.firstOrNull { it.id == id }
        if (channel != null) ChannelDialog(channel, state, event)
    }
    state.naming?.let { naming ->
        OndaraDialog(
            title = if (naming.id == null) "Guardar preajuste" else "Renombrar preajuste",
            onDismiss = { event(MixerEvent.CancelName) },
            confirmText = "Guardar",
            onConfirm = { event(MixerEvent.ConfirmName) },
            confirmEnabled = naming.name.isNotBlank(),
        ) {
            OndaraTextField(naming.name, { event(MixerEvent.Name(it)) }, placeholder = "Nombre")
            naming.id?.let { id ->
                OndaraButton("Eliminar", { event(MixerEvent.DeletePreset(id)) }, style = ButtonStyle.GHOST)
            }
        }
    }
}

@Composable
private fun Presets(state: MixerUiState, event: (MixerEvent) -> Unit) {
    val spacing = OndaraTheme.spacing
    Column(Modifier.fillMaxWidth().padding(horizontal = spacing.screen)) {
        SectionTitle("Preajustes")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            OndaraButton("Guardar", { event(MixerEvent.NamePreset(null)) }, style = ButtonStyle.TONAL)
            OndaraButton("Restablecer", { event(MixerEvent.ResetMix) }, style = ButtonStyle.GHOST)
        }
        for (preset in state.settings.presets) {
            SettingRow(preset.name, subtitle = if (preset.id == state.settings.selectedPreset) "Activo" else null,
                onClick = { event(MixerEvent.LoadPreset(preset.id)) }, trailing = {
                    Chip("Editar", "Editar preajuste ${preset.name}") { event(MixerEvent.NamePreset(preset)) }
                })
        }
    }
}

@Composable
private fun Channels(state: MixerUiState, event: (MixerEvent) -> Unit) {
    val layout = state.settings.layout
    SectionTitle("Canales")
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
    ) {
        for (channel in layout.channels + layout.master) {
            key(channel.id) {
                val level = state.reading.levels.getOrNull(channel.id)
                Strip(channel, level ?: StereoLevel(), state.reading.loudness.shortTerm, event)
            }
        }
        if (layout.channels.size < MixerChannel.MASTER) {
            OndaraButton("Nuevo", { event(MixerEvent.NewChannel) }, style = ButtonStyle.GHOST)
        }
    }
}

@Composable
private fun Strip(channel: MixerChannel, level: StereoLevel, shortTerm: Float, event: (MixerEvent) -> Unit) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val title = channel.label()
    val master = channel.id == MixerChannel.MASTER
    fun edit(block: (MixerChannel) -> MixerChannel) = event(MixerEvent.Edit(channel.id, block))
    Column(
        Modifier.width(126.dp).clip(OndaraTheme.shapes.large).background(colors.surface).padding(spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!master) {
                Box(Modifier.size(22.dp).clip(OndaraTheme.shapes.control).background(colors.surfaceHigh),
                    contentAlignment = Alignment.Center) { Text("${channel.id + 1}", style = OndaraTheme.type.mono) }
            }
            Text(title, Modifier.weight(1f).padding(start = spacing.xs), maxLines = 2, style = OndaraTheme.type.caption)
            Chip("FX", "Efectos de $title") { event(MixerEvent.Detail(channel.id)) }
        }
        Row(Modifier.fillMaxWidth().height(136.dp), verticalAlignment = Alignment.CenterVertically) {
            MixerControl(
                value = channel.gainDb, range = MixerChannel.MIN_DB..MixerChannel.MAX_DB,
                label = "Nivel de $title", unit = "dB", vertical = true,
                modifier = Modifier.width(48.dp).fillMaxHeight(),
            ) { value -> edit { it.copy(gainDb = value) } }
            LedMeter(level, Modifier.weight(1f).fillMaxHeight())
        }
        Text(reading(channel.gainDb, "dB"), style = OndaraTheme.type.mono)
        MixerControl(
            value = channel.balance * 100f, range = -100f..100f,
            label = "Balance de $title", unit = "%", vertical = false, modifier = Modifier.size(48.dp),
        ) { value -> edit { it.copy(balance = value / 100f) } }
        Row {
            Chip("M", "Silenciar $title", channel.muted) { edit { it.copy(muted = !it.muted) } }
            if (!master) Chip("S", "Solo $title", channel.solo) { edit { it.copy(solo = !it.solo) } }
        }
        if (master) Text(reading(shortTerm, "LUFS"), style = OndaraTheme.type.mono, modifier = Modifier.heightIn(min = 48.dp))
        else Chip("Entrada", "Entrada de $title", channel.input) { edit { it.copy(input = !it.input) } }
    }
}

@Composable
private fun Chip(text: String, label: String, checked: Boolean? = null, onClick: () -> Unit) {
    val colors = OndaraTheme.colors
    val action = if (checked == null) Modifier.pressable(onClick = onClick)
        else Modifier.toggleable(checked, role = Role.Switch) { onClick() }
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = label }.then(action)
            .padding(3.dp).clip(OndaraTheme.shapes.control)
            .background(if (checked == true) colors.accent else colors.surfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, Modifier.padding(horizontal = 5.dp), color = if (checked == true) colors.onAccent else colors.onBackground,
            style = OndaraTheme.type.caption)
    }
}

@Composable
private fun MixerControl(
    value: Float, range: ClosedFloatingPointRange<Float>, label: String, unit: String, vertical: Boolean,
    modifier: Modifier, onChange: (Float) -> Unit,
) {
    val current by rememberUpdatedState(value)
    val update by rememberUpdatedState(onChange)
    val colors = OndaraTheme.colors
    fun change(next: Float): Boolean {
        update(next.coerceIn(range))
        return true
    }
    Canvas(modifier.semantics {
        contentDescription = label
        stateDescription = reading(value, unit)
        progressBarRangeInfo = ProgressBarRangeInfo(value, range)
        setProgress { change(it) }
        val step = if (vertical) 1f else 5f
        customActions = listOf(
            CustomAccessibilityAction("Aumentar") { change(current + step) },
            CustomAccessibilityAction("Disminuir") { change(current - step) },
        )
    }.pointerInput(vertical) {
        if (vertical) {
            var position = gainPosition(current)
            detectVerticalDragGestures(onDragStart = { position = gainPosition(current) }) { change, delta ->
                change.consume()
                position = (position - delta / size.height).coerceIn(0f, 1f)
                val gain = gainFromPosition(position)
                update(if (kotlin.math.abs(gain) < 0.6f) 0f else gain)
            }
        } else {
            var position = current
            detectDragGestures(onDragStart = { position = current }) { change, delta ->
                change.consume()
                position = (position + 200f * (delta.x - delta.y) / size.width).coerceIn(range)
                update(position)
            }
        }
    }.pointerInput(Unit) {
        detectTapGestures(onDoubleTap = { update(0f) })
    }) {
        if (vertical) {
            val pad = 12.dp.toPx()
            val x = size.width / 2
            val y = size.height - pad - (size.height - 2 * pad) * gainPosition(value)
            drawLine(colors.outline, Offset(x, pad), Offset(x, size.height - pad), 4.dp.toPx())
            drawLine(colors.accent, Offset(x, y), Offset(x, size.height - pad), 4.dp.toPx())
            drawRect(colors.accent, Offset(x - 10.dp.toPx(), y - 4.dp.toPx()), Size(20.dp.toPx(), 8.dp.toPx()))
        } else {
            val radius = 16.dp.toPx()
            val angle = Math.toRadians((270 + 1.35 * value))
            drawCircle(colors.surfaceHigh, radius)
            drawLine(colors.accent, center, center + Offset(
                (kotlin.math.cos(angle) * radius).toFloat(), (kotlin.math.sin(angle) * radius).toFloat(),
            ), 2.dp.toPx())
        }
    }
}

internal fun gainPosition(db: Float): Float = if (db >= 0f) 0.75f + db / 48f
    else 0.75f * (1f - sqrt(db / MixerChannel.MIN_DB))

internal fun gainFromPosition(position: Float): Float {
    val value = position.coerceIn(0f, 1f)
    if (value >= 0.75f) return (value - 0.75f) * 48f
    val remaining = 1f - value / 0.75f
    return MixerChannel.MIN_DB * remaining * remaining
}

@Composable
private fun LedMeter(level: StereoLevel, modifier: Modifier) {
    val colors = OndaraTheme.colors
    Canvas(modifier.padding(4.dp)) {
        val pitch = size.height / 20
        val width = (size.width - 4.dp.toPx()) / 2
        for (lane in 0..1) {
            val current = if (lane == 0) level.left else level.right
            val hold = if (lane == 0) level.holdLeft else level.holdRight
            val active = ledPosition(current)
            val peak = ledPosition(hold) - 1
            for (row in 0 until 20) {
                val color = when {
                    row == peak -> colors.onBackground
                    row < active -> colors.accent
                    else -> colors.surfaceHigh
                }
                drawRect(color, Offset(lane * (width + 4.dp.toPx()), size.height - (row + 1) * pitch), Size(width, pitch * 0.72f))
            }
        }
    }
}

private fun ledPosition(value: Float) = ((1f + 20f * log10(value.coerceAtLeast(0.001f)) / 60f) * 20f)
    .toInt().coerceIn(0, 20)

@Composable
private fun Loudness(state: MixerUiState, event: (MixerEvent) -> Unit) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val levels = state.reading.loudness
    SectionTitle("Sonoridad")
    Column(Modifier.fillMaxWidth().clip(OndaraTheme.shapes.large).background(colors.surface).padding(spacing.sm)) {
        Reading("Momentánea", levels.momentary, "LUFS")
        Reading("Corto plazo", levels.shortTerm, "LUFS")
        Reading("Integrada", levels.integrated, "LUFS")
        Reading("Rango", levels.range, "LU")
        Reading("Pico real", levels.truePeak, "dBTP")
        Canvas(Modifier.fillMaxWidth().height(85.dp).semantics { contentDescription = "Historial de sonoridad momentánea" }) {
            drawLine(colors.outline, Offset(0f, size.height * 0.4f), Offset(size.width, size.height * 0.4f))
            val points = state.history
            val step = size.width / 119f
            fun point(index: Int) = Offset(
                size.width - (points.lastIndex - index) * step,
                size.height * ((-points[index] - 5f) / 45f).coerceIn(0f, 1f),
            )
            for (i in 1 until points.size) drawLine(colors.accent, point(i - 1), point(i), 2.dp.toPx())
        }
        OndaraButton("Reiniciar", { event(MixerEvent.ResetLoudness) }, style = ButtonStyle.GHOST)
    }
}

@Composable
private fun Reading(label: String, value: Float, unit: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Text(label, Modifier.weight(1f), style = OndaraTheme.type.caption)
        Text(reading(value, unit), style = OndaraTheme.type.mono)
    }
}

@Composable
private fun ChannelDialog(channel: MixerChannel, state: MixerUiState, event: (MixerEvent) -> Unit) {
    val master = channel.id == MixerChannel.MASTER
    val close = { event(MixerEvent.Detail(null)) }
    fun edit(block: (MixerChannel) -> MixerChannel) = event(MixerEvent.Edit(channel.id, block))
    OndaraDialog("FX · ${channel.label()}", close, "Listo", close) {
        if (!master) {
            OndaraTextField(channel.name, { name -> edit { it.copy(name = name.take(24)) } }, placeholder = channel.label())
            EngineToggle("Entrada de la canción", channel.input) { value -> edit { it.copy(input = value) } }
            SettingRow("Fuente · ${channel.focus.label()}", onClick = {
                edit { it.copy(focus = MixerFocus.entries[(it.focus.ordinal + 1) % MixerFocus.entries.size]) }
            })
            SectionTitle("Envíos")
            for (target in state.settings.layout.channels + state.settings.layout.master) {
                if (target.id == channel.id) continue
                val level = channel.sends[target.id] ?: 0f
                val allowed = state.settings.layout.edit(channel.id) { it.copy(sends = it.sends + (target.id to 1f)) }
                    .signalOrder() != null
                if (!allowed) continue
                Text(target.label(), style = OndaraTheme.type.caption)
                OndaraValueSlider(level, { value ->
                    edit { it.copy(sends = if (value > 0f) it.sends + (target.id to value) else it.sends - target.id) }
                }, 0f..1f, description = "Envío a ${target.label()}")
            }
        }
        SectionTitle("Efectos")
        for ((index, slot) in channel.effects.withIndex()) {
            EngineToggle(slot.effect.label(), !slot.bypass) { enabled ->
                edit { it.copy(effects = it.effects.mapIndexed { i, old -> if (index == i) old.copy(bypass = !enabled) else old }) }
            }
            OndaraValueSlider(slot.amount, { amount ->
                edit { it.copy(effects = it.effects.mapIndexed { i, old -> if (index == i) old.copy(amount = amount) else old }) }
            }, 0f..1f, description = "Intensidad de ${slot.effect.label()}")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (index > 0) Chip("↑", "Subir ${slot.effect.label()}") {
                    edit { it.copy(effects = it.effects.toMutableList().apply { add(index - 1, removeAt(index)) }) }
                }
                Chip("Quitar", "Quitar ${slot.effect.label()}") {
                    edit { it.copy(effects = it.effects.filterIndexed { i, _ -> index != i }) }
                }
            }
        }
        if (channel.effects.size < 16) {
            SectionTitle("Añadir FX")
            for (effect in MixerEffect.entries) SettingRow(effect.label(), onClick = {
                edit { it.copy(effects = it.effects + MixerSlot(effect)) }
            })
        }
        if (!master && state.settings.layout.channels.size > 1) {
            OndaraButton("Eliminar canal", { event(MixerEvent.Remove(channel.id)) }, style = ButtonStyle.GHOST)
        }
    }
}

private fun MixerChannel.label() = if (id == MixerChannel.MASTER) "Maestro" else name.ifBlank { "Canal ${id + 1}" }

private fun MixerEffect.label() = when (this) {
    MixerEffect.BASS -> "Refuerzo de graves"
    MixerEffect.CROSSFEED -> "Cruce de canales"
    MixerEffect.WIDTH -> "Amplitud estéreo"
    MixerEffect.SPATIAL -> "Espacialidad de Ondara"
}

private fun MixerFocus.label() = when (this) {
    MixerFocus.ALL -> "Canción completa"
    MixerFocus.MID -> "Centro estéreo"
    MixerFocus.SIDE -> "Laterales"
    MixerFocus.LEFT -> "Izquierda"
    MixerFocus.RIGHT -> "Derecha"
    MixerFocus.CENTRE -> "Altavoz central"
    MixerFocus.LFE -> "Subgraves"
    MixerFocus.REAR -> "Traseros"
    MixerFocus.SURROUND -> "Envolventes"
    MixerFocus.TOP_FRONT -> "Superiores delanteros"
    MixerFocus.TOP_REAR -> "Superiores traseros"
}

private fun reading(value: Float, unit: String) =
    if (value.isFinite()) String.format(Locale.forLanguageTag("es"), "%.1f %s", value, unit) else "— $unit"
