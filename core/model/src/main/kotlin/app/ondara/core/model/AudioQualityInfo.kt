package app.ondara.core.model

/**
 * Calidad de lo que suena, de la fuente a la salida (v6, transparencia de calidad).
 *
 * Distingue cinco capas: lo que declara el archivo/proveedor ([codec], [bitDepth], [sampleRateHz]…), lo que se
 * recibió ([bitrate]), lo que salió del decodificador ([decodedEncoding]), lo que llega al dispositivo ([output])
 * y si la ruta es bit a bit ([bitPerfect]). La insignia (`badgeFor`) describe **solo la fuente**: nunca promete
 * que la salida sea bit-perfect.
 *
 * Sustituye al antiguo `StreamInfo` (se mantiene como alias para no romper llamadas existentes).
 */
data class AudioQualityInfo(
    /** Nombre corto del códec real del flujo ("FLAC", "ALAC", "Opus", "AAC"…), leído del `Format` de Media3. */
    val codec: String,
    /** bps; 0 si se desconoce (en lossless suele ser variable y solo informativo). */
    val bitrate: Int,
    val sampleRateHz: Int? = null,
    /** itag de YouTube, solo para diagnóstico. */
    val itag: Int? = null,
    /** El **códec** es sin pérdida (FLAC, ALAC, WAV/PCM, AIFF, APE, WavPack, TTA, DSD). */
    val lossless: Boolean = false,
    /** Profundidad de la fuente; `null` si el contenedor no la declara. */
    val bitDepth: Int? = null,
    val channels: Int? = null,
    /** De dónde viene: "YouTube Music", "En este dispositivo", "Navidrome"… */
    val sourceName: String? = null,
    /** Id del proveedor ([MusicProviderId]) o `null`. */
    val providerId: String? = null,
    /** Codificación PCM a la salida del decodificador ("PCM 16", "PCM 24", "PCM float", "DoP"). */
    val decodedEncoding: String? = null,
    /** Ruta de salida activa, si se conoce. */
    val output: AudioOutputRoute? = null,
    /** Frecuencia a la que el sistema mezcla/entrega; `null` si se desconoce. */
    val outputSampleRateHz: Int? = null,
    val bitPerfect: BitPerfectState = BitPerfectState.UNVERIFIABLE,
    /** Archivo DSD convertido a PCM (no DoP). */
    val dsdConverted: Boolean = false,
) {
    /** Hay re-muestreo comprobable: la salida tiene otra frecuencia que la fuente. */
    val resampled: Boolean?
        get() = if (sampleRateHz == null || outputSampleRateHz == null) null else sampleRateHz != outputSampleRateHz
}

/** Compatibilidad con el nombre de v5. */
typealias StreamInfo = AudioQualityInfo

/** Estado real de la ruta de salida. */
enum class BitPerfectState {
    /** Android 14+ confirmó `MIXER_BEHAVIOR_BIT_PERFECT` con el formato exacto de la pista. */
    BIT_PERFECT,

    /** Salida directa al dispositivo sin mezclador conocido, pero sin confirmación bit a bit (p. ej. driver propio). */
    DIRECT,

    /** El sistema entrega a otra frecuencia o formato que la fuente. */
    RESAMPLED,

    /** No hay forma de saberlo (lo normal fuera de Android 14+ con DAC USB). */
    UNVERIFIABLE,

    /** El controlador propio confirmó PCM entero sin transformación de las muestras. */
    USB_DIRECT_BIT_PERFECT,
}

enum class AudioRouteKind { SPEAKER, WIRED, BLUETOOTH, USB_DAC, OTHER }

/**
 * Salida de audio con las capacidades que el sistema declara (`AudioDeviceInfo`). Las listas vacías significan
 * "desconocido", no "ninguna" (Android devuelve vacío cuando el dispositivo acepta cualquier valor).
 */
data class AudioOutputRoute(
    val id: Int,
    val kind: AudioRouteKind,
    val name: String,
    val sampleRatesHz: List<Int> = emptyList(),
    /** Profundidades PCM declaradas (16, 24, 32, 32 float = -32). */
    val bitDepths: List<Int> = emptyList(),
    val channelCounts: List<Int> = emptyList(),
    val manufacturer: String? = null,
    /** El sistema ofrece `MIXER_BEHAVIOR_BIT_PERFECT` para esta salida (Android 14+). */
    val supportsBitPerfect: Boolean = false,
) {
    val maxSampleRateHz: Int? get() = sampleRatesHz.maxOrNull()
    val maxBitDepth: Int? get() = bitDepths.maxOfOrNull { kotlin.math.abs(it) }
}

/** Insignia de calidad de la fuente (diseño propio de Ondara; no es el logotipo de la JAS). */
data class QualityBadge(val tier: Tier, val bitDepth: Int?, val sampleRateHz: Int?) {
    enum class Tier { HI_RES, LOSSLESS }

    /** "Hi-Res 24/96", "Lossless 16/44,1", "Hi-Res DSD64". */
    val label: String
        get() {
            val name = if (tier == Tier.HI_RES) "Hi-Res" else "Lossless"
            val rate = sampleRateHz?.let(::formatKhz)
            return when {
                bitDepth == 1 && sampleRateHz != null -> "$name DSD${sampleRateHz / DSD_BASE_HZ}"
                bitDepth != null && rate != null -> "$name $bitDepth/$rate"
                rate != null -> "$name $rate kHz"
                else -> name
            }
        }

    companion object {
        /** Frecuencia de DSD64 dividida entre 64: 44,1 kHz. */
        const val DSD_BASE_HZ = 44_100

        /** 44100 → "44,1"; 96000 → "96"; 176400 → "176,4". */
        fun formatKhz(hz: Int): String {
            val tenths = (hz + 50) / 100
            return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10},${tenths % 10}"
        }
    }
}

/**
 * Reglas de la insignia, O(1):
 * - **Hi-Res**: códec sin pérdida con ≥ 24 bits **o** > 48 kHz (DSD siempre es Hi-Res).
 * - **Lossless**: códec sin pérdida de calidad CD o similar (≤ 16 bits y ≤ 48 kHz, o profundidad desconocida).
 * - **Sin insignia**: cualquier códec con pérdida (MP3, AAC, Opus, Vorbis…), aunque tenga 320 kbps o 48 kHz.
 */
fun badgeFor(info: AudioQualityInfo?): QualityBadge? {
    if (info == null || !info.lossless || !isLosslessCodec(info.codec)) return null
    val bits = info.bitDepth
    val rate = info.sampleRateHz
    val dsd = info.codec.startsWith("DSD", ignoreCase = true) || bits == 1
    val hiRes = dsd || (bits != null && bits >= HI_RES_BITS) || (rate != null && rate > HI_RES_RATE_HZ)
    return QualityBadge(if (hiRes) QualityBadge.Tier.HI_RES else QualityBadge.Tier.LOSSLESS, if (dsd) 1 else bits, rate)
}

private const val HI_RES_BITS = 24
private const val HI_RES_RATE_HZ = 48_000

private val LOSSLESS_CODECS = setOf("FLAC", "ALAC", "WAV", "PCM", "AIFF", "APE", "WAVPACK", "WV", "TTA", "DSD", "DSF", "DFF", "WMA LOSSLESS")

/** Doble comprobación: un proveedor que marque `lossless` en un MP3 no consigue insignia. O(1). */
fun isLosslessCodec(codec: String): Boolean {
    val c = codec.uppercase()
    return c in LOSSLESS_CODECS || c.startsWith("PCM") || c.startsWith("DSD")
}
