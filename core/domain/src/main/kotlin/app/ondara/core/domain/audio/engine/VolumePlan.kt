package app.ondara.core.domain.audio.engine

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Curva perceptual de volumen para las teclas del teléfono: pasos finos arriba y más grandes abajo.
 * Cada [Segment] baja [stepDb] dB durante [steps] pasos desde 0 dB; el paso 0 es silencio (mute).
 * Por defecto: 24 pasos de 1 dB (0…−24), 8 de 2 dB (…−40) y 6 de 5 dB (…−65 en el paso 1) = 38 pasos + silencio.
 * O(s) por consulta, s = número de segmentos.
 */
data class VolumeCurve(val segments: List<Segment> = DEFAULT_SEGMENTS) {
    data class Segment(val steps: Int, val stepDb: Double)

    /** Pasos audibles (el máximo de `VolumeProvider`). */
    val maxStep: Int get() = segments.sumOf { it.steps }

    val minDb: Double get() = -segments.sumOf { it.steps * it.stepDb }

    /** Paso (0..[maxStep]) → dB. 0 = silencio (−∞). */
    fun dbAt(step: Int): Double {
        if (step <= 0) return Double.NEGATIVE_INFINITY
        var below = maxStep - step.coerceAtMost(maxStep)
        var db = 0.0
        for (segment in segments) {
            val used = below.coerceAtMost(segment.steps)
            db -= used * segment.stepDb
            below -= used
            if (below == 0) break
        }
        return db
    }

    /** dB → paso más cercano. −∞ o por debajo del mínimo de la curva → 0 (silencio) solo si es −∞. */
    fun stepFor(db: Double): Int {
        if (db == Double.NEGATIVE_INFINITY) return 0
        return (1..maxStep).minBy { abs(dbAt(it) - db) }
    }

    companion object {
        val DEFAULT_SEGMENTS = listOf(Segment(24, 1.0), Segment(8, 2.0), Segment(6, 5.0))
    }
}

/**
 * Cuantiza un nivel en dB al control de volumen del DAC: rango [min, max] y múltiplos de la resolución desde el
 * mínimo (UAC: `RANGE` en 1/256 dB). Devuelve unidades UAC listas para `SET_CUR`. −∞ → el mínimo (el silencio real
 * se hace con Mute). O(1).
 */
fun VolumeControl.Hardware.toUacUnits(db: Double): Int {
    val min = VolumeDb.toUac(minDb)
    val max = VolumeDb.toUac(maxDb)
    val res = VolumeDb.toUac(resolutionDb).coerceAtLeast(1)
    if (db == Double.NEGATIVE_INFINITY) return min
    val target = VolumeDb.toUac(db.coerceIn(minDb, maxDb))
    val steps = ((target - min).toDouble() / res).roundToInt()
    return (min + steps * res).coerceIn(min, max - (max - min) % res)
}

/** dB efectivos tras la cuantización del DAC. O(1). */
fun VolumeControl.Hardware.quantizeDb(db: Double): Double = VolumeDb.fromUac(toUacUnits(db))

/**
 * Nivel al conectar un DAC: el menor entre el recordado y el nivel seguro (−30 dB por defecto), para proteger oídos y
 * auriculares sensibles. Se limita al rango del DAC. O(1).
 */
fun safeStartDb(rememberedDb: Double?, safeDb: Double, hardware: VolumeControl.Hardware?): Double {
    val wanted = minOf(rememberedDb ?: safeDb, safeDb)
    return hardware?.quantizeDb(wanted) ?: wanted
}

/** Ganancia de ReplayGain que se pide para una pista (ya elegida pista/álbum), con su pico para evitar el recorte. */
data class ReplayGainInfo(val gainDb: Double, val peak: Double?)

/**
 * Reparto de ganancia entre el DAC y la cadena digital para una pista.
 *
 * @property hardwareDb nivel que se envía al Feature Unit (volumen + preamp + ReplayGain por hardware), o `null` si no
 *   hay control por hardware en uso.
 * @property digitalGainDb ganancia escalar que aplica `:core:dsp` (0 = bypass).
 * @property softwareVolumeDb volumen por software (0 = bypass).
 * @property limiter el limitador true-peak debe estar activo (siempre que [digitalGainDb] > 0).
 * @property notes avisos para la UI ("ReplayGain desactivado: el DAC no tiene volumen por hardware").
 */
data class GainPlan(
    val hardwareDb: Double?,
    val digitalGainDb: Double,
    val softwareVolumeDb: Double,
    val limiter: Boolean,
    val notes: List<String> = emptyList(),
) {
    val altersSamples: Boolean get() = digitalGainDb != 0.0 || softwareVolumeDb != 0.0
}

/**
 * Decide dónde va cada ganancia (sección 3.3). Puro, O(1).
 *
 * - Con volumen por hardware, el preamp (y ReplayGain en bit-perfect) se suman al nivel del DAC mientras quepan en su
 *   `RANGE`: el bit-perfect se conserva. Lo que no quepa por encima del máximo se aplica en digital, salvo en
 *   bit-perfect, donde se descarta y se avisa (nunca se rompe el bit-perfect en silencio).
 * - Sin volumen por hardware en bit-perfect, ReplayGain se desactiva y se avisa; el preamp positivo también.
 * - El preamp automático del EQ ([eqAutoPreampDb] ≤ 0) solo existe si el EQ está activo, y por tanto ya es digital.
 * - El ReplayGain se limita para que pico × ganancia ≤ techo cuando la etiqueta trae el pico (prevención de recorte).
 */
fun planGain(
    mode: RequestedMode,
    volume: VolumeControl,
    volumeDb: Double,
    preamp: PreampConfig,
    replayGain: ReplayGainInfo?,
    replayGainPreampDb: Double = 0.0,
    eqAutoPreampDb: Double = 0.0,
): GainPlan {
    val notes = mutableListOf<String>()
    val p = preamp.normalized()
    val rg = replayGain?.let { info ->
        val wanted = info.gainDb + replayGainPreampDb
        val peak = info.peak?.takeIf { it > 0.0 }
        if (peak == null) wanted else minOf(wanted, p.limiterCeilingDbtp - VolumeDb.gainToDb(peak))
    } ?: 0.0
    val bitPerfect = mode == RequestedMode.BIT_PERFECT
    val hw = volume as? VolumeControl.Hardware
    val useHardwarePreamp = hw != null && p.target != PreampTarget.DIGITAL
    var digital = eqAutoPreampDb
    var hardwareDb: Double? = null
    var softwareDb = 0.0
    if (hw != null) {
        val hwExtra = (if (useHardwarePreamp) p.gainDb else 0.0) + (if (bitPerfect) rg else 0.0)
        val wanted = volumeDb + hwExtra
        val applied = wanted.coerceAtMost(hw.maxDb)
        hardwareDb = hw.quantizeDb(applied)
        val overflow = wanted - applied
        if (overflow > 0.0) {
            if (bitPerfect) notes += "La ganancia supera el máximo del DAC (+${fmt(hw.maxDb)} dB): se limita para conservar el bit-perfect"
            else digital += overflow
        }
        if (!useHardwarePreamp) digital += p.gainDb
        if (!bitPerfect) digital += rg
    } else {
        when (volume) {
            is VolumeControl.SoftwareHQ -> softwareDb = volumeDb.coerceIn(volume.minDb, volume.maxDb)
            else -> Unit
        }
        if (bitPerfect) {
            if (replayGain != null) notes += "ReplayGain desactivado: el DAC no tiene volumen por hardware"
            if (p.gainDb != 0.0) notes += "Preamp digital: la salida deja de ser bit-perfect"
            digital += p.gainDb
        } else {
            digital += p.gainDb + rg
        }
    }
    val roundedDigital = Math.round(digital * 1000.0) / 1000.0
    return GainPlan(
        hardwareDb = hardwareDb,
        digitalGainDb = roundedDigital,
        softwareVolumeDb = softwareDb,
        limiter = roundedDigital > 0.0,
        notes = notes,
    )
}

private fun fmt(db: Double): String = String.format(java.util.Locale.ROOT, "%.1f", db).replace('.', ',')
