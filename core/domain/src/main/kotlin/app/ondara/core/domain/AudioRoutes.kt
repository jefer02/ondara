package app.ondara.core.domain

import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.BitPerfectState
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
}
