package app.ondara.feature.settings

import app.ondara.core.domain.audio.EqCurve
import app.ondara.core.model.EqBand
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Geometría de la gráfica de respuesta: eje X logarítmico 20 Hz–20 kHz y eje Y en dB (±[RANGE_DB]).
 * Funciones puras O(1) (salvo [freeFrequency], O(b)), probadas en `EqGeometryTest`.
 */
internal object EqGeometry {
    const val MIN_HZ = 20f
    const val MAX_HZ = 20_000f
    const val RANGE_DB = 15f
    const val MIN_Q = 0.3f
    const val MAX_Q = 10f
    private const val POINTS = 96

    /** Frecuencias donde se muestrea la curva (log-espaciadas). */
    val FREQUENCIES: FloatArray = EqCurve.logFrequencies(POINTS, MIN_HZ, MAX_HZ)

    /** Marcas del eje X. */
    val GRID_HZ = listOf(50f, 100f, 200f, 500f, 1_000f, 2_000f, 5_000f, 10_000f)

    private val SPAN = ln(MAX_HZ / MIN_HZ)

    /** Fracción horizontal (0…1) de una frecuencia. */
    fun xOf(hz: Float): Float = (ln(hz.coerceIn(MIN_HZ, MAX_HZ) / MIN_HZ) / SPAN)

    /** Frecuencia en una fracción horizontal (inversa de [xOf]). */
    fun hzOf(x: Float): Float = MIN_HZ * (MAX_HZ / MIN_HZ).pow(x.coerceIn(0f, 1f))

    /** Fracción vertical desde arriba (0 = +RANGE, 1 = −RANGE). */
    fun yOf(db: Float): Float = (0.5f - db.coerceIn(-RANGE_DB, RANGE_DB) / (2 * RANGE_DB))

    fun dbOf(y: Float): Float = (0.5f - y.coerceIn(0f, 1f)) * 2 * RANGE_DB

    /** Índice de la banda más cercana a (x, y) en fracciones, o `null` si ninguna está a menos de [radius]. */
    fun nearestBand(bands: List<EqBand>, x: Float, y: Float, radius: Float, aspect: Float = 1f): Int? {
        var best: Int? = null
        var bestDistance = radius * radius
        bands.forEachIndexed { i, band ->
            val dx = (xOf(band.frequencyHz) - x) * aspect
            val dy = yOf(band.gainDb) - y
            val d = dx * dx + dy * dy
            if (d <= bestDistance) {
                best = i
                bestDistance = d
            }
        }
        return best
    }

    /** Frecuencia para una banda nueva: la octava ISO más alejada de las bandas existentes. */
    fun freeFrequency(bands: List<EqBand>): Float {
        val candidates = listOf(1_000f, 125f, 4_000f, 60f, 500f, 8_000f, 250f, 2_000f, 16_000f, 31f)
        return candidates.maxBy { c -> bands.minOfOrNull { abs(xOf(it.frequencyHz) - xOf(c)) } ?: 1f }
    }

    /** "31 Hz", "1 kHz", "2,5 kHz". */
    fun label(hz: Float): String = when {
        hz >= 1_000f -> {
            val k = hz / 1_000f
            if (abs(k - k.roundToInt()) < 0.05f) "${k.roundToInt()} kHz" else "%.1f kHz".format(java.util.Locale.forLanguageTag("es"), k)
        }
        else -> "${hz.roundToInt()} Hz"
    }

    fun dbLabel(db: Float): String = "%+.1f dB".format(java.util.Locale.forLanguageTag("es"), db).replace("+0,0", "0,0").replace("-0,0", "0,0")
}
