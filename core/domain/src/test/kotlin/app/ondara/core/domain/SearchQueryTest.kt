package app.ondara.core.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SearchQueryTest {
    @Test
    fun `normaliza minusculas, tildes y espacios`() {
        assertEquals("amor pro", SearchQuery.collapse("  amor   pro "))
        assertEquals("cancion nandu", SearchQuery.normalize("  Canción   ÑANDÚ "))
        assertEquals("🔥 bad bunny", SearchQuery.normalize("🔥  Bad Bunny"))
    }

    @Test
    fun `la cache LRU desaloja al menos usado`() {
        val lru = LruMap<String, Int>(2)
        lru["a"] = 1
        lru["b"] = 2
        lru["a"]
        lru["c"] = 3
        assertNull(lru["b"])
        assertEquals(1, lru["a"])
        assertEquals(2, lru.size)
    }
}
