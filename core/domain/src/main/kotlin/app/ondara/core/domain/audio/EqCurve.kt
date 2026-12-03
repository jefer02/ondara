package app.ondara.core.domain.audio

import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.FilterType
import app.ondara.core.model.SpatialEffects
import app.ondara.core.model.ToneEffects
import kotlin.math.ln
import kotlin.math.exp

/** Lo que el hilo de audio necesita para procesar; se publica de forma atómica. */
data class EffectsConfig(
    val enabled: Boolean = false,
    val bypass: Boolean = false,
    val bands: List<EqBand> = emptyList(),
    val preampDb: Float = 0f,
    val spatial: SpatialEffects = SpatialEffects(),
    /** `false` cuando el sistema ya espacializa: Ondara Spatial se omite para no duplicar el efecto. */
    val spatialAllowed: Boolean = true,
    val lab: app.ondara.core.model.AudioLabSettings = app.ondara.core.model.AudioLabSettings(),
) {
    /** Hay algo que procesar (si no, el motor es identidad exacta). */
    val processing: Boolean
        get() = enabled && !bypass && (lab.hasEffects || bands.isNotEmpty() || preampDb != 0f || spatial.crossfeed || spatial.stereoWidth ||
            (spatial.ondaraSpatial && spatialAllowed) || spatial.stageEnabled ||
            spatial.centerGain != 1f || spatial.sideGain != 1f || spatial.masterGain != 1f)
}

/** Traducción de perfiles y efectos a bandas biquad, y curva de respuesta para la UI. */
object EqCurve {
    /** Frecuencias de los tres controles del modo Simple. */
    const val SIMPLE_BASS_HZ = 105f
    const val SIMPLE_MID_HZ = 1_000f
    const val SIMPLE_TREBLE_HZ = 8_000f

    /** Q de octava para el gráfico de 10 bandas (ancho de banda de 1 octava ≈ 1,41). */
    const val GRAPHIC_Q = 1.41f

    private const val REFERENCE_FS = 48_000.0

    /** Bandas del modo activo del perfil. O(b). */
    fun bands(profile: EqProfile): List<EqBand> = when (profile.mode) {
        EqMode.SIMPLE -> listOf(
            EqBand(FilterType.LOW_SHELF, SIMPLE_BASS_HZ, profile.simple.bassDb, 0.707f),
            EqBand(FilterType.PEAKING, SIMPLE_MID_HZ, profile.simple.midDb, 0.7f),
            EqBand(FilterType.HIGH_SHELF, SIMPLE_TREBLE_HZ, profile.simple.trebleDb, 0.707f),
        )
        EqMode.GRAPHIC -> EqProfile.GRAPHIC_FREQUENCIES_HZ.mapIndexed { i, f ->
            EqBand(FilterType.PEAKING, f, profile.graphicDb.getOrElse(i) { 0f }, GRAPHIC_Q)
        }
        EqMode.PARAMETRIC -> profile.parametric.filter { it.enabled }.take(EqProfile.MAX_PARAMETRIC_BANDS)
    }.filter { it.type == FilterType.LOW_PASS || it.type == FilterType.HIGH_PASS || it.gainDb != 0f }

    /**
     * Bandas de los efectos de tono. Refuerzo de graves: low shelf a 90 Hz de hasta +8 dB con un recorte
     * suave en 250 Hz para que no embarre. Loudness (inspirado en las curvas ISO 226): cuanto más bajo el
     * volumen [volume01], más realce de graves (100 Hz, hasta +9 dB) y algo de agudos (10 kHz, hasta +4 dB);
     * cero a volumen máximo. O(1).
     */
    fun toneBands(tone: ToneEffects, volume01: Float): List<EqBand> = buildList {
        if (tone.bassBoost && tone.bassBoostAmount > 0f) {
            val amount = tone.bassBoostAmount.coerceIn(0f, 1f)
            add(EqBand(FilterType.LOW_SHELF, 90f, 8f * amount, 0.707f))
            add(EqBand(FilterType.PEAKING, 250f, -1.5f * amount, 1.2f))
        }
        if (tone.loudness && tone.loudnessAmount > 0f) {
            val quiet = (1f - volume01.coerceIn(0f, 1f)) * tone.loudnessAmount.coerceIn(0f, 1f)
            if (quiet > 0.01f) {
                add(EqBand(FilterType.LOW_SHELF, 100f, 9f * quiet, 0.6f))
                add(EqBand(FilterType.HIGH_SHELF, 10_000f, 4f * quiet, 0.6f))
            }
        }
    }

    /** [count] frecuencias espaciadas logarítmicamente entre [fromHz] y [toHz]. O(count). */
    fun logFrequencies(count: Int, fromHz: Float = 20f, toHz: Float = 20_000f): FloatArray {
        val a = ln(fromHz.toDouble())
        val b = ln(toHz.toDouble())
        return FloatArray(count) { i -> exp(a + (b - a) * i / (count - 1).coerceAtLeast(1)).toFloat() }
    }

    /** Suma en dB de la respuesta de todas las bandas (sin preamplificación). O(f·b). */
    fun sumDb(frequenciesHz: FloatArray, bands: List<EqBand>, sampleRate: Double = REFERENCE_FS): FloatArray {
        val coefficients = bands.map { BiquadCoefficients.design(it, sampleRate) }.filterNot { it.isIdentity }
        return FloatArray(frequenciesHz.size) { i ->
            coefficients.sumOf { it.magnitudeDb(frequenciesHz[i].toDouble(), sampleRate) }.toFloat()
        }
    }

    /**
     * Preamplificación automática: resta el máximo **positivo** de la respuesta combinada muestreada en
     * 128 puntos (dos bandas solapadas suman, por eso no basta con la mayor ganancia). O(128·b).
     */
    fun autoPreampDb(bands: List<EqBand>, sampleRate: Double = REFERENCE_FS): Float {
        if (bands.isEmpty()) return 0f
        val peak = sumDb(logFrequencies(128), bands, sampleRate).max()
        return if (peak <= 0f) 0f else -peak
    }

    /** Respuesta final = suma de bandas + preamplificación automática. O(f·b). */
    fun responseDb(frequenciesHz: FloatArray, bands: List<EqBand>, sampleRate: Double = REFERENCE_FS): FloatArray {
        val preamp = autoPreampDb(bands, sampleRate)
        return sumDb(frequenciesHz, bands, sampleRate).also { r -> for (i in r.indices) r[i] += preamp }
    }
}
