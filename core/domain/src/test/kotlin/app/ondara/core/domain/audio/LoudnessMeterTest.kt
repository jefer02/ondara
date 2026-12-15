package app.ondara.core.domain.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

class LoudnessMeterTest {
    @Test
    fun `tono estereo de 997 Hz a menos 23 dBFS coincide con la referencia`() {
        for (rate in listOf(44_100, 48_000, 96_000)) {
            val meter = LoudnessMeter(rate, 2)
            tone(meter, rate, 997, -23.0, seconds = 4)
            val result = meter.reading
            assertEquals(-23.0, result.momentary.toDouble(), 0.1)
            assertEquals(-23.0, result.shortTerm.toDouble(), 0.1)
            assertEquals(-23.0, result.integrated.toDouble(), 0.1)
            assertEquals(-23.0, result.truePeak.toDouble(), 0.1)
        }
    }

    @Test
    fun `la puerta integrada excluye silencio y bloques 20 LU por debajo`() {
        val meter = LoudnessMeter(48_000, 2)
        tone(meter, 48_000, 997, -23.0, seconds = 10)
        tone(meter, 48_000, 997, -43.0, seconds = 10)
        tone(meter, 48_000, 997, -120.0, seconds = 6)
        assertEquals(-23.0, meter.reading.integrated.toDouble(), 0.25)
        assertTrue(meter.reading.momentary < -100f)
    }

    @Test
    fun `el caso 1 de EBU Tech 3342 separa dos mesetas 10 LU`() {
        val meter = LoudnessMeter(48_000, 2)
        tone(meter, 48_000, 1000, -20.0, seconds = 20)
        tone(meter, 48_000, 1000, -30.0, seconds = 20)
        assertEquals(10.0, meter.reading.range.toDouble(), 1.0)
    }

    @Test
    fun `el pico entre muestras se recupera mediante interpolacion 4x`() {
        val meter = LoudnessMeter(48_000, 2)
        tone(meter, 48_000, 12_000, -3.0, seconds = 1, phase = PI / 4)
        // La presión máxima de las muestras está en −6,01 dBFS y la onda alcanza −3 dBTP.
        assertEquals(-3.0, meter.reading.truePeak.toDouble(), 0.25)
        meter.reset()
        assertEquals(Float.NEGATIVE_INFINITY, meter.reading.truePeak)
    }

    private fun tone(meter: LoudnessMeter, rate: Int, frequency: Int, db: Double, seconds: Int, phase: Double = 0.0) {
        val buffer = FloatArray(rate * 2)
        val amplitude = 10.0.pow(db / 20)
        for (frame in 0 until rate) {
            val sample = (amplitude * sin(2 * PI * frequency * frame / rate + phase)).toFloat()
            buffer[2 * frame] = sample
            buffer[2 * frame + 1] = sample
        }
        repeat(seconds) { meter.process(buffer, rate) }
    }
}
