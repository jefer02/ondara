package app.ondara.playback.audio

import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GaplessTrimTest {
    private val frameBytes = 4

    /** Fotograma i = el entero i en 4 bytes: permite comprobar orden, pérdidas y duplicados. */
    private fun frames(from: Int, count: Int): ByteBuffer = ByteBuffer.allocate(count * frameBytes).apply {
        for (i in from until from + count) putInt(i)
        flip()
    }

    /** Pasa [total] fotogramas en trozos aleatorios con un "anillo USB" que acepta cantidades aleatorias. */
    private fun run(random: Random, total: Int, delay: Int, padding: Int, direct: Boolean): List<Int> {
        val trim = GaplessTrim(frameBytes, delay, padding)
        val out = mutableListOf<Int>()
        val send: (ByteBuffer) -> Boolean = { buffer ->
            val accept = random.nextInt(0, buffer.remaining() / frameBytes + 1)
            repeat(accept) { out += buffer.int }
            !buffer.hasRemaining()
        }
        var next = 0
        while (next < total) {
            val count = minOf(random.nextInt(1, 3_000), total - next)
            val source = frames(next, count)
            val input = if (direct) ByteBuffer.allocateDirect(source.remaining()).put(source).flip() as ByteBuffer else source
            var tries = 0
            while (!trim.process(input, send)) check(++tries < 10_000) { "no avanza" }
            assertTrue(!input.hasRemaining())
            next += count
        }
        assertTrue(trim.heldFrames <= padding)
        trim.discardTail()
        return out
    }

    @Test
    fun `recorta exactamente el retardo y el relleno con cualquier troceo y aceptacion parcial`() {
        val random = Random(42)
        repeat(200) { case ->
            val total = random.nextInt(1, 40_000)
            val delay = if (case % 5 == 0) 0 else random.nextInt(0, 3_000)
            val padding = if (case % 7 == 0) 0 else random.nextInt(0, 3_000)
            val out = run(random, total, delay, padding, direct = case % 2 == 0)
            val expected = (delay until (total - padding).coerceAtLeast(delay)).toList()
            assertEquals(expected, out, "caso $case: total=$total retardo=$delay relleno=$padding")
        }
    }

    @Test
    fun `MP3 tipico 576 de retardo y 1152 de relleno`() {
        val out = run(Random(1), total = 44_100, delay = 576 + 529, padding = 1_152, direct = false)
        assertEquals(44_100 - 1_105 - 1_152, out.size)
        assertEquals(1_105, out.first())
        assertEquals(44_100 - 1_152 - 1, out.last())
    }
}
