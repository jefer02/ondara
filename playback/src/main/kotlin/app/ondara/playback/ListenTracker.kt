package app.ondara.playback

import android.os.SystemClock
import app.ondara.core.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Cuenta una escucha real: [onListen] se llama una vez por aparición cuando la canción lleva sonando [MAX_MS] (30 s)
 * o la mitad de su duración, lo que llegue antes. Mide el tiempo que de verdad sonó (reloj de pared mientras
 * `isPlaying`), así que buscar hacia delante, la carga y las pausas no cuentan. Cada [start] empieza de cero: un salto
 * rápido no cuenta, y repetir una canción (repetir una, fundido automático) cuenta otra vez. Hilo principal.
 */
internal class ListenTracker(
    private val scope: CoroutineScope,
    private val now: () -> Long = SystemClock::elapsedRealtime,
    private val onListen: (Song) -> Unit,
) {
    private var song: Song? = null
    private var thresholdMs = MAX_MS
    private var playedMs = 0L
    private var since: Long? = null
    private var counted = false
    private var job: Job? = null

    /** Nueva aparición (o la misma que vuelve a empezar). [durationMs] ≤ 0 si aún no se conoce. */
    fun start(song: Song?, durationMs: Long, playing: Boolean) {
        job?.cancel()
        this.song = song
        playedMs = 0
        since = null
        counted = false
        thresholdMs = threshold(durationMs.takeIf { it > 0 } ?: song?.durationSec?.times(1000L) ?: 0)
        if (playing) playing(true)
    }

    fun playing(isPlaying: Boolean) {
        if (isPlaying) {
            if (since == null) since = now()
            schedule()
        } else {
            settle()
            job?.cancel()
        }
    }

    /** La duración real llega al preparar la pista: puede bajar el umbral de una canción corta. */
    fun durationKnown(durationMs: Long) {
        if (counted || durationMs <= 0) return
        thresholdMs = threshold(durationMs)
        if (since != null) schedule()
    }

    /** Tiempo sonado de la aparición actual. O(1). */
    fun playedMs(): Long = playedMs + (since?.let { now() - it } ?: 0)

    private fun settle() {
        since?.let { playedMs += now() - it }
        since = null
    }

    private fun schedule() {
        val current = song ?: return
        if (counted) return
        job?.cancel()
        job = scope.launch {
            delay((thresholdMs - playedMs()).coerceAtLeast(0))
            if (counted || song !== current || playedMs() < thresholdMs) return@launch
            counted = true
            onListen(current)
        }
    }

    companion object {
        const val MAX_MS = 30_000L

        fun threshold(durationMs: Long): Long = if (durationMs > 0) minOf(MAX_MS, durationMs / 2) else MAX_MS
    }
}
