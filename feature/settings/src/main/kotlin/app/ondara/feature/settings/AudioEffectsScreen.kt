package app.ondara.feature.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.media.audiofx.AudioEffect
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.LocalSnackbar
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.designsystem.component.OndaraValueSlider
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.component.rememberHaptics
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.AudioEffectsState
import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.FilterType
import app.ondara.core.model.OutputKind
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.Nav
import app.ondara.core.ui.NameDialog
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

private enum class EqDialog { NONE, SAVE, RENAME, DELETE, AUTOEQ }

/**
 * Ecualizador y efectos (v5, REF 8‑A/B). Arriba: interruptor general, salida actual con su perfil y AutoEQ.
 * Luego la curva en vivo, pestañas Simple/Gráfico/Paramétrico, presets, Espacialidad, Efectos y el panel del
 * sistema. "Original" (mantener presionado) escucha sin efectos para comparar.
 */
@Composable
fun AudioEffectsScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: AudioEffectsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is AudioEffectsEffect.Message -> snackbar?.show(effect.text)
        }
    }
    AudioEffectsContent(state, viewModel::onEvent, onBack = { onNavigate(Nav.Back) }, modifier)
}

@Composable
internal fun AudioEffectsContent(state: AudioEffectsUiState, onEvent: (AudioEffectsEvent) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val effects = state.effects
    val profile = effects.profile
    var dialog by remember { mutableStateOf(EqDialog.NONE) }
    val context = LocalContext.current
    ScreenScaffold("Ecualizador", modifier, onBack = onBack, actions = { BypassButton(effects.bypass, effects.enabled) { onEvent(AudioEffectsEvent.Bypass(it)) } }) {
        item(key = "header", contentType = "header") { Header(effects, onEvent) { dialog = EqDialog.AUTOEQ } }
        item(key = "curve", contentType = "curve") {
            ResponseCurveView(
                state.curve,
                bands = profile.parametric.takeIf { profile.mode == EqMode.PARAMETRIC },
                selected = state.selectedBand,
                dimmed = !effects.enabled || effects.bypass,
                onSelect = { onEvent(AudioEffectsEvent.SelectBand(it)) },
                onBandChange = { i, band -> onEvent(AudioEffectsEvent.Band(i, band)) },
                modifier = Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
            )
        }
        item(key = "tabs", contentType = "tabs") { ModeTabs(profile.mode) { onEvent(AudioEffectsEvent.Mode(it)) } }
        item(key = "presets", contentType = "presets") {
            PresetChips(effects, onEvent, onSave = { dialog = EqDialog.SAVE }, onRename = { dialog = EqDialog.RENAME }, onDelete = { dialog = EqDialog.DELETE })
        }
        item(key = "editor", contentType = "editor") {
            when (profile.mode) {
                EqMode.SIMPLE -> SimpleEditor(profile, onEvent)
                EqMode.GRAPHIC -> GraphicEditor(profile, onEvent)
                EqMode.PARAMETRIC -> ParametricEditor(profile, state.selectedBand, onEvent)
            }
        }
        spatialSection(effects, onEvent)
        effectsSection(effects, onEvent)
        item(key = "system", contentType = "system") {
            SettingRow(
                "Efectos de audio del sistema",
                subtitle = if (effects.systemPanelAvailable) "Abre el panel de efectos de tu teléfono para esta sesión"
                else "Tu teléfono no incluye un panel de efectos",
                icon = OndaraIcons.Equalizer,
                onClick = if (effects.systemPanelAvailable) ({ openSystemPanel(context, effects.audioSessionId) }) else null,
            )
        }
        item(key = "credits", contentType = "credits") {
            Label(
                "Curvas de auriculares: AutoEQ (MIT, Jaakko Pasanen). Todo el procesado es local y se guarda por salida de audio.",
                Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.lg),
                maxLines = 3,
            )
        }
    }
    when (dialog) {
        EqDialog.SAVE -> NameDialog("Guardar preset", "Guardar", { dialog = EqDialog.NONE }, initial = "", placeholder = "Nombre del preset") { name ->
            onEvent(AudioEffectsEvent.SavePreset(name))
            dialog = EqDialog.NONE
        }
        EqDialog.RENAME -> NameDialog("Renombrar preset", "Renombrar", { dialog = EqDialog.NONE }, initial = profile.name) { name ->
            onEvent(AudioEffectsEvent.RenamePreset(profile.id, name))
            dialog = EqDialog.NONE
        }
        EqDialog.DELETE -> app.ondara.core.designsystem.component.OndaraDialog(
            "¿Eliminar «${profile.name}»?", { dialog = EqDialog.NONE }, "Eliminar",
            onConfirm = {
                onEvent(AudioEffectsEvent.DeletePreset(profile.id))
                dialog = EqDialog.NONE
            },
            text = "La salida actual vuelve a la curva plana.",
        )
        EqDialog.AUTOEQ -> AutoEqSheet(state, onEvent) { dialog = EqDialog.NONE }
        EqDialog.NONE -> Unit
    }
}

/** Interruptor general + salida actual con su perfil + acceso a AutoEQ. */
@Composable
private fun Header(effects: AudioEffectsState, onEvent: (AudioEffectsEvent) -> Unit, onAutoEq: () -> Unit) {
    val spacing = OndaraTheme.spacing
    val colors = OndaraTheme.colors
    Column(Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (effects.enabled) "Activado" else "Desactivado", style = OndaraTheme.type.title, maxLines = 1)
                Label(if (effects.enabled) "Procesado en coma flotante, sin recortes" else "Salida sin tocar (bit a bit)", maxLines = 1)
            }
            OndaraSwitch(effects.enabled, { onEvent(AudioEffectsEvent.Enable(it)) }, Modifier.semantics { contentDescription = "Ecualizador y efectos" })
        }
        Spacer(Modifier.height(spacing.md))
        Row(
            Modifier.fillMaxWidth().clip(OndaraTheme.shapes.medium).background(colors.surface).padding(spacing.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(effects.output.kind.icon(), null, tint = colors.accent, size = 22.dp)
            Spacer(Modifier.width(spacing.md))
            Column(Modifier.weight(1f)) {
                Text(effects.output.name, style = OndaraTheme.type.bodyStrong, maxLines = 1)
                Label("Perfil: ${effects.profile.name}" + (effects.profile.source?.let { " · $it" } ?: ""), maxLines = 1)
            }
            OndaraButton("AutoEQ", onAutoEq, style = ButtonStyle.TONAL, icon = OndaraIcons.Search)
        }
    }
}

private fun OutputKind.icon() = when (this) {
    OutputKind.BLUETOOTH, OutputKind.WIRED, OutputKind.USB -> OndaraIcons.Headphones
    OutputKind.SPEAKER, OutputKind.OTHER -> OndaraIcons.Speaker
}

/** "Original": mientras se mantiene presionado se escucha sin efectos (A/B). */
@Composable
private fun BypassButton(active: Boolean, enabled: Boolean, onBypass: (Boolean) -> Unit) {
    val haptics = rememberHaptics()
    val colors = OndaraTheme.colors
    val callback by rememberUpdatedState(onBypass)
    Box(
        Modifier
            .heightIn(min = OndaraTheme.spacing.touch)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .semantics {
                role = Role.Button
                contentDescription = "Original: mantén presionado para escuchar sin efectos"
                if (active) stateDescription = "Escuchando el original"
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    haptics.tick()
                    callback(true)
                    waitForUpOrCancellation()
                    callback(false)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "Original",
            Modifier.clip(OndaraTheme.shapes.control).background(if (active) colors.accent else colors.surfaceHigh)
                .padding(horizontal = OndaraTheme.spacing.md, vertical = OndaraTheme.spacing.xs),
            style = OndaraTheme.type.label, color = if (active) colors.onAccent else colors.onBackground, maxLines = 1,
        )
    }
}

@Composable
private fun ModeTabs(mode: EqMode, onMode: (EqMode) -> Unit) {
    val colors = OndaraTheme.colors
    Row(
        Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm).fillMaxWidth()
            .clip(OndaraTheme.shapes.control).background(colors.surface).padding(3.dp),
    ) {
        listOf(EqMode.SIMPLE to "Simple", EqMode.GRAPHIC to "Gráfico", EqMode.PARAMETRIC to "Paramétrico").forEach { (m, label) ->
            val selected = m == mode
            Box(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(OndaraTheme.shapes.control)
                    .background(if (selected) colors.surfaceHigh else colors.surface)
                    .pressable(haptic = true, role = Role.Tab) { onMode(m) }
                    .semantics { this.selected = selected },
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = OndaraTheme.type.label, color = if (selected) colors.onBackground else colors.onMuted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PresetChips(effects: AudioEffectsState, onEvent: (AudioEffectsEvent) -> Unit, onSave: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
    val spacing = OndaraTheme.spacing
    val current = effects.profile
    val custom = !current.builtIn && effects.presets.any { it.id == current.id }
    Column {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = spacing.screen, vertical = spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            effects.presets.forEach { preset ->
                OndaraChip(preset.name, preset.id == current.id, { onEvent(AudioEffectsEvent.Preset(preset.id)) })
            }
            OndaraChip("Guardar", false, onSave, icon = OndaraIcons.Add)
        }
        if (custom) {
            Row(Modifier.padding(horizontal = spacing.screen), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                OndaraButton("Renombrar", onRename, style = ButtonStyle.GHOST)
                OndaraButton("Eliminar", onDelete, style = ButtonStyle.GHOST)
            }
        }
    }
}

@Composable
private fun SimpleEditor(profile: EqProfile, onEvent: (AudioEffectsEvent) -> Unit) {
    val simple = profile.simple
    Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm)) {
        DbSlider("Graves", simple.bassDb) { onEvent(AudioEffectsEvent.Simple(simple.copy(bassDb = it))) }
        DbSlider("Medios", simple.midDb) { onEvent(AudioEffectsEvent.Simple(simple.copy(midDb = it))) }
        DbSlider("Agudos", simple.trebleDb) { onEvent(AudioEffectsEvent.Simple(simple.copy(trebleDb = it))) }
        ResetRow(onEvent)
    }
}

@Composable
private fun DbSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = OndaraTheme.type.body, maxLines = 1)
        OndaraValueSlider(value, onChange, EqProfile.MIN_DB..EqProfile.MAX_DB, Modifier.weight(1f), steps = 47, description = label)
        Text(EqGeometry.dbLabel(value), Modifier.width(72.dp).padding(start = 8.dp), style = OndaraTheme.type.mono, color = OndaraTheme.colors.onMuted, maxLines = 1)
    }
}

@Composable
private fun ResetRow(onEvent: (AudioEffectsEvent) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        OndaraButton("Restablecer", { onEvent(AudioEffectsEvent.Reset) }, style = ButtonStyle.GHOST)
    }
}

/** 10 bandas ISO con deslizadores verticales. */
@Composable
private fun GraphicEditor(profile: EqProfile, onEvent: (AudioEffectsEvent) -> Unit) {
    Column(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            EqProfile.GRAPHIC_FREQUENCIES_HZ.forEachIndexed { i, hz ->
                val db = profile.graphicDb.getOrElse(i) { 0f }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(db.roundToInt().let { if (it > 0) "+$it" else "$it" }, style = OndaraTheme.type.mono, color = OndaraTheme.colors.onMuted, maxLines = 1)
                    VerticalDbSlider(db, EqGeometry.label(hz)) { onEvent(AudioEffectsEvent.Graphic(i, it)) }
                    Text(EqGeometry.label(hz).replace(" kHz", "k").replace(" Hz", ""), style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
                }
            }
        }
        ResetRow(onEvent)
    }
}

/** Deslizador vertical (−12…+12 dB) dibujado a mano; arrastre vertical con pasos de 0,5 dB y semántica accesible. */
@Composable
private fun VerticalDbSlider(value: Float, label: String, onChange: (Float) -> Unit) {
    val colors = OndaraTheme.colors
    val haptics = rememberHaptics()
    val change by rememberUpdatedState(onChange)
    val current by rememberUpdatedState(value)
    val range = EqProfile.MAX_DB - EqProfile.MIN_DB
    fun fromY(y: Float, height: Float): Float {
        val raw = EqProfile.MAX_DB - (y / height).coerceIn(0f, 1f) * range
        return (raw * 2).roundToInt() / 2f
    }
    Canvas(
        Modifier.width(28.dp).height(160.dp).padding(vertical = 6.dp)
            .semantics {
                contentDescription = "Banda de $label"
                progressBarRangeInfo = ProgressBarRangeInfo(current, EqProfile.MIN_DB..EqProfile.MAX_DB, steps = 47)
                setProgress { target ->
                    change(target.coerceIn(EqProfile.MIN_DB, EqProfile.MAX_DB))
                    true
                }
            }
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { haptics.tick() },
                ) { input, _ ->
                    input.consume()
                    val next = fromY(input.position.y, size.height.toFloat())
                    if (next != current) {
                        if (next == 0f) haptics.tick()
                        change(next)
                    }
                }
            },
    ) {
        val trackWidth = 4.dp.toPx()
        val x = size.width / 2
        drawRoundRect(colors.surfaceHigh, Offset(x - trackWidth / 2, 0f), Size(trackWidth, size.height), CornerRadius(trackWidth))
        val zero = size.height / 2
        val y = size.height * (EqProfile.MAX_DB - value) / range
        drawRoundRect(colors.accent, Offset(x - trackWidth / 2, minOf(zero, y)), Size(trackWidth, kotlin.math.abs(zero - y)), CornerRadius(trackWidth))
        drawCircle(colors.background, 10.dp.toPx(), Offset(x, y))
        drawCircle(colors.accent, 8.dp.toPx(), Offset(x, y))
    }
}

@Composable
private fun ParametricEditor(profile: EqProfile, selected: Int?, onEvent: (AudioEffectsEvent) -> Unit) {
    val spacing = OndaraTheme.spacing
    Column(Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm)) {
        Label("Arrastra los puntos de la curva o toca una banda para editarla", maxLines = 2)
        Spacer(Modifier.height(spacing.sm))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            profile.parametric.forEachIndexed { i, band ->
                OndaraChip("${i + 1} · ${EqGeometry.label(band.frequencyHz)}", i == selected, { onEvent(AudioEffectsEvent.SelectBand(if (i == selected) null else i)) })
            }
            if (profile.parametric.size < EqProfile.MAX_PARAMETRIC_BANDS) {
                OndaraChip("Banda", false, { onEvent(AudioEffectsEvent.AddBand) }, icon = OndaraIcons.Add)
            }
        }
        val band = selected?.let(profile.parametric::getOrNull)
        if (band != null) BandEditor(selected, band, onEvent)
        else if (profile.parametric.isEmpty()) Label("Sin bandas: la curva es plana. Añade una o aplica un perfil de AutoEQ.", Modifier.padding(top = spacing.sm), maxLines = 2)
        ResetRow(onEvent)
    }
}

@Composable
private fun BandEditor(index: Int, band: EqBand, onEvent: (AudioEffectsEvent) -> Unit) {
    val spacing = OndaraTheme.spacing
    fun update(b: EqBand) = onEvent(AudioEffectsEvent.Band(index, b))
    Column(Modifier.padding(top = spacing.md).fillMaxWidth().clip(OndaraTheme.shapes.medium).background(OndaraTheme.colors.surface).padding(spacing.md)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Banda ${index + 1}", Modifier.weight(1f), style = OndaraTheme.type.bodyStrong, maxLines = 1)
            OndaraSwitch(band.enabled, { update(band.copy(enabled = it)) }, Modifier.semantics { contentDescription = "Banda ${index + 1} activa" })
            OndaraIconButton(OndaraIcons.Close, "Quitar banda ${index + 1}", { onEvent(AudioEffectsEvent.RemoveBand(index)) }, size = 18.dp)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = spacing.xs), horizontalArrangement = Arrangement.spacedBy(spacing.xs)) {
            FILTER_LABELS.forEach { (type, label) -> OndaraChip(label, band.type == type, { update(band.copy(type = type)) }) }
        }
        LabeledSlider("Frecuencia", EqGeometry.label(band.frequencyHz), EqGeometry.xOf(band.frequencyHz), 0f..1f) {
            update(band.copy(frequencyHz = EqGeometry.hzOf(it)))
        }
        if (band.type.hasGain()) {
            LabeledSlider("Ganancia", EqGeometry.dbLabel(band.gainDb), band.gainDb, EqProfile.MIN_DB..EqProfile.MAX_DB, steps = 47) {
                update(band.copy(gainDb = it))
            }
        }
        // Q en escala logarítmica: 0,3…10.
        val qPosition = (ln(band.q / EqGeometry.MIN_Q) / ln(EqGeometry.MAX_Q / EqGeometry.MIN_Q)).coerceIn(0f, 1f)
        LabeledSlider("Q", "%.2f".format(java.util.Locale.forLanguageTag("es"), band.q), qPosition, 0f..1f) {
            update(band.copy(q = EqGeometry.MIN_Q * (EqGeometry.MAX_Q / EqGeometry.MIN_Q).pow(it)))
        }
    }
}

private val FILTER_LABELS = listOf(
    FilterType.PEAKING to "Campana",
    FilterType.LOW_SHELF to "Graves (estante)",
    FilterType.HIGH_SHELF to "Agudos (estante)",
    FilterType.HIGH_PASS to "Paso alto",
    FilterType.LOW_PASS to "Paso bajo",
)

@Composable
private fun LabeledSlider(label: String, value: String, position: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(88.dp), style = OndaraTheme.type.body, maxLines = 1)
        OndaraValueSlider(position, onChange, range, Modifier.weight(1f), steps = steps, description = label)
        Text(value, Modifier.width(76.dp).padding(start = 8.dp), style = OndaraTheme.type.mono, color = OndaraTheme.colors.onMuted, maxLines = 1)
    }
}

/** Fila con interruptor y, si está activo, su intensidad. */
@Composable
private fun EffectRow(title: String, subtitle: String, checked: Boolean, amount: Float, onChecked: (Boolean) -> Unit, onAmount: ((Float) -> Unit)?) {
    Column {
        SettingRow(title, subtitle = subtitle) { OndaraSwitch(checked, onChecked) }
        if (checked && onAmount != null) {
            OndaraValueSlider(amount, onAmount, 0f..1f, Modifier.padding(horizontal = OndaraTheme.spacing.screen), description = "Intensidad de $title")
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.spatialSection(effects: AudioEffectsState, onEvent: (AudioEffectsEvent) -> Unit) {
    val spatial = effects.spatial
    item(key = "spatial-title", contentType = "section") { SectionTitle("Espacialidad") }
    item(key = "ondara-spatial", contentType = "effect") {
        EffectRow(
            "Ondara Spatial", "Escena más amplia y con aire, pensada para auriculares",
            spatial.ondaraSpatial, spatial.spatialAmount,
            { onEvent(AudioEffectsEvent.Spatial(spatial.copy(ondaraSpatial = it))) },
        ) { onEvent(AudioEffectsEvent.Spatial(spatial.copy(spatialAmount = it))) }
    }
    item(key = "crossfeed", contentType = "effect") {
        EffectRow(
            "Crossfeed", "Mezcla suave entre canales: menos fatiga con mezclas muy separadas",
            spatial.crossfeed, spatial.crossfeedAmount,
            { onEvent(AudioEffectsEvent.Spatial(spatial.copy(crossfeed = it))) },
        ) { onEvent(AudioEffectsEvent.Spatial(spatial.copy(crossfeedAmount = it))) }
    }
    item(key = "width", contentType = "effect") {
        EffectRow(
            "Amplitud estéreo", "Izquierda: hacia mono · centro: original · derecha: más abierto",
            spatial.stereoWidth, spatial.stereoWidthAmount,
            { onEvent(AudioEffectsEvent.Spatial(spatial.copy(stereoWidth = it))) },
        ) { onEvent(AudioEffectsEvent.Spatial(spatial.copy(stereoWidthAmount = it))) }
    }
    if (effects.system.supported) {
        item(key = "system-spatializer", contentType = "effect") {
            val system = effects.system
            val detail = when {
                !system.available -> "No disponible con la salida actual"
                system.headTracking == true -> "Disponible · con seguimiento de cabeza"
                else -> "Disponible con la salida actual"
            }
            SettingRow("Audio espacial del sistema", subtitle = detail) {
                OndaraSwitch(spatial.systemSpatializer, { onEvent(AudioEffectsEvent.Spatial(spatial.copy(systemSpatializer = it))) }, enabled = system.available)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.effectsSection(effects: AudioEffectsState, onEvent: (AudioEffectsEvent) -> Unit) {
    val tone = effects.tone
    item(key = "effects-title", contentType = "section") { SectionTitle("Efectos") }
    item(key = "bass", contentType = "effect") {
        EffectRow(
            "Refuerzo de graves", "Estante suave a 80 Hz, con limitador para no saturar",
            tone.bassBoost, tone.bassBoostAmount,
            { onEvent(AudioEffectsEvent.Tone(tone.copy(bassBoost = it))) },
        ) { onEvent(AudioEffectsEvent.Tone(tone.copy(bassBoostAmount = it))) }
    }
    item(key = "loudness", contentType = "effect") {
        EffectRow(
            "Sonoridad", "Compensa graves y agudos a volumen bajo; se atenúa al subir el volumen",
            tone.loudness, tone.loudnessAmount,
            { onEvent(AudioEffectsEvent.Tone(tone.copy(loudness = it))) },
        ) { onEvent(AudioEffectsEvent.Tone(tone.copy(loudnessAmount = it))) }
    }
}

/** Buscador de AutoEQ: escribe el modelo de tus auriculares y toca para aplicar su curva a la salida actual. */
@Composable
private fun AutoEqSheet(state: AudioEffectsUiState, onEvent: (AudioEffectsEvent) -> Unit, onDismiss: () -> Unit) {
    val spacing = OndaraTheme.spacing
    OndaraSheet(onDismiss, title = "AutoEQ") {
        Label("Curvas medidas para más de 4 000 auriculares. Se aplica a: ${state.effects.output.name}", Modifier.padding(horizontal = spacing.screen), maxLines = 2)
        OndaraTextField(
            state.autoEqQuery, { onEvent(AudioEffectsEvent.AutoEqQuery(it)) },
            Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm).fillMaxWidth(),
            placeholder = "Modelo de auriculares", leading = OndaraIcons.Search,
        )
        if (state.autoEqBusy) Label("Buscando…", Modifier.padding(horizontal = spacing.screen), color = OndaraTheme.colors.accent)
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(state.autoEqResults, key = { it.path }) { entry ->
                SettingRow(entry.model, subtitle = "Medición: ${entry.source}", onClick = {
                    onEvent(AudioEffectsEvent.AutoEqApply(entry))
                    onDismiss()
                })
            }
        }
        if (!state.autoEqBusy && state.autoEqQuery.length >= 2 && state.autoEqResults.isEmpty()) {
            Label("Sin resultados para «${state.autoEqQuery}»", Modifier.padding(spacing.screen))
        }
        Label("Datos de AutoEQ (MIT) · github.com/jaakkopasanen/AutoEq", Modifier.padding(spacing.screen), maxLines = 2)
    }
}

/** Panel de efectos del fabricante para la sesión de audio de Ondara. */
private fun openSystemPanel(context: Context, sessionId: Int) {
    val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
        .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
        .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
        .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // El sistema anunciaba el panel pero no lo pudo abrir: no hay nada más que hacer.
    }
}
