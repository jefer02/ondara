package app.ondara.core.domain

import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.BitPerfectState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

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

    /** Un DAC USB acaba de conectarse (para el aviso "DAC USB conectado: …"). */
    val connected: Flow<AudioOutputRoute>
}
