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
    val wet: Float = 0.6f,
    val dry: Float = 1f,
    val width: Float = 1f,
    val preDelayMs: Float = 12f,
    val lowCutHz: Float = 180f,
    val orbitReverb: Float = 0.4f,
    val volumePosition: Float = 1f,
) {
    fun room(preset: RoomPreset) = copy(
        mix = preset.mix, roomSize = preset.roomSize, damping = preset.damping,
        wet = preset.wet, dry = 1f, width = preset.width, preDelayMs = preset.preDelayMs, lowCutHz = preset.lowCutHz,
    )

    val rate get() = speed.coerceIn(0.1f, 8f)
    val pitch get() = if (preservePitch) 2f.pow(semitones.coerceIn(-12, 12) / 12f) else rate
    val hasEffects get() = reverb || eightD || loudness || volumeCurve

    /** Ganancia del control digital del laboratorio; el volumen del sistema sigue independiente. */
    fun volumeGain(position: Float = volumePosition) = if (volumeCurve) {
        position.coerceIn(0f, 1f).pow(exponent.coerceIn(1f, 4f)) * limit.coerceIn(0.2f, 1f)
    } else 1f
}

enum class RoomPreset(val label: String, val mix: Float, val roomSize: Float, val damping: Float,
    val wet: Float, val width: Float, val preDelayMs: Float, val lowCutHz: Float) {
    ROOM("Habitación", 0.5f, 0.55f, 0.45f, 0.6f, 1f, 12f, 180f),
    STUDIO("Estudio", 0.4f, 0.3f, 0.65f, 0.45f, 0.8f, 5f, 250f),
    BATHROOM("Baño", 0.5f, 0.42f, 0.05f, 0.7f, 0.6f, 2f, 120f),
    PLATE("Placa", 0.45f, 0.65f, 0.1f, 0.55f, 1f, 0f, 300f),
    HALL("Sala", 0.5f, 0.78f, 0.35f, 0.6f, 1f, 25f, 150f),
    CATHEDRAL("Catedral", 0.55f, 0.95f, 0.2f, 0.7f, 1f, 40f, 120f),
    STADIUM("Estadio", 0.6f, 0.9f, 0.5f, 0.65f, 1f, 60f, 200f),
    DREAM("Ensueño", 0.7f, 0.93f, 0.6f, 0.85f, 1f, 30f, 300f),
}
