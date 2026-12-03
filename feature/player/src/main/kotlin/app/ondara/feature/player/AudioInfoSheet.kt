package app.ondara.feature.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.model.BitPerfectState
import app.ondara.core.model.QualityBadge
import app.ondara.core.model.Song
import app.ondara.core.model.badgeFor
import java.text.NumberFormat
import java.util.Locale

/**
 * Hoja "Información de audio" que abre la insignia: separa lo que dice la **fuente** de lo que ocurre en la
 * **salida**, para que nunca parezca que la insignia garantiza una ruta bit a bit.
 */
@Composable
internal fun AudioInfoSheet(song: Song, info: AudioQualityInfo?, onSignalPath: (() -> Unit)?, onDismiss: () -> Unit) {
    OndaraSheet(onDismiss, title = "Información de audio") {
        if (onSignalPath != null) {
            SettingRow("Ruta de la señal", modifier = Modifier.semantics { contentDescription = "Ruta de la señal" },
                onClick = onSignalPath)
        }
        val rows = audioInfoRows(song, info)
        rows.forEach { (label, value) -> InfoRow(label, value) }
        Spacer(Modifier.height(OndaraTheme.spacing.md))
        Text(
            "La insignia describe el archivo de origen. Que la salida sea bit a bit depende del dispositivo y de la ruta de audio.",
            style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted,
            modifier = Modifier.padding(horizontal = OndaraTheme.spacing.lg),
        )
        Spacer(Modifier.height(OndaraTheme.spacing.lg))
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.lg, vertical = OndaraTheme.spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = OndaraTheme.type.body, color = OndaraTheme.colors.onMuted, maxLines = 1)
        Text(value, style = OndaraTheme.type.body, color = OndaraTheme.colors.onBackground, maxLines = 2)
    }
}

private const val UNKNOWN = "Desconocido"

/** Filas de la hoja, en orden; lógica pura para poder probarla. O(1). */
internal fun audioInfoRows(song: Song, info: AudioQualityInfo?): List<Pair<String, String>> {
    val source = info?.sourceName ?: if (song.isLocal) "En este dispositivo" else "YouTube Music"
    if (info == null) return listOf("Fuente" to source, "Formato" to "Aún no disponible")
    val badge = badgeFor(info)
    return buildList {
        add("Fuente" to source)
        info.providerId?.let { add("Proveedor" to it) }
        add("Calidad" to (badge?.label ?: "Con pérdida"))
        add("Códec" to info.codec)
        add("Bits" to bitsLabel(info))
        add("Frecuencia" to (info.sampleRateHz?.let { "${QualityBadge.formatKhz(it)} kHz" } ?: UNKNOWN))
        add("Bitrate" to bitrateLabel(info.bitrate))
        add("Canales" to (info.channels?.let(::channelsLabel) ?: UNKNOWN))
        info.decodedEncoding?.let { add("Decodificado" to it) }
        add("Salida" to (info.output?.let { "${routeLabel(it.kind)} · ${it.name}" } ?: UNKNOWN))
        info.output?.takeIf { it.kind == AudioRouteKind.USB_DAC }?.let { add("DAC USB" to dacLabel(it)) }
        add("Bit-perfect" to bitPerfectLabel(info.bitPerfect))
        add("Re-muestreo" to resampleLabel(info))
        if (info.dsdConverted) add("DSD" to "Convertido a PCM")
    }
}

private fun bitsLabel(info: AudioQualityInfo) =
    info.bitDepth?.let { if (it == 1) "1 (DSD)" else "$it bits" } ?: if (info.lossless) UNKNOWN else "— (códec con pérdida)"

private fun bitrateLabel(bitrate: Int) =
    bitrate.takeIf { it > 0 }?.let { "${NumberFormat.getIntegerInstance(Locale.forLanguageTag("es")).format(it / 1000)} kbps" } ?: UNKNOWN

private fun dacLabel(dac: AudioOutputRoute) = listOfNotNull(
    dac.name, dac.maxBitDepth?.let { "$it bits" }, dac.maxSampleRateHz?.let { "${QualityBadge.formatKhz(it)} kHz" },
).joinToString(" · ")

private fun resampleLabel(info: AudioQualityInfo) = when (info.resampled) {
    true -> "Sí, a ${QualityBadge.formatKhz(info.outputSampleRateHz ?: 0)} kHz"
    false -> "No"
    null -> "No verificable"
}

private fun channelsLabel(n: Int) = when (n) { 1 -> "Mono"; 2 -> "Estéreo"; else -> "$n canales" }

private fun routeLabel(kind: AudioRouteKind) = when (kind) {
    AudioRouteKind.SPEAKER -> "Altavoz"
    AudioRouteKind.WIRED -> "Auriculares por cable"
    AudioRouteKind.BLUETOOTH -> "Bluetooth"
    AudioRouteKind.USB_DAC -> "DAC USB"
    AudioRouteKind.OTHER -> "Otra salida"
}

internal fun bitPerfectLabel(state: BitPerfectState) = when (state) {
    BitPerfectState.BIT_PERFECT -> "Activo (confirmado por el sistema)"
    BitPerfectState.DIRECT -> "Directo al DAC"
    BitPerfectState.USB_DIRECT_BIT_PERFECT -> "Bit a bit (controlador propio)"
    BitPerfectState.RESAMPLED -> "No: el sistema re-muestrea"
    BitPerfectState.UNVERIFIABLE -> "No verificable"
}
