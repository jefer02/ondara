package app.ondara.playback.audio

import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CleanDspStageTest {
    /** Doble de la cadena: cada fotograma (un `Int`) sale dos veces (×2 de frecuencia) y la cola son [tail] `-1`. */
    private class TwiceRate(var tail: Int = 5) : DspPort {
        var resets = 0
        private var pendingTail = tail

        override fun process(input: ByteBuffer, output: ByteBuffer): Int {
            var frames = 0
            while (input.remaining() >= 4) {
                val value = input.int
                output.putInt(value).putInt(value)
                frames += 2
            }
            return frames
        }

        override fun drain(output: ByteBuffer): Int {
            val frames = minOf(pendingTail, output.remaining() / 4)
            repeat(frames) { output.putInt(-1) }
            pendingTail -= frames
            return frames
        }

        override fun reset() {
            resets++
            pendingTail = tail
        }

        override fun close() = Unit
    }

    private fun frames(from: Int, count: Int): ByteBuffer =
        ByteBuffer.allocateDirect(count * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .apply { for (i in from until from + count) putInt(i) }.flip() as ByteBuffer

    /** Sink de Media3 simulado: acepta una parte al azar y exige el mismo búfer hasta consumirlo. */
    private class FakeSink(private val random: Random?) {
        val out = mutableListOf<Int>()
        val times = mutableListOf<Pair<Long, Int>>()
        private var current: ByteBuffer? = null

        val write: (ByteBuffer, Long) -> Boolean = { buffer, timeUs ->
            if (current !== buffer) {
                current = buffer
                times += timeUs to out.size
            }
            val accept = random?.nextInt(0, buffer.remaining() / 4 + 1) ?: (buffer.remaining() / 4)
            repeat(accept) { out += buffer.int }
            val done = !buffer.hasRemaining()
            if (done) current = null
            done
        }
    }

    private fun play(stage: CleanDspStage, sink: FakeSink, random: Random, total: Int, startUs: Long = 0) {
        var next = 0
        while (next < total) {
            val count = minOf(random.nextInt(1, 2_500), total - next)
            val input = frames(next, count)
            val timeUs = startUs + next * 1_000_000L / IN_RATE
            var tries = 0
            while (!stage.handle(input, timeUs, sink.write)) check(++tries < 100_000) { "no avanza" }
            next += count
        }
        var tries = 0
        while (!stage.drain(sink.write)) check(++tries < 100_000) { "no drena" }
    }

    @Test
    fun `entrega todo en orden con colas del SRC y recorte gapless con cualquier aceptacion parcial`() {
        val random = Random(7)
        repeat(60) { case ->
            val total = random.nextInt(1, 20_000)
            val delay = if (case % 3 == 0) 0 else random.nextInt(0, 2_000)
            val padding = if (case % 4 == 0) 0 else random.nextInt(0, 2_000)
            val port = TwiceRate()
            val stage = CleanDspStage(port, 4, 4, IN_RATE, OUT_RATE, delay, padding)
            val sink = FakeSink(random)
            play(stage, sink, random, total)
            val kept = (delay until (total - padding).coerceAtLeast(delay)).flatMap { listOf(it, it) }
            assertEquals(kept + List(port.tail) { -1 }, sink.out, "caso $case")
            assertFalse(stage.hasPending)
        }
    }

    @Test
    fun `marcas de tiempo continuas a la frecuencia de salida y salto solo en una discontinuidad real`() {
        val stage = CleanDspStage(TwiceRate(tail = 0), 4, 4, IN_RATE, OUT_RATE)
        val sink = FakeSink(null)
        assertTrue(stage.handle(frames(0, 1_000), 1_000_000, sink.write))
        assertTrue(stage.handle(frames(1_000, 1_000), 1_000_000 + 1_000 * 1_000_000L / IN_RATE + 150_000, sink.write))
        assertTrue(stage.drain(sink.write))
        for ((timeUs, offset) in sink.times) assertEquals(1_000_000 + offset * 1_000_000L / OUT_RATE, timeUs)

        stage.flush()
        val jumped = FakeSink(null)
        assertTrue(stage.handle(frames(0, 1_024), 0, jumped.write))
        assertTrue(stage.handle(frames(1_024, 1_024), 5_000_000, jumped.write))
        assertTrue(stage.drain(jumped.write))
        assertEquals(0L, jumped.times.first().first)
        assertEquals(5_000_000L, jumped.times.last().first)
    }

    @Test
    fun `tras un seek no se recorta el retardo inicial y la cadena se reinicia`() {
        val port = TwiceRate(tail = 0)
        val stage = CleanDspStage(port, 4, 4, IN_RATE, OUT_RATE, encoderDelay = 100, encoderPadding = 0)
        val sink = FakeSink(null)
        assertTrue(stage.handle(frames(0, 200), 0, sink.write))
        assertEquals(200, sink.out.size)
        stage.flush()
        assertEquals(1, port.resets)
        val after = FakeSink(null)
        assertTrue(stage.handle(frames(500, 10), 0, after.write))
        assertEquals((500 until 510).flatMap { listOf(it, it) }, after.out)
    }

    @Test
    fun `dos pistas con relleno comparten SRC y reloj continuos`() {
        val port = TwiceRate(tail = 0)
        val stage = CleanDspStage(port, 4, 4, IN_RATE, OUT_RATE, encoderDelay = 2, encoderPadding = 3)
        val sink = FakeSink(null)
        assertTrue(stage.handle(frames(0, 10), 0, sink.write))
        assertTrue(stage.canContinue)
        stage.continueWith(encoderDelay = 1, encoderPadding = 2)
        assertTrue(stage.handle(frames(100, 10), 5_000_000L / IN_RATE, sink.write))
        assertTrue(stage.drain(sink.write))
        val expected = ((2..6).toList() + (101..107).toList()).flatMap { listOf(it, it) }
        assertEquals(expected, sink.out)
        assertEquals(0, port.resets)
        for ((pts, index) in sink.times) assertEquals(index * 1_000_000L / OUT_RATE, pts)
    }

    private companion object {
        const val IN_RATE = 44_100
        const val OUT_RATE = 88_200
    }
}
