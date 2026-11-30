package app.ondara.core.domain

import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.BitPerfectState
import kotlinx.coroutines.flow.StateFlow

enum class UsbAccessStatus { UNAVAILABLE, CAN_REQUEST, REQUESTING, DENIED, GRANTED }

/** Límites de salida PCM declarados por el dispositivo USB, independientemente de la ruta de Android. */
data class UsbPcmCapabilities(val maxBitResolution: Int, val maxSampleRateHz: Int?)

data class UsbDacAccessState(
    val routeId: Int? = null,
    val status: UsbAccessStatus = UsbAccessStatus.UNAVAILABLE,
    val capabilities: UsbPcmCapabilities? = null,
)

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

    /** Revalida un permiso que Android pudo conceder al abrir la app desde el selector USB. */
    fun refreshUsbAccess()

    /** Se llama tras la confirmación en la interfaz de Ondara. */
    fun requestUsbAccess(routeId: Int)
}
