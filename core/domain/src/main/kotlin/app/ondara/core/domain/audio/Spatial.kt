package app.ondara.core.domain.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.tanh

/** Filtro paso bajo de un polo. O(1) por muestra. */
internal class OnePole(cutoffHz: Double, sampleRate: Double) {
    private val a = exp(-2 * PI * cutoffHz / sampleRate)
    private var y = 0.0
    fun process(x: Double): Double {
        y = (1 - a) * x + a * y
        return y
    }
}

/** Línea de retardo circular. O(1) por muestra, O(n) memoria. */
internal class DelayLine(maxSamples: Int) {
    private val buffer = DoubleArray(maxSamples.coerceAtLeast(1) + 1)
    private var write = 0
    fun push(x: Double) {
        buffer[write] = x
        write = (write + 1) % buffer.size
    }

    /** Muestra de hace [delay] muestras (0 = la última escrita). */
    fun tap(delay: Int): Double = buffer[(write - 1 - delay.coerceIn(0, buffer.size - 2) + buffer.size * 2) % buffer.size]
}

/**
 * Crossfeed estilo Bauer/BS2B: cada oído recibe el canal opuesto paso bajo (700 Hz) atenuado (de −10 dB
 * con amount 0 a −4 dB con amount 1). El retardo interaural (~0,23 ms) lo da el retardo de grupo del
 * filtro de un polo, como en BS2B; un retardo explícito añadido formaría un filtro peine con la voz
 * centrada. Se resta la misma cantidad de graves del canal propio, de modo que una señal mono (L = R)
 * sale **idéntica**. O(1) por muestra.
 */
internal class Crossfeed(sampleRate: Double, cutoffHz: Double = 700.0) {
    private val lpL = OnePole(cutoffHz, sampleRate)
    private val lpR = OnePole(cutoffHz, sampleRate)
    var outL = 0.0
    var outR = 0.0

    fun process(l: Double, r: Double, amount: Double) {
        val k = if (amount <= 0) 0.0 else 10.0.pow((-10 + 6 * amount.coerceIn(0.0, 1.0)) / 20)
        val g = k / (1 + k)
        val lowL = lpL.process(l)
        val lowR = lpR.process(r)
        outL = l + g * (lowR - lowL)
        outR = r + g * (lowL - lowR)
    }
}

/** Amplitud estéreo mid/side: S × 2·amount (0,5 = original). Una señal mono no cambia. O(1). */
internal class StereoWidth {
    var outL = 0.0
    var outR = 0.0

    fun process(l: Double, r: Double, amount: Double) {
        val m = (l + r) / 2
        val s = (l - r) / 2 * (2 * amount.coerceIn(0.0, 1.0))
        outL = m + s
        outR = m - s
    }
}

/**
 * **Ondara Spatial** para audífonos. Tres capas, todas proporcionales a la intensidad (0…1):
 * 1. Crossfeed paso bajo a 500 Hz (retardo interaural ≈ 0,32 ms por el retardo de grupo del filtro):
 *    la cabeza "entre" los altavoces sin peine sobre la voz centrada.
 * 2. Ensanchamiento M/S moderado (S × 1 → 1,35) para compensar el estrechamiento del crossfeed.
 * 3. Cuatro reflexiones tempranas cortas (6,73, 11,37, 16,91 y 23,29 ms, no múltiplos entre sí para no reforzar una
 *    frecuencia) cruzadas entre canales, paso bajo a 5 kHz y a −24…−30 dB: sensación de sala sin eco
 *    audible ni efecto túnel. Compensación en potencia (1/√(1+Σg²)); el rizado del peine queda por
 *    debajo de ±1,8 dB en el peor caso teórico. O(1) por muestra.
 */
internal class OndaraSpatial(private val sampleRate: Double) {
    private val reflectionsMs = doubleArrayOf(6.73, 11.37, 16.91, 23.29)
    private val reflectionsDb = doubleArrayOf(-24.0, -26.0, -28.0, -30.0)
    private val reflectionTaps = IntArray(4) { (reflectionsMs[it] * sampleRate / 1000).roundToInt() }
    private val reflectionGains = DoubleArray(4) { 10.0.pow(reflectionsDb[it] / 20) }
    private val history = (reflectionTaps.max() + 2)
    private val dL = DelayLine(history)
    private val dR = DelayLine(history)
    private val lpL = OnePole(500.0, sampleRate)
    private val lpR = OnePole(500.0, sampleRate)
    private val roomL = OnePole(5_000.0, sampleRate)
    private val roomR = OnePole(5_000.0, sampleRate)
    var outL = 0.0
    var outR = 0.0

    fun process(l: Double, r: Double, amount: Double) {
        val a = amount.coerceIn(0.0, 1.0)
        val k = 10.0.pow((-12 + 6 * a) / 20) * a
        val g = k / (1 + k)
        val lowL = lpL.process(l)
        val lowR = lpR.process(r)
        dL.push(l)
        dR.push(r)
        var xl = l + g * (lowR - lowL)
        var xr = r + g * (lowL - lowR)
        val mid = (xl + xr) / 2
        val side = (xl - xr) / 2 * (1 + 0.35 * a)
        xl = mid + side
        xr = mid - side
        var refL = 0.0
        var refR = 0.0
        for (i in 0 until 4) {
            // Reflexiones alternas: las pares vienen del mismo lado, las impares del opuesto.
            val same = i % 2 == 0
            refL += reflectionGains[i] * (if (same) dL else dR).tap(reflectionTaps[i])
            refR += reflectionGains[i] * (if (same) dR else dL).tap(reflectionTaps[i])
        }
        val room = a
        val compensation = 1 / kotlin.math.sqrt(1 + room * room * reflectionGains.sumOf { it * it })
        outL = (xl + room * roomL.process(refL)) * compensation
        outR = (xr + room * roomR.process(refR)) * compensation
    }
}

/**
 * Limitador final con *look-ahead* de ~1,5 ms: la ganancia baja **antes** de que llegue el pico
 * (ataque = ventana de look-ahead, relajación ~100 ms, techo −0,3 dBFS). Después, un *soft-clip*
 * (tanh con rodilla en 0,9) garantiza matemáticamente |y| < 1,0. O(1) amortizado por muestra:
 * el mínimo de la ventana se mantiene con una deque monótona.
 */
class SoftLimiter(sampleRate: Int, private val channels: Int, lookAheadMs: Double = 1.5) {
    private val lookAhead = (lookAheadMs * sampleRate / 1000).roundToInt().coerceAtLeast(1)
    private val window = lookAhead + 1
    private val delay = Array(channels) { DelayLine(lookAhead + 1) }

    // Deque monótona creciente de (trama, objetivo) en un anillo de tamaño `window`.
    private val dequeFrame = LongArray(window)
    private val dequeTarget = DoubleArray(window)
    private var head = 0
    private var size = 0
    private var frame = 0L
    private var gain = 1.0
    private val attack = (4.0 / lookAhead).coerceAtMost(1.0)
    private val release = 1 - exp(-1.0 / (0.1 * sampleRate))

    /** Procesa una trama (un valor por canal) in situ. */
    fun processFrame(frameBuffer: DoubleArray) {
        var peak = 0.0
        for (c in 0 until channels) peak = maxOf(peak, abs(frameBuffer[c]))
        val windowMin = pushAndMin(if (peak > CEILING) CEILING / peak else 1.0)
        gain += (windowMin - gain) * (if (windowMin < gain) attack else release)
        for (c in 0 until channels) {
            delay[c].push(frameBuffer[c])
            frameBuffer[c] = softClip(delay[c].tap(lookAhead) * gain)
        }
        frame++
    }

    /** Inserta el objetivo de la trama actual y devuelve el mínimo de la ventana. O(1) amortizado. */
    private fun pushAndMin(target: Double): Double {
        while (size > 0 && dequeTarget[(head + size - 1) % window] >= target) size--
        val slot = (head + size) % window
        dequeFrame[slot] = frame
        dequeTarget[slot] = target
        size++
        while (dequeFrame[head] <= frame - window) {
            head = (head + 1) % window
            size--
        }
        return dequeTarget[head]
    }

    companion object {
        /** −0,3 dBFS. */
        const val CEILING = 0.9660508789898133
        private const val KNEE = 0.9

        /** Identidad bajo 0,9; por encima, rodilla tanh que tiende a 1,0 sin alcanzarlo. O(1). */
        fun softClip(x: Double): Double {
            val ax = abs(x)
            if (ax <= KNEE) return x
            val y = KNEE + (1 - KNEE) * tanh((ax - KNEE) / (1 - KNEE))
            return if (x < 0) -y.coerceAtMost(0.999999) else y.coerceAtMost(0.999999)
        }
    }
}
