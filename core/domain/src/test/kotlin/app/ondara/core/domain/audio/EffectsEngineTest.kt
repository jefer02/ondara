package app.ondara.core.domain.audio

import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.FilterType
import app.ondara.core.model.SpatialEffects
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

class EffectsEngineTest {
    private val fs = 48_000

    private fun sine(freq: Double, seconds: Double, amp: Double = 0.25, channels: Int = 2): FloatArray {
        val frames = (fs * seconds).toInt()
        return FloatArray(frames * channels) { i -> (amp * sin(2 * PI * freq * (i / channels) / fs)).toFloat() }
    }

    /** RMS en dB del canal [ch] ignorando el primer 25 % (transitorio de los filtros). */
    private fun rmsDb(buffer: FloatArray, channels: Int = 2, ch: Int = 0): Double {
        val frames = buffer.size / channels
        var sum = 0.0
        var n = 0
        for (f in frames / 4 until frames) {
            val x = buffer[f * channels + ch].toDouble()
            sum += x * x
            n++
        }
        return 20 * log10(sqrt(sum / n))
    }

    private fun engine(config: EffectsConfig, channels: Int = 2) = EffectsEngine().apply {
        setConfig(config)
        configure(fs, channels)
    }

    private fun gainThroughEngine(band: EqBand, freq: Double): Double {
        val input = sine(freq, 0.5)
        val reference = rmsDb(input.copyOf())
        engine(EffectsConfig(enabled = true, bands = listOf(band))).process(input, input.size / 2)
        return rmsDb(input) - reference
    }

    @Test
    fun `escenario y buses entran y salen sin saltos ni recorte`() {
        val dry = EffectsConfig(enabled = true)
        val changes = listOf(SpatialEffects(stageEnabled = true, stageX = 1f, stageY = 0f, stageZ = 1f),
            SpatialEffects(centerGain = 0f), SpatialEffects(sideGain = 0f), SpatialEffects(masterGain = 0f))
        for (spatial in changes) {
            val engine = engine(dry)
            var last = 0.7f
            for (config in listOf(dry.copy(spatial = spatial), dry)) {
                engine.setConfig(config)
                val frames = FloatArray(9600) { if (it % 2 == 0) 0.7f else 0.2f }
                engine.process(frames, frames.size / 2)
                assertTrue(frames.all { abs(it) <= 1f })
                for (index in frames.indices step 2) {
                    assertTrue(abs(frames[index] - last) < 0.03f)
                    last = frames[index]
                }
            }
            assertEquals(0.7f, last, 0.0001f)
        }
    }

    @Test
    fun `el escenario desplaza el sonido al oido elegido y conserva su frecuencia`() {
        val input = sine(440.0, 1.0)
        engine(EffectsConfig(enabled = true, spatial = SpatialEffects(stageEnabled = true, stageX = 1f))).process(input, fs)
        assertTrue(rmsDb(input, ch = 1) - rmsDb(input) > 5)
        val rises = (fs / 2 until fs - 1).count { input[it * 2] <= 0 && input[it * 2 + 2] > 0 }
        assertTrue(rises in 219..221)
    }

    @Test
    fun `cada tipo de filtro coincide con la teoria`() {
        val peak = BiquadCoefficients.design(EqBand(FilterType.PEAKING, 1_000f, 6f, 1f), fs.toDouble())
        assertEquals(6.0, peak.magnitudeDb(1_000.0, fs.toDouble()), 0.1)
        assertEquals(0.0, peak.magnitudeDb(20.0, fs.toDouble()), 0.1)
        val low = BiquadCoefficients.design(EqBand(FilterType.LOW_SHELF, 200f, 6f, 0.707f), fs.toDouble())
        assertEquals(6.0, low.magnitudeDb(20.0, fs.toDouble()), 0.15)
        assertEquals(3.0, low.magnitudeDb(200.0, fs.toDouble()), 0.15)
        assertEquals(0.0, low.magnitudeDb(10_000.0, fs.toDouble()), 0.1)
        val high = BiquadCoefficients.design(EqBand(FilterType.HIGH_SHELF, 4_000f, -6f, 0.707f), fs.toDouble())
        assertEquals(-6.0, high.magnitudeDb(20_000.0, fs.toDouble()), 0.3)
        assertEquals(-3.0, high.magnitudeDb(4_000.0, fs.toDouble()), 0.15)
        val lp = BiquadCoefficients.design(EqBand(FilterType.LOW_PASS, 1_000f, q = 0.707f), fs.toDouble())
        assertEquals(-3.01, lp.magnitudeDb(1_000.0, fs.toDouble()), 0.1)
        assertEquals(0.0, lp.magnitudeDb(20.0, fs.toDouble()), 0.1)
        val hp = BiquadCoefficients.design(EqBand(FilterType.HIGH_PASS, 1_000f, q = 0.707f), fs.toDouble())
        assertEquals(-3.01, hp.magnitudeDb(1_000.0, fs.toDouble()), 0.1)
        assertEquals(0.0, hp.magnitudeDb(20_000.0, fs.toDouble()), 0.1)
    }

    @Test
    fun `procesar un seno mide la misma ganancia que la formula`() {
        val band = EqBand(FilterType.PEAKING, 1_000f, 6f, 1f)
        // Con preamp 0 (sin auto) y amplitud baja el limitador no actúa.
        assertEquals(6.0, gainThroughEngine(band, 1_000.0), 0.15)
        assertEquals(0.0, gainThroughEngine(band, 60.0), 0.15)
    }

    @Test
    fun `el limitador nunca deja pasar mas de 0 dBFS`() {
        val bands = EqProfile.GRAPHIC_FREQUENCIES_HZ.map { EqBand(FilterType.PEAKING, it, 12f, 1.41f) }
        val random = Random(7)
        val noise = FloatArray(fs * 2) { (random.nextDouble(-1.0, 1.0)).toFloat() }
        engine(EffectsConfig(enabled = true, bands = bands)).process(noise, fs)
        assertTrue(noise.all { abs(it) < 1f && !it.isNaN() }, "máximo ${noise.maxOf { abs(it) }}")
        val loud = sine(100.0, 1.0, amp = 1.0)
        engine(EffectsConfig(enabled = true, bands = bands)).process(loud, loud.size / 2)
        assertTrue(loud.all { abs(it) < 1f })
    }

    @Test
    fun `cambiar la curva a mitad no produce escalones`() {
        val input = sine(200.0, 0.4, amp = 0.2)
        val e = engine(EffectsConfig(enabled = true, bands = listOf(EqBand(FilterType.PEAKING, 200f, 12f, 1f)), preampDb = -12f))
        val half = input.size / 2
        val first = input.copyOfRange(0, half)
        e.process(first, half / 2)
        e.setConfig(EffectsConfig(enabled = true, bands = listOf(EqBand(FilterType.PEAKING, 200f, -12f, 1f))))
        val second = input.copyOfRange(half, input.size)
        e.process(second, second.size / 2)
        val out = first + second
        // Un seno de 200 Hz y amplitud ≤ 0,2 cambia como mucho 2π·200/48000·0,2 ≈ 0,0052 por muestra.
        var maxStep = 0.0
        for (f in 1 until out.size / 2) maxStep = maxOf(maxStep, abs(out[f * 2] - out[(f - 1) * 2]).toDouble())
        assertTrue(maxStep < 0.012, "salto máximo $maxStep")
    }

    @Test
    fun `apagar el ecualizador es identidad exacta`() {
        val input = sine(440.0, 0.1)
        val copy = input.copyOf()
        engine(EffectsConfig(enabled = false, bands = listOf(EqBand(FilterType.PEAKING, 440f, 9f, 1f)))).process(copy, copy.size / 2)
        assertTrue(input.contentEquals(copy))
    }

    @Test
    fun `la preamplificacion automatica considera bandas solapadas`() {
        val bands = listOf(EqBand(FilterType.PEAKING, 1_000f, 6f, 1f), EqBand(FilterType.PEAKING, 1_100f, 6f, 1f))
        val preamp = EqCurve.autoPreampDb(bands)
        assertTrue(preamp < -10f && preamp > -12.5f, "preamp $preamp")
        assertEquals(0f, EqCurve.autoPreampDb(listOf(EqBand(FilterType.PEAKING, 1_000f, -6f, 1f))))
    }

    @Test
    fun `el modo simple y el grafico se traducen a bandas`() {
        val profile = EqProfile("x", "x", mode = EqMode.GRAPHIC, graphicDb = List(10) { if (it == 3) 4f else 0f })
        assertEquals(listOf(250f), EqCurve.bands(profile).map { it.frequencyHz })
        val simple = profile.copy(mode = EqMode.SIMPLE, simple = profile.simple.copy(bassDb = 3f, trebleDb = -2f))
        assertEquals(listOf(FilterType.LOW_SHELF, FilterType.HIGH_SHELF), EqCurve.bands(simple).map { it.type })
    }

    @Test
    fun `la espacialidad conserva el nivel de una senal mono`() {
        for (spatial in listOf(
            SpatialEffects(crossfeed = true, crossfeedAmount = 1f),
            SpatialEffects(stereoWidth = true, stereoWidthAmount = 1f),
            SpatialEffects(ondaraSpatial = true, spatialAmount = 1f),
        )) {
            for (freq in listOf(100.0, 1_000.0, 6_000.0)) {
                val input = sine(freq, 0.5, amp = 0.2)
                val reference = rmsDb(input.copyOf())
                engine(EffectsConfig(enabled = true, spatial = spatial)).process(input, input.size / 2)
                assertTrue(input.none { it.isNaN() })
                assertEquals(reference, rmsDb(input), 1.0, "$spatial a $freq Hz")
            }
        }
    }

    @Test
    fun `intensidad cero es identidad`() {
        val random = Random(3)
        val input = FloatArray(fs) { (random.nextDouble(-0.3, 0.3)).toFloat() }
        val copy = input.copyOf()
        val spatial = SpatialEffects(crossfeed = true, crossfeedAmount = 0f, ondaraSpatial = true, spatialAmount = 0f)
        engine(EffectsConfig(enabled = true, spatial = spatial)).process(copy, copy.size / 2)
        // El limitador retrasa 1,5 ms = 72 tramas = 144 muestras intercaladas.
        for (i in input.indices.drop(200)) assertEquals(input[i - 144], copy[i], 1e-5f)
    }

    @Test
    fun `rendimiento de 10 s estereo con 10 bandas y espacialidad`() {
        val bands = EqProfile.GRAPHIC_FREQUENCIES_HZ.map { EqBand(FilterType.PEAKING, it, 3f, 1.41f) }
        val e = engine(EffectsConfig(enabled = true, bands = bands, preampDb = -3f, spatial = SpatialEffects(ondaraSpatial = true, crossfeed = true)))
        val block = FloatArray(1024 * 2) { 0.1f }
        val blocks = 10 * fs / 1024
        val cpu = ManagementFactory.getThreadMXBean()
        check(cpu.isCurrentThreadCpuTimeSupported)
        if (!cpu.isThreadCpuTimeEnabled) cpu.isThreadCpuTimeEnabled = true
        repeat(blocks) { e.process(block, 1024) } // Calienta la misma ruta de DSP que se mide.
        val start = cpu.currentThreadCpuTime
        check(start >= 0)
        repeat(blocks) { e.process(block, 1024) }
        val end = cpu.currentThreadCpuTime
        check(end >= start)
        val ns = end - start
        // En HEAD se midieron 141–199 ms de CPU tras calentar el JIT, fuera de la espera del planificador.
        println("EffectsEngine: 10 s estéreo en ${ns / 1_000_000} ms de CPU")
        assertTrue(ns < 325_000_000L, "${ns / 1_000_000} ms de CPU (límite 325 ms)")
    }
}
