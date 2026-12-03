// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · eq/AudioLabStore.kt, eq/ReverbSettings.kt
package app.ondara.core.model

import kotlinx.serialization.Serializable
import kotlin.math.pow

@Serializable
data class AudioLabSettings(
    val speed: Float = 1f,
    val preservePitch: Boolean = true,
    val semitones: Int = 0,
    val reverb: Boolean = false,
    val mix: Float = 0.5f,
    val roomSize: Float = 0.55f,
    val damping: Float = 0.45f,
    val eightD: Boolean = false,
    val rotation: Float = 0.15f,
    val depth: Float = 0.85f,
    val loudness: Boolean = false,
    val boostDb: Float = 4f,
    val compression: Float = 0.3f,
    val volumeCurve: Boolean = false,
    val exponent: Float = 2f,
    val limit: Float = 1f,
) {
    val rate get() = speed.coerceIn(0.1f, 8f)
    val pitch get() = if (preservePitch) 2f.pow(semitones.coerceIn(-12, 12) / 12f) else rate
    val hasEffects get() = reverb || eightD || loudness || volumeCurve

    /** Atenuación adicional sobre el nivel lineal del control de volumen. */
    fun volumeGain(position: Float) = if (volumeCurve) {
        position.coerceIn(0f, 1f).pow(exponent.coerceIn(1f, 4f) - 1f) * limit.coerceIn(0.2f, 1f)
    } else 1f
}
