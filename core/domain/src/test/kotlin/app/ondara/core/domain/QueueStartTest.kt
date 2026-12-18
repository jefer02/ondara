package app.ondara.core.domain

import app.ondara.core.model.Song
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QueueStartTest {
    @Test
    fun `el primer puesto es uniforme en arranques independientes y consecutivos`() {
        val ids = List(10) { "pista-$it" }
        for (consecutive in listOf(false, true)) {
            val counts = IntArray(ids.size)
            val random = Random(923)
            var previous: String? = null
            repeat(100_000) {
                val first = QueueShuffler.firstIndex(ids, previous, random)
                val order = QueueShuffler.shuffledOrder(ids.size, first, random)
                val id = ids[order.first()]
                assertNotEquals(previous, id)
                if (consecutive) previous = id
                counts[order.first()]++
            }
            assertTrue(counts.all { it in 9_500..10_500 }, counts.contentToString())
        }
    }

    @Test
    fun `cero una dos y miles de pistas conservan cada ocurrencia sin tocar la lista`() {
        val random = Random(83)
        assertEquals(-1, QueueShuffler.firstIndex(emptyList(), null, random))
        assertEquals(0, QueueShuffler.firstIndex(listOf("a"), "a", random))
        assertEquals(1, QueueShuffler.firstIndex(listOf("a", "b"), "a", random))
        assertEquals(0, QueueShuffler.firstIndex(listOf("a", "b"), "b", random))
        assertEquals(2, QueueShuffler.firstIndex(listOf("a", "a", "b", "a"), "a", random))
        assertTrue(QueueShuffler.firstIndex(listOf("a", "a"), "a", random) in 0..1)
        val tracks = List(10_000) { Song((it % 13).toString(), "fila-$it") }
        val saved = tracks.toList()
        val index = QueueShuffler.firstIndex(tracks.map { it.id }, "0", random)
        val order = QueueShuffler.shuffle(tracks, index, random)
        assertNotEquals("0", order.first().id)
        assertEquals(saved.toSet(), order.toSet())
        assertEquals(saved, tracks)
    }

    @Test
    fun `A y B terminan tarde pero solo C llega al reproductor incluso si la lectura ignora cancelación`() = runTest {
        val requests = PendingPlayback()
        val release = CompletableDeferred<Unit>()
        val started = mutableListOf<String>()
        val jobs = listOf("A", "B", "C").map { name ->
            launch(start = CoroutineStart.UNDISPATCHED) {
                val result = requests.load {
                    if (name != "C") withContext(NonCancellable) { release.await() }
                    name
                }
                started.add(result)
            }
        }
        release.complete(Unit)
        jobs.forEach { it.join() }
        assertTrue(jobs[0].isCancelled && jobs[1].isCancelled)
        assertEquals(listOf("C"), started)
    }
}
