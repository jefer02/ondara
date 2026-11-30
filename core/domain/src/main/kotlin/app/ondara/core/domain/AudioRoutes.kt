package app.ondara.core.domain

import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.BitPerfectState
import app.ondara.core.model.QualityBadge
import kotlinx.coroutines.flow.StateFlow

enum class UsbAccessStatus { UNAVAILABLE, CAN_REQUEST, REQUESTING, DENIED, GRANTED }

/** Límites de salida PCM declarados por el dispositivo USB, independientemente de la ruta de Android. */
data class UsbPcmCapabilities(val maxBitResolution: Int, val maxSampleRateHz: Int?)

data class UsbDacAccessState(
    val routeId: Int? = null,
    val status: UsbAccessStatus = UsbAccessStatus.UNAVAILABLE,
    val capabilities: UsbPcmCapabilities? = null,
)

/** Formato y diagnóstico del flujo isócrono propio. El formato se publica al confirmar PCM en el bus. */
data class UsbDirectState(
    val claimed: Boolean = false,
    val sampleRateHz: Int? = null,
    val bitDepth: Int? = null,
    val bitPerfect: Boolean = false,
    val volume: Float? = null,
    val muted: Boolean? = null,
    val underruns: Long = 0,
    val errors: Long = 0,
    val failure: String? = null,
    /** v7: volumen por hardware del DAC en dB (releído del Feature Unit) y su rango. */
    val volumeDb: Double? = null,
    val volumeRange: app.ondara.core.domain.audio.engine.VolumeControl.Hardware? = null,
    /** Paso de la curva perceptual (teclas del teléfono) y su máximo. */
    val volumeStep: Int = 0,
    val volumeMaxStep: Int = 0,
    /** Estadísticas del motor isócrono (v7). */
    val bufferFill: Float = 0f,
    val clockDriftPpm: Double? = null,
    val audioThreadLoad: Float? = null,
    /** Hash de lo enviado por USB frente al de lo decodificado (solo en bit-perfect). */
    val verification: app.ondara.core.domain.audio.engine.BitPerfectVerification =
        app.ondara.core.domain.audio.engine.BitPerfectVerification.NOT_CHECKED,
    val verifiedFrames: Long = 0,
    /** MD5 de STREAMINFO frente al PCM decodificado (solo FLAC entero desde el principio): verifica el decodificador. */
    val flacMd5: app.ondara.core.domain.audio.engine.BitPerfectVerification =
        app.ondara.core.domain.audio.engine.BitPerfectVerification.NOT_CHECKED,
    /** Frecuencia de la fuente si Ondara re-muestrea hacia [sampleRateHz] (el DAC no la admite o frecuencia fija). */
    val resampledFromHz: Int? = null,
) {
    val formatLabel: String?
        get() {
            val rate = sampleRateHz ?: return null
            val bits = bitDepth ?: return null
            val from = resampledFromHz ?: return "Controlador propio: directo al DAC · ${QualityBadge.formatKhz(rate)} kHz / $bits bits"
            return "Controlador propio: re-muestreado por Ondara · ${QualityBadge.formatKhz(from)} → ${QualityBadge.formatKhz(rate)} kHz / $bits bits"
        }
}

/**
 * Salidas de audio y DAC USB (v6). Lo implementa `:playback` con `AudioDeviceCallback` + `UsbManager`, y en
 * Android 14+ con `setPreferredMixerAttributes` para la ruta bit a bit.
 */
interface AudioRouteMonitor {
    /** Salida activa con más prioridad (BT > USB > cable > altavoz). */
    val route: StateFlow<AudioOutputRoute?>

    /** DAC USB conectado, si hay. */
    val usbDac: StateFlow<AudioOutputRoute?>

    /** Estado real de la ruta para la pista actual (solo BIT_PERFECT si el sistema lo confirmó). */
    val bitPerfect: StateFlow<BitPerfectState>

    /** Explicación del estado para Ajustes ("El DAC no ofrece bit-perfect para PCM 24 bits · 96 kHz"…), o `null`. */
    val bitPerfectNote: StateFlow<String?>

    /** Frecuencia del mezclador que el sistema confirmó para la pista actual, si se conoce. */
    val outputSampleRateHz: StateFlow<Int?>

    /** Android 14+: el sistema permite pedir un mezclador bit a bit. */
    val bitPerfectSupported: Boolean

    val usbAccess: StateFlow<UsbDacAccessState>

    val usbDirect: StateFlow<UsbDirectState>

    /**
     * v7: decisión del motor para la pista actual en la salida activa (`OutputPolicy.decide`) y la ruta de la señal
     * que muestra Ajustes > Motor de audio. Las publica la reproducción (sink USB o salida interna); `null` si
     * aún no hay pista.
     */
    val routeDecision: StateFlow<app.ondara.core.domain.audio.engine.RouteDecision?>
    val signalPath: StateFlow<app.ondara.core.domain.audio.engine.SignalPathReport?>

    /** Volumen normalizado al rango que declara la Feature Unit. */
    fun setUsbDirectVolume(volume: Float)

    /** Devuelve si la ruta propia debe consumir la tecla de volumen. */
    fun adjustUsbDirectVolume(steps: Int): Boolean

    fun setUsbDirectMute(muted: Boolean)

    /** Revalida un permiso que Android pudo conceder al abrir la app desde el selector USB. */
    fun refreshUsbAccess()

    /** Se llama tras la confirmación en la interfaz de Ondara. */
    fun requestUsbAccess(routeId: Int)
}
