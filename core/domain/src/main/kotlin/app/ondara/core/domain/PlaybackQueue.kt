package app.ondara.core.domain

import app.ondara.core.model.Song

/** Comparaciones sobre la cola del reproductor, sin conocer su implementación. */
object PlaybackQueue {
    /**
     * `true` si [queue] contiene exactamente las mismas canciones que [songs], en cualquier orden.
     *
     * Sirve para saber si la lista abierta es la que suena (y así alternar el aleatorio sin
     * reiniciarla). Cada aparición de una misma canción cuenta por separado.
     *
     * Complejidad: O(n) tiempo y O(n) espacio.
     */
    fun matches(queue: List<Song>, songs: List<Song>): Boolean =
        queue.size == songs.size && queue.groupingBy(Song::id).eachCount() == songs.groupingBy(Song::id).eachCount()
}
