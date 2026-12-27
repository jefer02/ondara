package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import app.ondara.core.database.QueueDao
import app.ondara.core.database.QueueItemEntity
import app.ondara.core.database.QueueStateEntity
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** Almacenes locales que usa el controlador: pistas del dispositivo y cola guardada. */
@Singleton
class PlaybackStorage @Inject constructor(
    val localTracks: app.ondara.core.database.LocalTrackDao,
    val queue: QueueStore,
)

/** Cola instalada en el reproductor para la reanudación del sistema, o `null` si está vacía. O(n). */
@OptIn(UnstableApi::class)
internal fun Player.resumptionItems(): MediaSession.MediaItemsWithStartPosition? =
    if (mediaItemCount == 0) null
    else MediaSession.MediaItemsWithStartPosition(List(mediaItemCount, ::getMediaItemAt), currentMediaItemIndex, currentPosition)

/** Cola tal como se guarda: canciones en orden físico, sin enlaces de audio (caducan y se piden al reproducir). */
data class QueueSnapshot(
    val songs: List<Song>,
    val currentIndex: Int,
    val positionMs: Long,
    val repeatMode: Int,
    val shuffle: Boolean,
    /** Posiciones de [songs] en el orden previo a Aleatorio; `null` sin Aleatorio. */
    val originalOrder: List<Int>?,
    val context: PlaybackContext?,
    val radio: Boolean,
)

@Serializable
private data class StoredContext(val type: String, val title: String, val id: String? = null)

/**
 * Cola guardada en Room entre reinicios de la app. Guardar la cola entera es O(n) y solo ocurre cuando cambia; la
 * posición se actualiza aparte en O(1). Una cola vacía borra lo guardado.
 */
@Singleton
class QueueStore @Inject constructor(private val dao: QueueDao) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mutex = Mutex()

    suspend fun save(snapshot: QueueSnapshot) = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (snapshot.songs.isEmpty()) return@withLock dao.replace(emptyList(), null)
            val items = snapshot.songs.mapIndexed { i, song -> QueueItemEntity(i, json.encodeToString(Song.serializer(), song)) }
            dao.replace(items, snapshot.toState())
        }
    }

    suspend fun savePosition(index: Int, positionMs: Long, repeatMode: Int, shuffle: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock { dao.updatePosition(index, positionMs.coerceAtLeast(0), repeatMode, shuffle, System.currentTimeMillis()) }
    }

    /** Hay una cola guardada. O(1): solo mira la fila de estado, sin leer las canciones. */
    suspend fun hasSaved(): Boolean = withContext(Dispatchers.IO) { mutex.withLock { dao.state() != null } }

    /** Cola guardada, o `null` si no hay ninguna (o está dañada: entonces se ignora sin borrarla). */
    suspend fun load(): QueueSnapshot? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = dao.state() ?: return@withLock null
            val songs = dao.items().mapNotNull { runCatching { json.decodeFromString(Song.serializer(), it.json) }.getOrNull() }
            if (songs.isEmpty()) return@withLock null
            QueueSnapshot(
                songs = songs,
                currentIndex = state.currentIndex.coerceIn(songs.indices),
                positionMs = state.positionMs.coerceAtLeast(0),
                repeatMode = state.repeatMode,
                shuffle = state.shuffle,
                originalOrder = state.originalOrder?.split(',')?.mapNotNull { it.toIntOrNull() }?.filter { it in songs.indices },
                context = state.contextJson?.let { text ->
                    runCatching { json.decodeFromString(StoredContext.serializer(), text) }.getOrNull()?.let { PlaybackContext(it.type, it.title, it.id) }
                },
                radio = state.radio,
            )
        }
    }

    private fun QueueSnapshot.toState() = QueueStateEntity(
        currentIndex = currentIndex.coerceIn(songs.indices),
        positionMs = positionMs.coerceAtLeast(0),
        repeatMode = repeatMode,
        shuffle = shuffle,
        originalOrder = originalOrder?.joinToString(","),
        contextJson = context?.let { json.encodeToString(StoredContext.serializer(), StoredContext(it.type, it.title, it.id)) },
        radio = radio,
        updatedAt = System.currentTimeMillis(),
    )
}

/**
 * Cuándo guardar: la cola completa al cambiar (agrupando ráfagas en [QUEUE_DEBOUNCE_MS]), y la posición al pausar y
 * cada [TICK_MS] mientras suena. No guarda nada hasta [enable], para que el arranque (cola aún vacía) no borre la
 * cola que se va a restaurar. Se usa desde el hilo principal; las escrituras van a IO.
 */
internal class QueueSaver(
    private val scope: CoroutineScope,
    private val store: QueueStore,
    private val snapshot: () -> QueueSnapshot,
) {
    private var enabled = false
    private var queueJob: Job? = null
    private var tickJob: Job? = null

    fun enable() {
        enabled = true
    }

    fun queueChanged() {
        if (!enabled) return
        queueJob?.cancel()
        queueJob = scope.launch {
            delay(QUEUE_DEBOUNCE_MS)
            val current = snapshot()
            runCatching { store.save(current) }
        }
    }

    /** Repetición, Aleatorio o salto dentro de la misma cola: solo el estado. */
    fun stateChanged() {
        if (!enabled || queueJob?.isActive == true) return
        val current = snapshot()
        scope.launch { runCatching { store.savePosition(current.currentIndex, current.positionMs, current.repeatMode, current.shuffle) } }
    }

    fun playingChanged(playing: Boolean) {
        tickJob?.cancel()
        if (!enabled) return
        if (!playing) return stateChanged()
        tickJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                stateChanged()
            }
        }
    }

    companion object {
        const val TICK_MS = 10_000L
        const val QUEUE_DEBOUNCE_MS = 500L
    }
}
