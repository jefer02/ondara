package app.ondara.core.domain.audio.engine

import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer

/**
 * Motor de salida de audio de v7. Una implementación por tipo de destino: el driver USB propio (`:playback` +
 * `:core:usbdriver`) y las salidas internas a través de Android (`AudioTrack`/AAudio). JVM puro: los tests usan
 * motores simulados.
 *
 * Contrato:
 * - [open] fija el formato **exacto** que llegará por [write]. Devuelve el formato que de verdad acepta el destino
 *   (puede diferir si el destino exige re-muestreo; quien llama lo decide con [OutputPolicy]).
 * - [write] no bloquea: devuelve cuántos **fotogramas** completos aceptó (0 si el búfer está lleno).
 * - [close] es idempotente y devuelve el dispositivo al sistema.
 * - [state] refleja siempre el estado **real** (principio 7: honestidad en la UI).
 */
interface OutputEngine : AutoCloseable {
    val kind: OutputKind

    val state: StateFlow<OutputState>

    fun capabilities(): OutputCapabilities

    fun open(format: PcmFormat): OpenResult

    /** O(n) en bytes. [frames] contiene fotogramas enteros en el formato abierto. */
    fun write(frames: ByteBuffer): Int

    override fun close()
}

enum class OutputKind { USB_DAC, SPEAKER, WIRED, BLUETOOTH }

/**
 * Estado de la ruta, del más limpio al menos. Orden estable: la UI y los tests comparan con `<`.
 * - [BIT_PERFECT]: las muestras llegan al DAC idénticas a las decodificadas (driver propio o mezclador bit a bit).
 * - [DIRECT]: salida PCM directa del sistema a la frecuencia y profundidad de la fuente, sin mezclador.
 * - [PROCESSED]: Ondara procesa (preamp, EQ, SRC propio, volumen por software…) con la cadena de 64 bits.
 * - [SYSTEM]: Android mezcla y puede re-muestrear con su propio SRC.
 */
enum class OutputMode { BIT_PERFECT, DIRECT, PROCESSED, SYSTEM }

/** Codificación de las muestras en el bus o en el búfer. */
enum class SampleEncoding(val containerBytes: Int) {
    INT16(2),

    /** 24 bits en 3 bytes (`bSubslotSize = 3`). */
    INT24_PACKED(3),

    /** 24 bits alineados a la izquierda en 4 bytes (`bSubslotSize = 4`, `bBitResolution = 24`). */
    INT24_IN_32(4),
    INT32(4),
    FLOAT32(4),

    /** DSD sobre PCM v1.1: 24 bits en 3 o 4 bytes con marcadores 0x05/0xFA. */
    DOP(3),

    /** DSD nativo (formato RAW de UAC2), 1 bit por muestra empaquetado en bytes. */
    DSD_NATIVE(1),
}

/**
 * Formato PCM exacto. [validBits] son los bits útiles de la fuente (16 en un FLAC de 16 bits aunque viaje en 24).
 * Para DSD [sampleRateHz] es la frecuencia del portador PCM (176 400 para DSD64 en DoP).
 */
data class PcmFormat(
    val sampleRateHz: Int,
    val channels: Int,
    val encoding: SampleEncoding,
    val validBits: Int = when (encoding) {
        SampleEncoding.INT16 -> 16
        SampleEncoding.INT32, SampleEncoding.FLOAT32 -> 32
        SampleEncoding.DSD_NATIVE -> 1
        else -> 24
    },
) {
    val frameBytes: Int get() = channels * encoding.containerBytes
    val isDsd: Boolean get() = encoding == SampleEncoding.DOP || encoding == SampleEncoding.DSD_NATIVE
}

/** Lo que el destino puede reproducir sin que nadie re-muestree. */
data class OutputCapabilities(
    val sampleRatesHz: Set<Int>,
    /** Profundidad máxima en enteros (16, 24 o 32); 0 si el destino solo acepta float. */
    val maxIntegerBits: Int,
    val acceptsFloat: Boolean,
    val maxChannels: Int,
    val volume: VolumeControl,
    val supportsDop: Boolean = false,
    val supportsNativeDsd: Boolean = false,
    /** El destino entrega las muestras sin mezclador (driver propio, salida directa o mezclador bit a bit). */
    val exclusive: Boolean = false,
    /** Frecuencia del mezclador o del enlace Bluetooth, si el destino la impone. */
    val nativeSampleRateHz: Int? = null,
    val deviceName: String? = null,
    /** Contenedores enteros que ofrece el destino (en USB: uno por ajuste alternativo). Vacío = se deduce de [maxIntegerBits]. */
    val integerContainers: Set<SampleEncoding> = emptySet(),
)

sealed interface OpenResult {
    data class Opened(val format: PcmFormat) : OpenResult

    data class Unsupported(val reason: String) : OpenResult

    data class Failed(val reason: String) : OpenResult
}

/** Diagnóstico en vivo. Los contadores son acumulados desde [OutputEngine.open]. */
data class OutputState(
    val mode: OutputMode = OutputMode.SYSTEM,
    val format: PcmFormat? = null,
    val deviceName: String? = null,
    val verification: BitPerfectVerification = BitPerfectVerification.NOT_CHECKED,
    /** Nivel del búfer circular, 0..1. */
    val bufferFill: Float = 0f,
    val underruns: Long = 0,
    val transferErrors: Long = 0,
    /** Desviación del reloj del DAC frente al nominal (feedback asíncrono), en ppm. */
    val clockDriftPpm: Double? = null,
    /** Carga del hilo de audio (tiempo ocupado / tiempo real), 0..1. */
    val audioThreadLoad: Float? = null,
    val failure: String? = null,
)

enum class BitPerfectVerification {
    NOT_CHECKED,

    /** Hash de lo enviado por USB == hash de lo decodificado (y MD5 de STREAMINFO si es FLAC). */
    VERIFIED,
    MISMATCH,
}
