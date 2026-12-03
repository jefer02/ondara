// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · audiolab/AudioPassScreen.kt
package app.ondara.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.ui.Nav

@Composable
fun AudioPassScreen(onNavigate: (Nav) -> Unit, vm: AudioEngineViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val active = state.outputs.firstOrNull { it.active }
    var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val bluetooth = active?.key?.kind == OutputKind.BLUETOOTH
    val codec by produceState<String?>(null, active?.key, granted) {
        value = null
        if (bluetooth && granted && Build.VERSION.SDK_INT >= 33) observeBluetoothCodec(context).collect { value = it }
    }
    AudioPassContent(state, codec, bluetooth && Build.VERSION.SDK_INT >= 33 && !granted,
        { permission.launch(Manifest.permission.BLUETOOTH_CONNECT) }, onNavigate)
}

@Composable
internal fun OutputCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = 6.dp),
        shape = if (OndaraTheme.mochyChrome) RoundedCornerShape(26.dp) else OndaraTheme.shapes.large) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
    }
}

@Composable
internal fun AudioPassContent(state: AudioEngineUiState, codec: String?, needsPermission: Boolean,
    requestPermission: () -> Unit, onNavigate: (Nav) -> Unit) {
    val active = state.outputs.firstOrNull { it.active }
    ScreenScaffold("AudioPass", onBack = { onNavigate(Nav.Back) }) {
        item { OutputCard {
            Text("Salida activa", style = OndaraTheme.type.bodyStrong)
            Text(active?.name ?: "Sin identificar", style = OndaraTheme.type.display)
            Text(state.signal.headline, style = OndaraTheme.type.mono)
            if (active?.key?.kind == OutputKind.BLUETOOTH) {
                Text(codec ?: "Códec, frecuencia y bits sin comunicar", style = OndaraTheme.type.body)
                if (needsPermission) OndaraButton("Consultar enlace Bluetooth", requestPermission)
            }
        } }
        item { SettingRow("DAC USB y bit a bit", subtitle = "Acceso, formato y verificación", onClick = { onNavigate(Nav.UsbOutput) }) }
        item { SettingRow("Motor de audio", subtitle = "Configurar esta salida", onClick = { onNavigate(Nav.AudioEngine) }) }
        item { SignalPathPanel(state.signal) }
    }
}
