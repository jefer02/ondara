package app.ondara.playback.audio

import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.model.BitPerfectState

/**
 * Lógica pura de salidas y DAC USB (v6 `usb-dac`), sin tipos de Android para probarla en la JVM. Los enteros son
 * los de `AudioDeviceInfo.TYPE_*` y `AudioFormat.ENCODING_*` (valores estables del SDK, copiados aquí).
 */
internal object UsbAudioLogic {
    // AudioDeviceInfo.TYPE_*
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_USB_DEVICE = 11
    const val TYPE_USB_HEADSET = 22
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27

    // AudioFormat.ENCODING_*
    const val ENCODING_PCM_16BIT = 2
    const val ENCODING_PCM_8BIT = 3
    const val ENCODING_PCM_FLOAT = 4
    const val ENCODING_PCM_24BIT_PACKED = 21
    const val ENCODING_PCM_32BIT = 22

    /** Profundidad declarada por una codificación PCM (float = -32, como en [AudioOutputRoute.bitDepths]). O(1). */
    fun encodingBits(encoding: Int): Int? = when (encoding) {
        ENCODING_PCM_8BIT -> 8
        ENCODING_PCM_16BIT -> 16
        ENCODING_PCM_24BIT_PACKED -> 24
        ENCODING_PCM_32BIT -> 32
        ENCODING_PCM_FLOAT -> -32
        else -> null
    }

    fun kindOf(type: Int): AudioRouteKind? = when (type) {
        TYPE_USB_DEVICE, TYPE_USB_HEADSET -> AudioRouteKind.USB_DAC
        TYPE_BLUETOOTH_A2DP, TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER -> AudioRouteKind.BLUETOOTH
        TYPE_WIRED_HEADPHONES, TYPE_WIRED_HEADSET -> AudioRouteKind.WIRED
        TYPE_BUILTIN_SPEAKER -> AudioRouteKind.SPEAKER
        else -> null
    }

    /**
     * `AudioDeviceInfo` → [AudioOutputRoute]. Listas vacías = el sistema no declara límites. El nombre del modelo
     * del teléfono que algunos sistemas ponen como `productName` del altavoz se descarta. O(r + e + c).
     */
    @Suppress("LongParameterList") // espejo 1:1 de los campos de AudioDeviceInfo
    fun routeOf(
        id: Int, type: Int, productName: String?, sampleRates: IntArray, encodings: IntArray, channelCounts: IntArray,
        phoneModel: String, manufacturer: String? = null, supportsBitPerfect: Boolean = false,
    ): AudioOutputRoute? {
        val kind = kindOf(type) ?: return null
        val name = productName?.takeIf { it.isNotBlank() && it != phoneModel } ?: when (kind) {
            AudioRouteKind.USB_DAC -> "DAC USB"
            AudioRouteKind.BLUETOOTH -> "Bluetooth"
            AudioRouteKind.WIRED -> "Auriculares con cable"
            AudioRouteKind.SPEAKER -> "Altavoz"
            AudioRouteKind.OTHER -> "Salida"
        }
        return AudioOutputRoute(
            id = id, kind = kind, name = name,
            sampleRatesHz = sampleRates.filter { it > 0 }.distinct().sorted(),
            bitDepths = encodings.toList().mapNotNull(::encodingBits).distinct().sortedBy { kotlin.math.abs(it) },
            channelCounts = channelCounts.filter { it > 0 }.distinct().sorted(),
            manufacturer = manufacturer?.takeIf(String::isNotBlank),
            supportsBitPerfect = supportsBitPerfect,
        )
    }

    /** Salida activa: Bluetooth > USB > cable > altavoz (la misma prioridad que los perfiles de EQ). O(d). */
    fun activeRoute(routes: List<AudioOutputRoute>): AudioOutputRoute? = routes.minByOrNull {
        when (it.kind) {
            AudioRouteKind.BLUETOOTH -> 0
            AudioRouteKind.USB_DAC -> 1
            AudioRouteKind.WIRED -> 2
            AudioRouteKind.SPEAKER -> 3
            AudioRouteKind.OTHER -> 4
        }
    }

    /** Formato PCM exacto de un `AudioTrack` o de un `AudioMixerAttributes`. */
    data class PcmFormat(val encoding: Int, val sampleRateHz: Int, val channelMask: Int)

    /** Una opción de `getSupportedMixerAttributes`: formato y si su comportamiento es `MIXER_BEHAVIOR_BIT_PERFECT`. */
    data class MixerOption(val format: PcmFormat, val bitPerfect: Boolean)

    /**
     * Mezclador bit a bit con **exactamente** el formato del `AudioTrack` (codificación, frecuencia y canales). Si no
     * existe, `null`: Ondara no pide otro formato, porque eso obligaría al sistema a convertir. O(m).
     */
    fun pickBitPerfectMixer(options: List<MixerOption>, track: PcmFormat): MixerOption? =
        options.firstOrNull { it.bitPerfect && it.format == track }

    /**
     * Estado real de la ruta (decisión 71: nunca afirmar sin confirmación).
     * - Sin Android 14, sin DAC, interruptor apagado o formato desconocido → `UNVERIFIABLE`.
     * - El sistema confirma un mezclador bit a bit con el formato de la pista → `BIT_PERFECT`.
     * - El sistema confirma un mezclador con otra frecuencia → `RESAMPLED`.
     * - Cualquier otro caso (sin mezclador compatible, sin confirmación todavía) → `UNVERIFIABLE`.
     */
    fun bitPerfectState(api34: Boolean, dac: Boolean, enabled: Boolean, track: PcmFormat?, confirmed: MixerOption?): BitPerfectState =
        when {
            !api34 || !dac || !enabled || track == null || confirmed == null -> BitPerfectState.UNVERIFIABLE
            confirmed.bitPerfect && confirmed.format == track -> BitPerfectState.BIT_PERFECT
            confirmed.format.sampleRateHz != track.sampleRateHz -> BitPerfectState.RESAMPLED
            else -> BitPerfectState.UNVERIFIABLE
        }
}
