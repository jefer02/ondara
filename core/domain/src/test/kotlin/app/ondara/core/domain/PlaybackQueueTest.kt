package app.ondara.core.domain

import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** El estado del aleatorio sabe si la lista abierta es la que está sonando. */
class PlaybackQueueTest {
    private fun song(id: String) = Song(id = id, title = id)

    private val songs = listOf(song("a"), song("b"), song("c"))

    @Test
    fun `misma lista en otro orden cuenta como la misma`() {
        assertTrue(PlaybackQueue.matches(listOf(song("c"), song("a"), song("b")), songs))
    }

    @Test
    fun `otra lista no cuenta`() {
        assertFalse(PlaybackQueue.matches(listOf(song("a"), song("b")), songs))
        assertFalse(PlaybackQueue.matches(listOf(song("a"), song("b"), song("d")), songs))
    }

    @Test
    fun `dos listas del mismo tamaño con distintos duplicados no son la misma cola`() {
        assertFalse(PlaybackQueue.matches(songs + song("a"), songs + song("b")))
        assertTrue(PlaybackQueue.matches(songs + song("a"), listOf(song("a")) + songs))
    }

    @Test
    fun `una cola vacia solo coincide con una lista vacia`() {
        assertTrue(PlaybackQueue.matches(emptyList(), emptyList()))
        assertFalse(PlaybackQueue.matches(emptyList(), songs))
    }
}
