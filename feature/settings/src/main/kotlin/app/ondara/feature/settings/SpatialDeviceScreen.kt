package app.ondara.feature.settings

import android.media.MediaCodecList
import androidx.compose.runtime.*
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.ui.Nav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun SpatialDeviceScreen(onNavigate: (Nav) -> Unit, vm: AudioEffectsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val types by produceState<Set<String>?>(null) {
        value = withContext(Dispatchers.IO) {
            runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
                .flatMap { it.supportedTypes.asList() }.map { it.lowercase() }.toSet() }.getOrDefault(emptySet())
        }
    }
    SpatialDeviceContent(state.effects.system.available, types, onNavigate)
}

@Composable
internal fun SpatialDeviceContent(spatial: Boolean, types: Set<String>?, onNavigate: (Nav) -> Unit) {
    fun status(available: Boolean?) = when (available) {
        true -> "Disponible"
        false -> "No disponible"
        null -> "Consultando…"
    }
    ScreenScaffold("Audio espacial de Android", onBack = { onNavigate(Nav.Back) }) {
        item { SettingRow("Espacializador en esta salida", subtitle = status(spatial)) }
        item { SectionTitle("Decodificadores del dispositivo") }
        item { SettingRow("Dolby Atmos · E-AC3 JOC", subtitle = status(types?.contains("audio/eac3-joc"))) }
        item { SettingRow("AC-4", subtitle = status(types?.contains("audio/ac4"))) }
    }
}
