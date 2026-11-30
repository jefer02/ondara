package app.ondara.core.domain.audio.engine

/**
 * Control de volumen que ofrece una salida. Los dB se expresan en `Double`; el DAC trabaja en 1/256 dB
 * ([VolumeDb.toUac]).
 */
sealed interface VolumeControl {
    /** Feature Unit del DAC. [maxDb] > 0 permite preamplificar **en el DAC** sin perder bit-perfect. */
    data class Hardware(
        val minDb: Double,
        val maxDb: Double,
        val resolutionDb: Double,
        val hasMute: Boolean,
    ) : VolumeControl {
        val allowsPositiveGain: Boolean get() = maxDb > 0.0
    }

    /** Volumen en `double` con dither. Rompe el bit-perfect por debajo de 0 dB. */
    data class SoftwareHQ(val minDb: Double = -100.0, val maxDb: Double = 0.0, val stepDb: Double = 0.5) : VolumeControl

    /** Volumen del sistema (altavoz, cable, Bluetooth): Ondara no lo duplica. */
    data object System : VolumeControl

    /** Sin volumen: se controla en el amplificador o en el DAC. Conserva bit-perfect. */
    data object Fixed : VolumeControl
}

enum class VolumePreference { HARDWARE, SOFTWARE_HQ, FIXED }

/** Dónde se aplica la preamplificación. AUTO = por hardware si el `RANGE` del DAC lo permite, si no digital. */
enum class PreampTarget { AUTO, HARDWARE, DIGITAL }

/**
 * Preamplificador de v7. [gainDb] en −20..+12 dB (los ajustes guardados conservan la precisión de 0,1 dB). Con ganancia > 0 dB en digital, el limitador
 * true-peak se activa siempre ([limiterCeilingDbtp], −3..−0,1 dBTP).
 */
data class PreampConfig(
    val gainDb: Double = 0.0,
    val target: PreampTarget = PreampTarget.AUTO,
    val limiterCeilingDbtp: Double = DEFAULT_CEILING_DBTP,
    /** Resta la ganancia máxima positiva de la curva del EQ (como en v5). */
    val autoFromEq: Boolean = true,
) {
    val isNeutral: Boolean get() = gainDb == 0.0

    fun normalized(): PreampConfig = copy(
        gainDb = (Math.round(gainDb.coerceIn(MIN_DB, MAX_DB) * 10.0) / 10.0),
        limiterCeilingDbtp = limiterCeilingDbtp.coerceIn(MIN_CEILING_DBTP, MAX_CEILING_DBTP),
    )

    companion object {
        const val MIN_DB = -20.0
        const val MAX_DB = 12.0
        const val DEFAULT_CEILING_DBTP = -1.0
        const val MIN_CEILING_DBTP = -3.0
        const val MAX_CEILING_DBTP = -0.1
    }
}

enum class ReplayGainMode { OFF, TRACK, ALBUM }

enum class DitherMode { AUTO, TPDF, TPDF_SHAPED, OFF }

enum class SrcQuality { HIGH, VERY_HIGH }

enum class DsdMode { DOP, NATIVE, PCM }

/** Modo pedido por el usuario para una salida (lo que la salida ofrece depende de [OutputKind]). */
enum class RequestedMode { BIT_PERFECT, DIRECT_AUTO, PROCESSED_HQ, SYSTEM }

/** Configuración del motor para **una** salida (DAC concreto, altavoz, cable o dispositivo BT). */
data class OutputConfig(
    val mode: RequestedMode,
    val volume: VolumePreference = VolumePreference.HARDWARE,
    val preamp: PreampConfig = PreampConfig(),
    val replayGain: ReplayGainMode = ReplayGainMode.OFF,
    val replayGainPreampDb: Double = 0.0,
    val srcQuality: SrcQuality = SrcQuality.VERY_HIGH,
    /** Mantener la frecuencia del DAC entre pistas (se re-muestrea y se avisa). */
    val fixedSampleRateHz: Int? = null,
    val dither: DitherMode = DitherMode.AUTO,
    val dsd: DsdMode = DsdMode.DOP,
    val bufferMs: Int = 150,
    val urbsInFlight: Int = 8,
    val urbDurationMs: Int = 2,
    val useAndroidBitPerfectMixer: Boolean = false,
    val aaudioExclusive: Boolean = false,
    val autoUseDriver: Boolean = true,
    val safeStartVolumeDb: Double = -30.0,
) {
    companion object {
        fun defaultFor(kind: OutputKind): OutputConfig = when (kind) {
            OutputKind.USB_DAC -> OutputConfig(RequestedMode.BIT_PERFECT)
            OutputKind.SPEAKER, OutputKind.WIRED -> OutputConfig(RequestedMode.DIRECT_AUTO, volume = VolumePreference.FIXED)
            OutputKind.BLUETOOTH -> OutputConfig(RequestedMode.PROCESSED_HQ, volume = VolumePreference.FIXED, dsd = DsdMode.PCM)
        }
    }
}

/** Conversión dB ↔ unidades UAC (1/256 dB, `int16`). O(1). */
object VolumeDb {
    const val UAC_UNITS_PER_DB = 256.0

    /** UAC: 0x8000 = −∞ dB (silencio). */
    const val UAC_SILENCE = -0x8000

    fun toUac(db: Double): Int = Math.round(db * UAC_UNITS_PER_DB).toInt().coerceIn(-0x7FFF, 0x7FFF)

    fun fromUac(units: Int): Double = if (units == UAC_SILENCE) Double.NEGATIVE_INFINITY else units / UAC_UNITS_PER_DB

    fun dbToGain(db: Double): Double = Math.pow(10.0, db / 20.0)

    fun gainToDb(gain: Double): Double = 20.0 * Math.log10(gain)
}

/**
 * Identificador estable de una salida para guardar su configuración: `usb:VVVV:PPPP[:serie]`, `speaker`, `wired`,
 * `bt:<dirección o nombre>`.
 */
data class OutputKey(val kind: OutputKind, val id: String = "") {
    val value: String
        get() = when (kind) {
            OutputKind.SPEAKER -> "speaker"
            OutputKind.WIRED -> "wired"
            OutputKind.USB_DAC -> "usb:$id"
            OutputKind.BLUETOOTH -> "bt:$id"
        }

    companion object {
        fun usb(vendorId: Int, productId: Int, serial: String? = null): OutputKey {
            val base = "%04x:%04x".format(vendorId, productId)
            return OutputKey(OutputKind.USB_DAC, serial?.takeIf { it.isNotBlank() }?.let { "$base:$it" } ?: base)
        }

        fun parse(value: String): OutputKey? = when {
            value == "speaker" -> OutputKey(OutputKind.SPEAKER)
            value == "wired" -> OutputKey(OutputKind.WIRED)
            value.startsWith("usb:") -> OutputKey(OutputKind.USB_DAC, value.removePrefix("usb:"))
            value.startsWith("bt:") -> OutputKey(OutputKind.BLUETOOTH, value.removePrefix("bt:"))
            else -> null
        }
    }
}

/**
 * Configuración persistente del motor por salida y volumen recordado por DAC. Implementación en `:core:data`
 * (`files/audio_engine.json`). Las salidas sin entrada usan [OutputConfig.defaultFor].
 */
interface AudioEngineSettings {
    val configs: kotlinx.coroutines.flow.StateFlow<Map<OutputKey, OutputConfig>>

    /** Último volumen por hardware (dB) de cada DAC. */
    val dacVolumes: kotlinx.coroutines.flow.StateFlow<Map<OutputKey, Double>>

    fun configFor(key: OutputKey): OutputConfig = configs.value[key] ?: OutputConfig.defaultFor(key.kind)

    fun update(key: OutputKey, transform: (OutputConfig) -> OutputConfig)

    fun rememberDacVolume(key: OutputKey, db: Double)
}
