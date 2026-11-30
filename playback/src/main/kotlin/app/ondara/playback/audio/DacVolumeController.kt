package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.VolumeControl
import app.ondara.core.domain.audio.engine.VolumeCurve
import app.ondara.core.domain.audio.engine.quantizeDb
import app.ondara.core.domain.audio.engine.safeStartDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Lo que el controlador necesita de una sesión USB abierta (en tests, un falso). */
internal interface DacVolumeTarget {
    val volumeControl: VolumeControl.Hardware?
    val deviceKey: OutputKey?

    /** Bloqueante. Devuelve el valor releído del DAC. */
    fun setVolumeDb(db: Double): Double?

    fun setMute(value: Boolean): Boolean?
}

/**
 * Estado del volumen del DAC. [userDb] es el nivel que eligió el usuario en la curva; [appliedDb] lo que el DAC
 * confirmó (usuario + [offsetDb] de preamp/ReplayGain por hardware, cuantizado a su resolución).
 */
internal data class DacVolumeState(
    val control: VolumeControl.Hardware? = null,
    val key: OutputKey? = null,
    val userDb: Double = Double.NEGATIVE_INFINITY,
    val offsetDb: Double = 0.0,
    val appliedDb: Double? = null,
    val muted: Boolean = false,
    val step: Int = 0,
    val maxStep: Int = 0,
)

/**
 * Volumen por hardware del DAC (sección 3.3).
 *
 * - **Arranque seguro**: al abrir la sesión de un DAC distinto del último, el nivel es
 *   `min(recordado, seguro)` ([safeStartDb]) y se escribe **antes** de que suene nada (la sesión abre en pausa).
 *   Mientras el DAC siga conectado, las reaperturas (seek, cambio de frecuencia) reaplican el nivel actual.
 * - **Coalescencia**: las escrituras van a un `StateFlow` que un único colector consume en [io]; si llegan pasos
 *   mientras una transferencia está en curso, solo se envía el último (no se inunda el bus con la tecla pulsada).
 * - **Recuerdo**: el nivel del usuario se guarda por DAC con un `debounce` de 1 s.
 *
 * O(s) por paso (s = segmentos de la curva), O(1) por escritura.
 */
@OptIn(FlowPreview::class)
internal class DacVolumeController(
    private val io: CoroutineScope,
    private val remembered: (OutputKey) -> Double?,
    private val safeDb: (OutputKey) -> Double,
    private val remember: (OutputKey, Double) -> Unit,
    val curve: VolumeCurve = VolumeCurve(),
) {
    private val _state = MutableStateFlow(DacVolumeState(maxStep = curve.maxStep))
    val state: StateFlow<DacVolumeState> = _state.asStateFlow()

    @Volatile
    private var target: DacVolumeTarget? = null
    private val pending = MutableStateFlow<Write?>(null)

    /** Cada escritura lleva un número para que dos peticiones con el mismo valor no se fundan en una. */
    private data class Write(val target: DacVolumeTarget, val db: Double, val serial: Long)

    private var serial = 0L

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val serialIo = kotlinx.coroutines.Dispatchers.IO.limitedParallelism(1)

    init {
        pending.filterNotNull().onEach { write ->
            val actual = runCatching { write.target.setVolumeDb(write.db) }.getOrNull()
            if (write.target === target) _state.update { it.copy(appliedDb = actual ?: it.appliedDb) }
        }.launchIn(io)
        _state.debounce(REMEMBER_DEBOUNCE_MS).onEach { s ->
            val key = s.key ?: return@onEach
            if (s.control != null && s.userDb.isFinite()) remember(key, s.userDb)
        }.launchIn(io)
    }

    /**
     * Sesión nueva (bloqueante: llamar en el hilo de Media3 al abrir, antes de reproducir). Devuelve el nivel
     * aplicado o `null` si el DAC no tiene volumen por hardware.
     */
    fun attach(session: DacVolumeTarget): Double? {
        target = session
        val control = session.volumeControl
        val key = session.deviceKey
        if (control == null) {
            _state.value = DacVolumeState(key = key, maxStep = curve.maxStep)
            return null
        }
        val previous = _state.value
        val user = if (key != null && key == previous.key && previous.control != null && previous.userDb.isFinite()) {
            previous.userDb
        } else {
            safeStartDb(key?.let(remembered), key?.let(safeDb) ?: DEFAULT_SAFE_DB, control)
        }
        val offset = if (key == previous.key) previous.offsetDb else 0.0
        val applied = runCatching { session.setVolumeDb(control.quantizeDb(user + offset)) }.getOrNull()
        _state.value = DacVolumeState(
            control = control, key = key, userDb = user, offsetDb = offset,
            appliedDb = applied, muted = false, step = curve.stepFor(user), maxStep = curve.maxStep,
        )
        return applied
    }

    /** La sesión se cerró (el DAC sigue conectado: se conserva el nivel para la próxima apertura). */
    fun detach(session: DacVolumeTarget) {
        if (target === session) target = null
    }

    /** El DAC se desconectó: la próxima conexión vuelve a pasar por el arranque seguro. */
    fun forget() {
        target = null
        _state.value = DacVolumeState(maxStep = curve.maxStep)
    }

    fun setStep(step: Int) {
        val s = _state.value
        if (s.control == null) return
        val clamped = step.coerceIn(0, curve.maxStep)
        if (clamped == 0) {
            setMuted(true)
            _state.update { it.copy(step = 0) }
            return
        }
        if (s.muted) setMuted(false)
        setUserDb(curve.dbAt(clamped))
    }

    fun adjust(delta: Int) = setStep(_state.value.step + delta)

    fun setUserDb(db: Double) {
        val s = _state.value
        val control = s.control ?: return
        val user = db.coerceIn(curve.minDb.coerceAtLeast(control.minDb), 0.0)
        _state.update { it.copy(userDb = user, step = curve.stepFor(user)) }
        send(control.quantizeDb(user + s.offsetDb))
    }

    /** Preamp y ReplayGain por hardware (de `planGain`): se suman al nivel del usuario dentro del rango del DAC. */
    fun setOffset(db: Double) {
        val s = _state.value
        if (s.offsetDb == db) return
        _state.update { it.copy(offsetDb = db) }
        val control = s.control ?: return
        if (s.userDb.isFinite()) send(control.quantizeDb(s.userDb + db))
    }

    fun setMuted(muted: Boolean) {
        val session = target ?: return
        if (_state.value.control?.hasMute != true) return
        _state.update { it.copy(muted = muted) }
        // En orden: dos pulsaciones seguidas de mute/desmute no pueden llegar al DAC al revés.
        io.launch(serialIo) { runCatching { session.setMute(muted) } }
    }

    private fun send(db: Double) {
        val session = target ?: return
        pending.value = Write(session, db, ++serial)
    }

    private companion object {
        const val REMEMBER_DEBOUNCE_MS = 1_000L
        const val DEFAULT_SAFE_DB = -30.0
    }
}
