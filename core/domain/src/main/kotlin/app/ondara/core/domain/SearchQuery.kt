package app.ondara.core.domain

import java.text.Normalizer

/** Normalización de consultas de búsqueda (v5). */
object SearchQuery {
    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")

    /** Recorta y colapsa espacios repetidos (`amor  pro` → `amor pro`); es lo que se envía al servidor. O(n). */
    fun collapse(query: String): String = query.trim().replace(spaces, " ")

    /** Clave tolerante: minúsculas, sin tildes y espacios colapsados (`Canción  ` → `cancion`). O(n). */
    fun normalize(query: String): String =
        collapse(marks.replace(Normalizer.normalize(query, Normalizer.Form.NFD), "")).lowercase()
}

/**
 * Caché LRU acotada. `LinkedHashMap` en orden de acceso: `get` y `put` son **O(1)** amortizado y el
 * desalojo del menos usado también. No es segura entre hilos (se usa desde el hilo principal).
 */
class LruMap<K, V>(private val capacity: Int) {
    private val map = object : LinkedHashMap<K, V>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > capacity
    }

    operator fun get(key: K): V? = map[key]

    operator fun set(key: K, value: V) {
        map[key] = value
    }

    val size: Int get() = map.size
}
