package app.ondara.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.UsbAccessStatus
import app.ondara.core.domain.UsbDacAccessState
import java.math.BigDecimal

internal const val USB_ACCESS_EXPLANATION = "Permite el acceso USB para leer las capacidades del DAC y usar el controlador propio si lo activas."

/** Ofrece la lectura USB y, si Android la admite, la configuración de salida bit a bit. */
@Composable
fun UsbDacNotice(
    routes: AudioRouteMonitor,
    bitPerfectEnabled: Boolean,
    directEnabled: Boolean,
    onEnableBitPerfect: () -> Unit,
    onEnableDirect: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val connectedDac by routes.usbDac.collectAsStateWithLifecycle()
    val dac = connectedDac
    var dismissed by rememberSaveable(dac?.id) { mutableStateOf(false) }
    if (dac == null || dismissed) return

    val usbAccess by routes.usbAccess.collectAsStateWithLifecycle()
    val access = usbAccess.takeIf { it.routeId == dac.id }
    val canRequest = access?.status == UsbAccessStatus.CAN_REQUEST
    val openSettings = {
        dismissed = true
        onOpenSettings()
    }
    OndaraDialog(
        title = "DAC conectado: ${dac.name}",
        text = access?.description(),
        onDismiss = { dismissed = true },
        dismissText = "Cerrar",
        confirmText = if (canRequest) "Continuar" else "Ajustes USB",
        onConfirm = if (canRequest) ({ routes.requestUsbAccess(dac.id) }) else openSettings,
    ) {
        if (dac.supportsBitPerfect && !bitPerfectEnabled) {
            Text("Android admite la salida bit a bit para formatos compatibles.", color = OndaraTheme.colors.onMuted)
            OndaraButton(
                "Activar salida bit a bit",
                onClick = { if (routes.usbDac.value?.id == dac.id) onEnableBitPerfect() },
                style = ButtonStyle.TONAL,
            )
        }
        if (!directEnabled) {
            Text(DIRECT_USB_EXPLANATION, color = OndaraTheme.colors.onMuted)
            OndaraButton(
                "Activar controlador USB propio",
                onClick = {
                    if (routes.usbDac.value?.id == dac.id) {
                        onEnableDirect()
                        if (canRequest) routes.requestUsbAccess(dac.id)
                        dismissed = true
                    }
                },
                style = ButtonStyle.TONAL,
            )
        }
        if (canRequest) {
            OndaraButton("Ajustes USB", openSettings, style = ButtonStyle.GHOST)
        }
    }
}

internal fun UsbDacAccessState.description(): String {
    val pcm = capabilities
    if (pcm != null) {
        val rate = pcm.maxSampleRateHz?.let { hz ->
            val khz = BigDecimal.valueOf(hz.toLong(), 3).stripTrailingZeros().toPlainString().replace('.', ',')
            "Frecuencia máxima declarada: $khz kHz."
        }
            ?: "Los descriptores no indican la frecuencia."
        return "PCM declarado por el DAC: hasta ${pcm.maxBitResolution} bits. $rate"
    }
    return when (status) {
        UsbAccessStatus.UNAVAILABLE -> "No se encontró el dispositivo USB de esta salida."
        UsbAccessStatus.CAN_REQUEST -> USB_ACCESS_EXPLANATION
        UsbAccessStatus.REQUESTING -> "Esperando tu respuesta en el diálogo de Android."
        UsbAccessStatus.DENIED -> "Acceso USB no concedido. Puedes seguir usando la salida de audio de Android."
        UsbAccessStatus.GRANTED -> "Acceso USB concedido."
    }
}
