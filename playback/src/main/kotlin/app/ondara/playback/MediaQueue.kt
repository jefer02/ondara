package app.ondara.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.ondara.core.domain.BuildFlowQueueUseCase
import app.ondara.core.domain.QueueShuffler
import app.ondara.core.model.Song
import java.util.IdentityHashMap
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Identidad por aparición, aunque dos filas compartan el mismo id de catálogo y la misma instancia de Song. */
private class Occurrence(val song: Song)

@OptIn(UnstableApi::class)
internal fun Song.queueItem(): MediaItem = toMediaItem().buildUpon().setTag(Occurrence(this)).build()

internal val MediaItem.queuedSong: Song? get() = (localConfiguration?.tag as? Occurrence)?.song

/** Solo la radio pedida expresamente puede extenderse con el ajuste de Flow desactivado. O(1). */
internal fun allowsFlow(song: Song?, enabled: Boolean, radio: Boolean, repeatMode: Int, exhaustedSeed: String?): Boolean =
    (enabled || radio) && repeatMode == Player.REPEAT_MODE_OFF && song != null && !song.isLocal && song.id != exhaustedSeed

/**
 * Una petición solo sirve para la aparición que la originó. Null indica una respuesta obsoleta,
 * lista vacía significa que se agotó esa semilla. O(n + m) para la cola y las recomendaciones.
 */
internal suspend fun Player.flowAdditions(seed: Song, build: BuildFlowQueueUseCase, enabled: () -> Boolean): List<Song>? {
    val initial = currentMediaItem ?: return null
    fun eligible() = enabled() && mediaItemCount - currentMediaItemIndex <= 2 && currentMediaItem == initial
    if (!eligible()) return null
    val existing = List(mediaItemCount) { getMediaItemAt(it).mediaId }
    val more = try {
        withContext(Dispatchers.IO) { build(seed, existing) }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyList()
    }
    currentCoroutineContext().ensureActive()
    if (!eligible()) return null
    val loaded = List(mediaItemCount) { getMediaItemAt(it).mediaId }.toHashSet()
    return more.filter { loaded.add(it.id) }
}

/** Construye los MediaItem y consulta las descargas fuera del hilo principal. O(n) pistas. */
@OptIn(UnstableApi::class)
internal suspend fun List<Song>.shuffleCandidates(offline: Boolean, caches: PlaybackCaches): List<MediaItem> =
    withContext(if (offline) Dispatchers.IO else Dispatchers.Default) {
        playableItems { song ->
            ensureActive()
            !offline || song.isLocal || caches.downloads.completeLength(song.id) > 0
        }
    }

/** Prepara la colección sin modificar la lista almacenada. O(n) tiempo y espacio. */
internal fun List<Song>.playableItems(available: (Song) -> Boolean): List<MediaItem> = mapNotNull { song ->
    if (song.id.isBlank() || !available(song)) null
    else song.queueItem().takeUnless { it.localConfiguration?.uri == Uri.EMPTY }
}

/**
 * La cola física es la única fuente del orden de reproducción, también para anterior y siguiente.
 * Media3 conserva la etiqueta local al trasladar una pista al reproductor del fundido.
 */
internal class MediaQueue(private val random: Random = Random.Default) {
    private var originalOrder: List<Any>? = null
    private var lastRandomStart: String? = null

    private val MediaItem.occurrence: Any get() = localConfiguration?.tag as? Occurrence ?: this

    /**
     * [selectedIndex] es nulo al pulsar Aleatorio en la colección. Si hay una fila elegida se
     * reproduce antes del resto. Instala la cola una sola vez. O(n) tiempo y espacio.
     */
    fun start(player: Player, items: List<MediaItem>, selectedIndex: Int?, shuffle: Boolean, touch: (String) -> Unit) {
        if (items.isEmpty()) return
        val first = selectedIndex?.coerceIn(items.indices) ?: QueueShuffler.firstIndex(items.map { it.mediaId }, lastRandomStart, random)
        val ordered = if (shuffle) QueueShuffler.shuffle(items, first, random) else items
        originalOrder = if (shuffle) items.map { it.occurrence } else null
        val id = items[first].mediaId
        if (selectedIndex == null) lastRandomStart = id
        touch(id)
        if (player.shuffleModeEnabled) player.shuffleModeEnabled = false
        player.setMediaItems(ordered, if (shuffle) 0 else first, 0)
        player.prepare()
        player.play()
    }

    /** Mantiene la ventana, posición y estado de la pista actual. O(n) tiempo y espacio. */
    fun toggle(player: Player): Boolean {
        val count = player.mediaItemCount
        val current = player.currentMediaItemIndex
        val items = List(count, player::getMediaItemAt)
        val saved = originalOrder
        originalOrder = if (saved == null) items.map { it.occurrence } else null
        if (count < 2 || current !in items.indices) return saved == null
        val order = if (saved == null) QueueShuffler.shuffledOrder(count, current, random) else restore(items, saved)
        val target = order.indexOf(current)
        val rest = buildList(count - 1) { for (i in order) if (i != current) add(items[i]) }
        if (current != 0) player.moveMediaItem(current, 0)
        player.replaceMediaItems(1, count, rest)
        if (target != 0) player.moveMediaItem(0, target)
        return saved == null
    }

    /**
     * Orden previo a Aleatorio como posiciones de la cola física actual (para guardarlo), o `null` sin Aleatorio.
     * Las filas retiradas se omiten. O(n).
     */
    fun originalPositions(player: Player): List<Int>? {
        val saved = originalOrder ?: return null
        val positions = IdentityHashMap<Any, Int>(player.mediaItemCount)
        for (i in 0 until player.mediaItemCount) positions[player.getMediaItemAt(i).occurrence] = i
        return saved.mapNotNull { positions[it] }
    }

    /** Vuelve a instalar el orden previo a Aleatorio de una cola restaurada ([items] en su orden físico). O(n). */
    fun restoreOriginal(items: List<MediaItem>, positions: List<Int>?) {
        originalOrder = positions?.mapNotNull { items.getOrNull(it)?.occurrence }
    }

    /** Instala una cola guardada, en pausa y sin preparar (el audio se pide al pulsar reproducir). O(n). */
    fun restore(player: Player, saved: QueueSnapshot) {
        val items = saved.songs.map(Song::queueItem)
        player.playWhenReady = false
        player.setMediaItems(items, saved.currentIndex, saved.positionMs)
        player.repeatMode = saved.repeatMode
        restoreOriginal(items, saved.originalOrder)
    }

    /** Estado actual de la cola para guardarlo. O(n). */
    fun snapshot(player: Player, songs: List<Song>, shuffle: Boolean, context: app.ondara.core.model.PlaybackContext?, radio: Boolean) =
        QueueSnapshot(songs, player.currentMediaItemIndex, player.currentPosition, player.repeatMode, shuffle, originalPositions(player), context, radio)

    /** Omite las filas retiradas y deja las añadidas manualmente o por Flow al final. O(n + m) para ambas listas. */
    private fun restore(items: List<MediaItem>, saved: List<Any>): IntArray {
        val positions = IdentityHashMap<Any, Int>(items.size)
        items.forEachIndexed { i, item -> positions[item.occurrence] = i }
        val order = IntArray(items.size)
        val used = BooleanArray(items.size)
        var next = 0
        for (occurrence in saved) {
            val i = positions.remove(occurrence) ?: continue
            order[next++] = i
            used[i] = true
        }
        for (i in items.indices) if (!used[i]) order[next++] = i
        return order
    }
}
