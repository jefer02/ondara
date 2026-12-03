// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · AudioLabScreen.kt, AudioLabPage.kt, AudioLabKit.kt, AudioFxScreen.kt, ReverbCard.kt, EightDAudioCard.kt
package app.ondara.feature.settings

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.AudioLabSettings
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.RoomPreset
import app.ondara.core.ui.Nav
import java.util.Locale
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

private typealias Edit = ((AudioLabSettings) -> AudioLabSettings) -> Unit

@Composable
fun AudioLab(onNavigate: (Nav) -> Unit, effectsPage: Boolean = false, settings: SettingsViewModel = hiltViewModel(),
    effects: AudioEffectsViewModel = hiltViewModel()) {
    val prefs by settings.state.collectAsStateWithLifecycle()
    val state by effects.state.collectAsStateWithLifecycle()
    val lab = prefs.settings.audioLab
    AudioLabContent(lab, effectsPage, state.effects.enabled, state.effects.profile.name, onNavigate,
        { effects.onEvent(AudioEffectsEvent.Enable(it)) }) { transform ->
        settings.onEvent(SettingsEvent.Update { it.copy(audioLab = transform(it.audioLab)) })
    }
}

@Composable
internal fun AudioLabContent(lab: AudioLabSettings, effectsPage: Boolean, enabled: Boolean, profile: String,
    navigate: (Nav) -> Unit, enable: (Boolean) -> Unit, edit: ((AudioLabSettings) -> AudioLabSettings) -> Unit) {
    ScreenScaffold(if (effectsPage) "Efectos de audio" else "Laboratorio de audio", onBack = { navigate(Nav.Back) }) {
        if (!effectsPage) {
            item { LabCard { Stage { LabVisualizer() }; SettingRow("Ecualizador", subtitle = profile, onClick = { navigate(Nav.AudioEqualizer) }) } }
            item { LabCard { Stage { SpeedPicture(lab) }; SettingRow("Velocidad y efectos", subtitle = speedText(lab.rate), onClick = { navigate(Nav.AudioLabSpeed) }) } }
            item { LabCard {
                SettingRow("Salida de audio", subtitle = "Motor, USB y ruta de la señal", onClick = { navigate(Nav.AudioEngine) })
                SettingRow("Calidad y transiciones", onClick = { navigate(Nav.Settings) })
            } }
        } else {
            item { LabCard { Stage { LabVisualizer() }; SwitchRow("Procesamiento de efectos", enabled, enable) } }
            item { SpeedCard(lab, edit) }
            item { RoomCard(lab, edit) }
            item { EffectCard("Audio 8D", lab.eightD, { edit { s -> s.copy(eightD = it) } }, { OrbitPicture(lab) }) {
                Choices(listOf("Suave", "Equilibrado", "Extremo"), listOf(0.08f, 0.15f, 0.5f).indexOf(lab.rotation)) { i ->
                    edit { it.copy(rotation = listOf(0.08f, 0.15f, 0.5f)[i], depth = listOf(0.45f, 0.85f, 1f)[i], orbitReverb = listOf(0.2f, 0.4f, 0.85f)[i]) }
                }
                Slider("Rotación (Hz)", lab.rotation, 0.05f..0.5f) { edit { s -> s.copy(rotation = it) } }
                Slider("Profundidad", lab.depth) { edit { s -> s.copy(depth = it) } }
                Slider("Ambiente", lab.orbitReverb) { edit { s -> s.copy(orbitReverb = it) } }
            } }
            item { EffectCard("Sonoridad", lab.loudness, { edit { s -> s.copy(loudness = it) } }, { LoudnessPicture(lab) }) {
                Choices(listOf("Suave", "Intenso", "Noche", "Máximo"), listOf(2f, 4f, 3f, 9f).indexOf(lab.boostDb)) { i ->
                    edit { it.copy(boostDb = listOf(2f, 4f, 3f, 9f)[i], compression = listOf(0.15f, 0.3f, 0.85f, 0.5f)[i]) }
                }
                Slider("Realce (dB)", lab.boostDb, 0f..12f) { edit { s -> s.copy(boostDb = it) } }
                Slider("Compresión", lab.compression) { edit { s -> s.copy(compression = it) } }
            } }
            item { EffectCard("Volumen exponencial", lab.volumeCurve, { edit { s -> s.copy(volumeCurve = it) } }, { VolumeCurvePicture(lab, labVolumePosition()) }) {
                val presets = listOf(1.6f, 2.2f, 3.2f)
                Choices(listOf("Suave", "Exponencial", "Pronunciada"), presets.indexOf(lab.exponent)) { i -> edit { it.copy(exponent = presets[i]) } }
                Slider("Exponente", lab.exponent, 1f..4f) { edit { s -> s.copy(exponent = (it * 10).roundToInt() / 10f) } }
                Slider("Límite", lab.limit, 0.2f..1f) { edit { s -> s.copy(limit = it) } }
            } }
        }
    }
}

@Composable
private fun RoomCard(lab: AudioLabSettings, edit: Edit) {
    EffectCard("Reverberación", lab.reverb, { edit { s -> s.copy(reverb = it) } }, { ReverbPicture(lab) }) {
        if (OndaraTheme.tier == PerformanceTier.MINIMAL) Label("La reverberación aumenta el uso del procesador.")
        Choices(RoomPreset.entries.map { it.label }, RoomPreset.entries.indexOfFirst { lab.room(it) == lab }) { i ->
            edit { it.room(RoomPreset.entries[i]) }
        }
        Slider("Mezcla", lab.mix) { edit { s -> s.copy(mix = it) } }
        Slider("Tamaño de sala", lab.roomSize) { edit { s -> s.copy(roomSize = it) } }
        Slider("Amortiguación", lab.damping) { edit { s -> s.copy(damping = it) } }
        Slider("Señal reverberada", lab.wet) { edit { s -> s.copy(wet = it) } }
        Slider("Señal directa", lab.dry) { edit { s -> s.copy(dry = it) } }
        Slider("Amplitud", lab.width) { edit { s -> s.copy(width = it) } }
        Slider("Retardo previo (ms)", lab.preDelayMs, 0f..120f) { edit { s -> s.copy(preDelayMs = it) } }
        Slider("Corte de graves (Hz)", lab.lowCutHz, 20f..1000f) { edit { s -> s.copy(lowCutHz = it) } }
    }
}

private fun speedText(speed: Float) = String.format(Locale.ROOT, "%.2f×", speed)
private fun roundedSpeed(speed: Float) = ((speed * 100).roundToInt() / 100f).coerceIn(0.1f, 8f)

@Composable
private fun SpeedCard(lab: AudioLabSettings, edit: Edit) {
    LabCard {
        Stage { SpeedPicture(lab) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Velocidad y tono", Modifier.weight(1f), style = OndaraTheme.type.bodyStrong)
            OndaraButton("−", { edit { it.copy(speed = roundedSpeed(it.rate - 0.05f)) } },
                modifier = Modifier.semantics { contentDescription = "Reducir velocidad" })
            Text(speedText(lab.rate), Modifier.padding(horizontal = 10.dp))
            OndaraIconButton(OndaraIcons.Add, "Aumentar velocidad", { edit { it.copy(speed = roundedSpeed(it.rate + 0.05f)) } })
        }
        val speeds = listOf(1f, 0.85f, 0.85f, 1.25f, 0.75f, 1.25f, 1.5f, 2f)
        val selected = speeds.indices.firstOrNull { i ->
            lab.rate == speeds[i] && lab.preservePitch == (i !in 1..3) && (!lab.preservePitch || lab.semitones == 0) &&
                (i !in 1..2 || lab.reverb == (i == 2))
        } ?: -1
        Choices(listOf("Normal", "Lento", "Lento + reverberación", "Acelerado", "0.75×", "1.25×", "1.5×", "2×"), selected) { i ->
            edit {
                val preset = it.copy(speed = speeds[i], preservePitch = i !in 1..3, semitones = 0)
                when (i) {
                    1 -> preset.copy(reverb = false)
                    2 -> preset.room(RoomPreset.HALL).copy(reverb = true)
                    else -> preset
                }
            }
        }
        Slider("Velocidad", log10(lab.rate), -1f..log10(8f), speedText(lab.rate)) { edit { s -> s.copy(speed = roundedSpeed(10f.pow(it))) } }
        SwitchRow("Preservar tono", lab.preservePitch) { edit { s -> s.copy(preservePitch = it) } }
        if (lab.preservePitch) Slider("Tono", lab.semitones.toFloat(), -12f..12f, "${lab.semitones} semitonos") { edit { s -> s.copy(semitones = it.roundToInt()) } }
        OndaraButton("Restablecer", { edit { it.copy(speed = 1f, semitones = 0, preservePitch = true) } }, style = ButtonStyle.TONAL)
    }
}

@Composable
private fun LabCard(content: @Composable ColumnScope.() -> Unit) {
    val surface = if (OndaraTheme.mochyChrome && OndaraTheme.colors.isDark) Color(0xFF1C1C1E) else OndaraTheme.colors.surface
    Column(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = 6.dp)
        .clip(RoundedCornerShape(26.dp)).background(surface).padding(14.dp), content = content)
}

@Composable
private fun Stage(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().height(132.dp).clip(RoundedCornerShape(18.dp)).background(Color(0xFF0E0E10))) { content() }
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun EffectCard(title: String, enabled: Boolean, change: (Boolean) -> Unit, picture: @Composable () -> Unit,
    controls: @Composable ColumnScope.() -> Unit) {
    LabCard {
        Stage(picture)
        SwitchRow(title, enabled, change)
        AnimatedVisibility(enabled, enter = expandVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(220, 60)),
            exit = shrinkVertically(spring(dampingRatio = 1f, stiffness = Spring.StiffnessMedium)) + fadeOut(tween(140))) {
            Column(content = controls)
        }
    }
}

@Composable
private fun SwitchRow(title: String, enabled: Boolean, change: (Boolean) -> Unit) {
    SettingRow(title) {
        OndaraSwitch(enabled, change, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = title })
    }
}

@Composable
private fun Choices(labels: List<String>, selected: Int, choose: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label -> OndaraChip(label, i == selected, { choose(i) }, Modifier.heightIn(min = 48.dp)) }
    }
}

@Composable
private fun Slider(label: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f,
    display: String = String.format(Locale.ROOT, "%.2f", value), change: (Float) -> Unit) {
    Label("$label · $display")
    OndaraValueSlider(value, change, range, modifier = Modifier.heightIn(min = 48.dp), description = label)
}

@Composable
private fun labVolumePosition(): Float {
    val context = androidx.compose.ui.platform.LocalContext.current
    return produceState(1f, context) {
        val manager = context.getSystemService(android.media.AudioManager::class.java) ?: return@produceState
        fun refresh() {
            val stream = android.media.AudioManager.STREAM_MUSIC
            value = manager.getStreamVolume(stream).toFloat() / manager.getStreamMaxVolume(stream).coerceAtLeast(1)
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) = refresh()
        }
        androidx.core.content.ContextCompat.registerReceiver(context, receiver,
            android.content.IntentFilter("android.media.VOLUME_CHANGED_ACTION"), androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
        awaitDispose { context.unregisterReceiver(receiver) }
    }.value
}
