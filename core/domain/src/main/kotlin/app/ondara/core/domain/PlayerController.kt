package app.ondara.core.domain

import app.ondara.core.model.EqualizerBand
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.model.StreamInfo
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job

/**
 * Fachada del reproductor para las pantallas (patrón Observer vía [StateFlow]).
 * La implementa `:playback`; los features solo conocen esta interfaz.
 */
interface PlayerController {
    val state: StateFlow<PlayerState>

    /** Una única selección pendiente para todas las pantallas que comparten el reproductor. */
    val pendingPlayback: PendingPlayback

    /** Formato de entrada de la pista actual si el reproductor lo conoce. */
    val streamInfo: StateFlow<StreamInfo?>

    /** Amplitud RMS del audio en curso, 0..1 (la usa el tema Neón para latir con el ritmo). */
    val amplitude: StateFlow<Float>

    /** Posición actual en ms; se consulta por frame, no se emite como flujo para no recomponer. */
    fun positionMs(): Long

    /** Emite la posición cada [periodMs] mientras haya suscriptores. */
    fun positionFlow(periodMs: Long = 250): Flow<Long>

    /** En aleatorio se sortea también la primera canción. [startIndex] se aplica al orden normal. */
    fun play(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false, context: PlaybackContext? = null)

    /** Toque de una fila con el aleatorio activo. Se conserva la fila y se baraja el resto. */
    fun playShuffledFrom(songs: List<Song>, startIndex: Int, context: PlaybackContext)
    fun playNext(song: Song)
    fun addToQueue(songs: List<Song>)
    fun togglePlayPause()

    /**
     * Pausa el reproductor de este aparato aunque haya una [PlaybackRedirect] activa (Ondara Connect lo usa cuando la
     * música ya suena en el televisor). Sin redirección equivale a pausar.
     */
    fun pauseHere() {
        if (state.value.isPlayingOrBuffering) togglePlayPause()
    }
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun skipToIndex(index: Int)
    fun moveQueueItem(from: Int, to: Int)
    fun removeQueueItem(index: Int)
    fun toggleShuffle()
    fun cycleRepeat()

    /** Salta [deltaMs] hacia delante (o atrás, si es negativo) dentro de la canción actual. */
    fun seekBy(deltaMs: Long)

    /** Arranca una radio a partir de [seed]: la reproduce y encola relacionadas. */
    fun startRadio(seed: Song)

    /** `null` o 0 cancela el temporizador. */
    fun setSleepTimer(minutes: Int?)

    fun equalizerBands(): List<EqualizerBand>
}

/** Una canción elegida individualmente inicia la misma cola extensible que un resultado de búsqueda. */
fun PlayerController.playSelectedSong(song: Song) = play(listOf(song))

/**
 * Serializa las selecciones que necesitan esperar datos o una animación antes de llamar a play.
 * Se usa en el hilo principal. Solo se cancela la carga hija, nunca el ámbito de la pantalla.
 * O(1) de estado. Una respuesta tardía, incluso si ignoró la cancelación, no puede iniciar otra cola.
 */
class PendingPlayback {
    private var pending: Job? = null

    suspend fun <T> load(block: suspend () -> T): T = coroutineScope {
        val request = coroutineContext.job
        cancel()
        pending = request
        try {
            block().also { ensureActive() }
        } finally {
            if (pending === request) pending = null
        }
    }

    fun cancel() {
        pending?.cancel()
        pending = null
    }
}
