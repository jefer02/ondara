package app.ondara.core.domain.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/**
 * BS.1770-4 y EBU Tech 3342. Ventanas de 400 ms y 3 s, con salto de 100 ms.
 * El histograma de 0,1 LU conserva potencia y recuento para acotar memoria durante sesiones largas.
 * O(c · n · t + h · n / salto), con c canales, t taps del interpolador y h celdas del histograma.
 */
class LoudnessMeter(private val rate: Int, private val channels: Int) {
    private val shelf = weightingShelf(rate)
    private val highPass = weightingHighPass(rate)
    private val shelfState = Array(channels) { BiquadState() }
    private val highPassState = Array(channels) { BiquadState() }
    private val weights = DoubleArray(channels) { lane ->
        when {
            lane == 3 && channels >= 6 -> 0.0
            channels == 4 && lane >= 2 || channels in 5..6 && lane >= channels - 2 -> 1.41
            channels == 7 && lane in 5..6 -> 1.41
            channels >= 8 && lane in 6..7 -> 1.41
            else -> 1.0
        }
    }
    private val hop = (rate / 10).coerceAtLeast(1)
    private val energy = DoubleArray(30)
    private val integrated = Histogram()
    private val range = Histogram()
    private val truePeak = TruePeak(channels)
    private var total = 0L
    private var window = 0
    private var frames = 0
    private var block = 0.0
    var sequence = 0L
        private set
    var reading = LoudnessReading()
        private set

    fun reset() {
        shelfState.forEach { it.reset() }
        highPassState.forEach { it.reset() }
        energy.fill(0.0)
        integrated.clear()
        range.clear()
        truePeak.reset()
        total = 0
        window = 0
        frames = 0
        block = 0.0
        sequence++
        reading = LoudnessReading()
    }

    fun process(input: FloatArray, count: Int) {
        for (frame in 0 until count) {
            val offset = frame * channels
            for (lane in 0 until channels) {
                val x = input[offset + lane].toDouble()
                val k = highPassState[lane].process(shelfState[lane].process(x, shelf), highPass)
                block += weights[lane] * k * k
            }
            truePeak.process(input, offset)
            if (++frames == hop) finishHop()
        }
    }

    private fun finishHop() {
        energy[window] = block / hop
        window = (window + 1) % energy.size
        total++
        block = 0.0
        frames = 0
        val momentary = if (total >= 4) windowPower(4) else 0.0
        val shortTerm = if (total >= 30) windowPower(30) else 0.0
        integrated.add(momentary)
        range.add(shortTerm)
        reading = LoudnessReading(
            loudness(momentary).toFloat(), loudness(shortTerm).toFloat(),
            loudness(integrated.meanAbove(integrated.meanAbove(0.0) * 0.1)).toFloat(),
            if (total >= 30) range.spread() else Float.NaN,
            (20 * log10(truePeak.peak)).toFloat(),
        )
        sequence++
    }

    private fun windowPower(size: Int): Double {
        var sum = 0.0
        repeat(size) { sum += energy[(window + energy.size - it - 1) % energy.size] }
        return sum / size
    }

    private class Histogram {
        private val count = LongArray(1_001)
        private val power = DoubleArray(count.size)

        fun clear() {
            count.fill(0)
            power.fill(0.0)
        }

        fun add(value: Double) {
            val db = loudness(value)
            if (db < -70.0) return
            val index = bin(db)
            count[index]++
            power[index] += value
        }

        fun meanAbove(gate: Double): Double {
            var n = 0L
            var sum = 0.0
            for (i in bin(loudness(gate)) until count.size) {
                if (count[i] == 0L || power[i] / count[i] < gate) continue
                n += count[i]
                sum += power[i]
            }
            return if (n == 0L) 0.0 else sum / n
        }

        fun spread(): Float {
            val gate = meanAbove(0.0) * 0.01
            val from = bin(loudness(gate))
            var n = 0L
            for (i in from until count.size) if (included(i, gate)) n += count[i]
            if (n == 0L) return Float.NaN
            var cumulative = 0L
            var low = -1
            for (i in from until count.size) {
                if (!included(i, gate)) continue
                cumulative += count[i]
                if (low < 0 && cumulative >= 0.10 * n) low = i
                if (cumulative >= 0.95 * n) return (i - low) / 10f
            }
            return Float.NaN
        }

        private fun included(index: Int, gate: Double) = count[index] > 0 && power[index] / count[index] >= gate
        private fun bin(db: Double) = ((db + 70.0) * 10).toInt().coerceIn(count.indices)
    }

    private companion object {
        fun loudness(power: Double) = -0.691 + 10 * log10(power)

        fun weightingShelf(rate: Int): BiquadCoefficients {
            val k = tan(PI * 1681.974450955533 / rate)
            val q = 0.7071752369554196
            val h = 10.0.pow(3.999843853973347 / 20)
            val b = h.pow(0.4996667741545416)
            val a = 1 + k / q + k * k
            return BiquadCoefficients(
                (h + b * k / q + k * k) / a, 2 * (k * k - h) / a, (h - b * k / q + k * k) / a,
                2 * (k * k - 1) / a, (1 - k / q + k * k) / a,
            )
        }

        fun weightingHighPass(rate: Int): BiquadCoefficients {
            val k = tan(PI * 38.13547087602444 / rate)
            val q = 0.5003270373238773
            val a = 1 + k / q + k * k
            return BiquadCoefficients(1.0, -2.0, 1.0, 2 * (k * k - 1) / a, (1 - k / q + k * k) / a)
        }
    }
}

/** Interpolación FIR polifásica 4× con ventana Blackman. La fase 0 es la muestra original. */
private class TruePeak(channels: Int) {
    private val delay = Array(channels) { DoubleArray(TAPS) }
    private var cursor = 0
    var peak = 0.0
        private set

    fun reset() {
        delay.forEach { it.fill(0.0) }
        cursor = 0
        peak = 0.0
    }

    fun process(input: FloatArray, offset: Int) {
        for (lane in delay.indices) {
            val history = delay[lane]
            val value = input[offset + lane].toDouble()
            history[cursor] = value
            peak = maxOf(peak, abs(value))
            for (phase in phases) {
                var estimate = 0.0
                for (tap in phase.indices) estimate += phase[tap] * history[(cursor - tap) and (TAPS - 1)]
                peak = maxOf(peak, abs(estimate))
            }
        }
        cursor = (cursor + 1) and (TAPS - 1)
    }

    private companion object {
        const val TAPS = 32
        val phases = Array(3) { phase ->
            val coefficients = DoubleArray(TAPS) { tap ->
                val x = tap - (TAPS / 2 - 1) - (phase + 1) / 4.0
                val angle = 2 * PI * tap / (TAPS - 1)
                sin(PI * x) / (PI * x) * (0.42 - 0.5 * cos(angle) + 0.08 * cos(2 * angle))
            }
            val sum = coefficients.sum()
            DoubleArray(TAPS) { coefficients[it] / sum }
        }
    }
}
