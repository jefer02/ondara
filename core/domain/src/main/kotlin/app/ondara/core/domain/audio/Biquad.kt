package app.ondara.core.domain.audio

import app.ondara.core.model.EqBand
import app.ondara.core.model.FilterType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Coeficientes de un biquad normalizados por a0 (H(z) = (b0 + b1·z⁻¹ + b2·z⁻²) / (1 + a1·z⁻¹ + a2·z⁻²)).
 * Fórmulas del *Audio EQ Cookbook* de Robert Bristow-Johnson. Diseño O(1).
 */
data class BiquadCoefficients(val b0: Double, val b1: Double, val b2: Double, val a1: Double, val a2: Double) {
    val isIdentity: Boolean get() = b0 == 1.0 && b1 == 0.0 && b2 == 0.0 && a1 == 0.0 && a2 == 0.0

    /** Magnitud en dB a [frequencyHz] evaluando H(e^{jω}). O(1). */
    fun magnitudeDb(frequencyHz: Double, sampleRate: Double): Double {
        val w = 2 * PI * frequencyHz / sampleRate
        val c1 = cos(w)
        val s1 = sin(w)
        val c2 = cos(2 * w)
        val s2 = sin(2 * w)
        val nr = b0 + b1 * c1 + b2 * c2
        val ni = -(b1 * s1 + b2 * s2)
        val dr = 1 + a1 * c1 + a2 * c2
        val di = -(a1 * s1 + a2 * s2)
        val power = (nr * nr + ni * ni) / (dr * dr + di * di).coerceAtLeast(1e-30)
        return 10 * log10(power.coerceAtLeast(1e-30))
    }

    /** Interpolación lineal entre dos juegos de coeficientes (para cambios sin clics). O(1). */
    fun lerp(to: BiquadCoefficients, t: Double) = BiquadCoefficients(
        b0 + (to.b0 - b0) * t, b1 + (to.b1 - b1) * t, b2 + (to.b2 - b2) * t,
        a1 + (to.a1 - a1) * t, a2 + (to.a2 - a2) * t,
    )

    companion object {
        val IDENTITY = BiquadCoefficients(1.0, 0.0, 0.0, 0.0, 0.0)

        /**
         * Diseña la banda para [sampleRate]. La frecuencia se limita a (10 Hz, 0,45·fs) y Q a [0,1; 20]
         * para que el filtro sea siempre estable. O(1).
         */
        fun design(band: EqBand, sampleRate: Double): BiquadCoefficients {
            if (!band.enabled) return IDENTITY
            val f = band.frequencyHz.toDouble().coerceIn(10.0, sampleRate * 0.45)
            val q = band.q.toDouble().coerceIn(0.1, 20.0)
            val gain = band.gainDb.toDouble()
            val usesGain = band.type != FilterType.LOW_PASS && band.type != FilterType.HIGH_PASS
            if (usesGain && kotlin.math.abs(gain) < 1e-3) return IDENTITY
            val a = 10.0.pow(gain / 40)
            val w0 = 2 * PI * f / sampleRate
            val cw = cos(w0)
            val alpha = sin(w0) / (2 * q)
            val sa = 2 * sqrt(a) * alpha
            val raw = when (band.type) {
                FilterType.PEAKING -> doubleArrayOf(1 + alpha * a, -2 * cw, 1 - alpha * a, 1 + alpha / a, -2 * cw, 1 - alpha / a)
                FilterType.LOW_SHELF -> doubleArrayOf(
                    a * ((a + 1) - (a - 1) * cw + sa), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - sa),
                    (a + 1) + (a - 1) * cw + sa, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - sa,
                )
                FilterType.HIGH_SHELF -> doubleArrayOf(
                    a * ((a + 1) + (a - 1) * cw + sa), -2 * a * ((a - 1) + (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - sa),
                    (a + 1) - (a - 1) * cw + sa, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - sa,
                )
                FilterType.LOW_PASS -> doubleArrayOf((1 - cw) / 2, 1 - cw, (1 - cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
                FilterType.HIGH_PASS -> doubleArrayOf((1 + cw) / 2, -(1 + cw), (1 + cw) / 2, 1 + alpha, -2 * cw, 1 - alpha)
            }
            val a0 = raw[3]
            return BiquadCoefficients(raw[0] / a0, raw[1] / a0, raw[2] / a0, raw[4] / a0, raw[5] / a0)
        }
    }
}

/**
 * Estado de un biquad para un canal en forma **Transposed Direct Form II** con `Double`
 * (estable y con poco ruido incluso a 20 Hz con fs = 192 kHz). O(1) por muestra.
 */
class BiquadState {
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double, c: BiquadCoefficients): Double {
        val y = c.b0 * x + z1
        z1 = c.b1 * x - c.a1 * y + z2
        z2 = c.b2 * x - c.a2 * y
        return y
    }

    fun reset() {
        z1 = 0.0
        z2 = 0.0
    }
}
