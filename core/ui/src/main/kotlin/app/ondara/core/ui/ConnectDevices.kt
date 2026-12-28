package app.ondara.core.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.RemoteSession

/**
 * Abre el selector de dispositivos de Ondara Connect (este teléfono, Bluetooth y televisores con Ondara TV). La app lo
 * provee; si es `null` (pruebas, vistas previas) el mini-reproductor no muestra el botón y el reproductor abre el
 * selector de salida de audio del sistema, como antes.
 */
val LocalOpenDevices = staticCompositionLocalOf<(() -> Unit)?> { null }

/**
 * La música suena en otro aparato (Ondara Connect). La provee el reproductor mientras hay sesión; `null` (lo normal,
 * y siempre sin televisor) deja la interfaz como siempre.
 */
val LocalPlaybackDevice = compositionLocalOf<RemoteSession?> { null }

/**
 * Indicador tipo Spotify: icono de dispositivo y «Sonando en TV del dormitorio» en el color de acento. Tocarlo abre el
 * selector de dispositivos (cambiar a «Este teléfono» o desconectar). [compact] deja solo el nombre del aparato, como
 * el mini-reproductor de Spotify: en una línea estrecha «Sonando en …» se cortaba antes de decir dónde.
 */
@Composable
fun PlaybackDeviceLabel(
    device: RemoteSession,
    modifier: Modifier = Modifier,
    color: Color = OndaraTheme.colors.accent,
    compact: Boolean = false,
) {
    val open = LocalOpenDevices.current
    Row(
        modifier.then(if (open != null) Modifier.pressable(onClickLabel = "Cambiar de dispositivo", onClick = open) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OndaraIcons.Cast, null, tint = color, size = 14.dp)
        Spacer(Modifier.width(4.dp))
        val text = if (compact && !device.reconnecting) device.deviceName else device.label
        Text(text, style = OndaraTheme.type.caption, color = color, maxLines = 1)
    }
}

/** Botón de dispositivos: resaltado mientras la música suena en otro aparato. Sin selector no se muestra. */
@Composable
fun DevicesButton(size: Dp = 20.dp, tint: Color = LocalContentColor.current) {
    val open = LocalOpenDevices.current ?: return
    val device = LocalPlaybackDevice.current
    OndaraIconButton(
        OndaraIcons.Cast,
        device?.let { "${it.label}. Cambiar de dispositivo" } ?: DEVICES_LABEL,
        open,
        tint = if (device != null) OndaraTheme.colors.accent else tint,
        size = size,
    )
}
