package app.ondara.feature.playlist

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Los avisos de play y aleatorio explican por qué no suena nada. */
class EmptyPlaylistNoticeTest {
    @Test
    fun `mientras carga avisa de que esta cargando`() {
        assertEquals("Cargando la playlist…", emptyPlaylistNotice(likes = false, loading = true))
    }

    @Test
    fun `Tus me gusta invita a anadir canciones`() {
        assertEquals("Añade canciones a Tus me gusta", emptyPlaylistNotice(likes = true, loading = false))
    }

    @Test
    fun `una playlist vacia lo dice sin rodeos`() {
        assertEquals("Esta playlist está vacía", emptyPlaylistNotice(likes = false, loading = false))
    }
}
