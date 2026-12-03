// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · audiolab/mixer/MixerStrips.kt y MixerMeters.kt
package app.ondara.feature.settings.mixer

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.AudioEffectsState
import app.ondara.core.ui.Nav
import app.ondara.feature.settings.*
import kotlinx.coroutines.delay
import kotlin.math.log10

@Composable
fun MixerScreen(onNavigate: (Nav) -> Unit, vm: AudioEffectsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val peaks = remember { mutableStateOf(FloatArray(3)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.monitorMixer(true)
            try {
                while (true) {
                    peaks.value = vm.mixerPeaks()
                    delay(50)
                }
            } finally { vm.monitorMixer(false) }
        }
    }
    MixerContent(state.effects, { peaks.value }, vm::onEvent, onNavigate)
}

@Composable
internal fun MixerContent(effects: AudioEffectsState, peaks: () -> FloatArray, event: (AudioEffectsEvent) -> Unit, onNavigate: (Nav) -> Unit) {
    val s = effects.spatial
    ScreenScaffold("Mezclador", onBack = { onNavigate(Nav.Back) }) {
        item { EngineToggle("Procesamiento de audio", effects.enabled) { event(AudioEffectsEvent.Enable(it)) } }
        item { SectionTitle("Buses estéreo") }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Centro", "Laterales", "Maestro").forEachIndexed { index, title ->
                    val gain = when (index) { 0 -> s.centerGain; 1 -> s.sideGain; else -> s.masterGain }
                    val colors = OndaraTheme.colors
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(colors.surface).padding(8.dp)) {
                        Text(title, style = OndaraTheme.type.bodyStrong)
                        Canvas(Modifier.fillMaxWidth().height(148.dp).padding(vertical = 8.dp)) {
                            val db = 20f * log10(peaks()[index].coerceAtLeast(0.001f))
                            val level = (1f + db / 60f).coerceIn(0f, 1f)
                            for (bar in 0 until 24) {
                                val h = size.height / 24
                                drawRect(if (bar < level * 24) colors.accent else colors.surfaceHigh,
                                    Offset(0f, size.height - (bar + 1) * h), Size(size.width, h * 0.7f))
                            }
                        }
                        Text("${(gain * 100).toInt()} %", style = OndaraTheme.type.mono)
                        OndaraValueSlider(gain, { value ->
                            event(AudioEffectsEvent.Spatial(when (index) {
                                0 -> s.copy(centerGain = value)
                                1 -> s.copy(sideGain = value)
                                else -> s.copy(masterGain = value)
                            }))
                        }, 0f..1f, description = "Nivel de $title")
                    }
                }
            }
        }
        item { SectionTitle("Ranuras de efectos del bus maestro") }
        item { EngineToggle("Refuerzo de graves", effects.tone.bassBoost) { event(AudioEffectsEvent.Tone(effects.tone.copy(bassBoost = it))) } }
        item { EngineToggle("Cruce de canales", s.crossfeed) { event(AudioEffectsEvent.Spatial(s.copy(crossfeed = it))) } }
        item { EngineToggle("Amplitud estéreo", s.stereoWidth) { event(AudioEffectsEvent.Spatial(s.copy(stereoWidth = it))) } }
        item { SettingRow("Escenario 3D", onClick = { onNavigate(Nav.Stage) }) }
    }
}
