package app.ondara.core.model

import kotlinx.serialization.Serializable

/*
 * Contrato compartido del ecualizador (v5). Lo implementa `:playback` (motor, tarea `eq-motor`) y lo
 * consume `:feature:player` / `:feature:settings` (pantalla, tarea `eq-ui`). Modelos puros y
 * serializables: los perfiles se guardan como JSON.
 */

/** Pestañas del ecualizador. */
@Serializable
enum class EqMode { SIMPLE, GRAPHIC, PARAMETRIC }

/** Tipos de filtro del *Audio EQ Cookbook* de RBJ. */
@Serializable
enum class FilterType { PEAKING, LOW_SHELF, HIGH_SHELF, LOW_PASS, HIGH_PASS }

/** Una banda paramétrica. `gainDb` se ignora en LOW_PASS / HIGH_PASS. */
@Serializable
data class EqBand(
    val type: FilterType = FilterType.PEAKING,
    val frequencyHz: Float,
    val gainDb: Float = 0f,
    val q: Float = 0.707f,
    val enabled: Boolean = true,
)

/** Modo Simple: tres controles en dB (−12…+12). */
@Serializable
data class SimpleEq(val bassDb: Float = 0f, val midDb: Float = 0f, val trebleDb: Float = 0f)

/**
 * Curva completa. Solo el modo activo ([mode]) suena; los otros dos se conservan para volver a ellos.
 * `graphicDb` tiene exactamente [GRAPHIC_FREQUENCIES_HZ].size valores.
 */
@Serializable
data class EqProfile(
    val id: String,
    val name: String,
    val mode: EqMode = EqMode.GRAPHIC,
    val simple: SimpleEq = SimpleEq(),
    val graphicDb: List<Float> = List(GRAPHIC_FREQUENCIES_HZ.size) { 0f },
    val parametric: List<EqBand> = emptyList(),
    /** `true` en los presets incluidos (no se pueden renombrar ni borrar). */
    val builtIn: Boolean = false,
    /** Crédito si viene de AutoEq (p. ej. "AutoEq · oratory1990"). */
    val source: String? = null,
) {
    companion object {
        /** 10 bandas ISO por octavas. */
        val GRAPHIC_FREQUENCIES_HZ = listOf(31f, 62f, 125f, 250f, 500f, 1_000f, 2_000f, 4_000f, 8_000f, 16_000f)
        const val MIN_DB = -12f
        const val MAX_DB = 12f
        const val MAX_PARAMETRIC_BANDS = 10
        const val FLAT_ID = "plano"
    }
}

/** Efectos de tono, cada uno con interruptor e intensidad 0…1. */
@Serializable
data class ToneEffects(
    val bassBoost: Boolean = false,
    val bassBoostAmount: Float = 0.5f,
    val loudness: Boolean = false,
    val loudnessAmount: Float = 0.5f,
)

/** Espacialidad; intensidades 0…1. */
@Serializable
data class SpatialEffects(
    val ondaraSpatial: Boolean = false,
    val spatialAmount: Float = 0.5f,
    val crossfeed: Boolean = false,
    val crossfeedAmount: Float = 0.5f,
    val stereoWidth: Boolean = false,
    /** 0 = mono, 0.5 = original, 1 = el doble de lado (S). */
    val stereoWidthAmount: Float = 0.5f,
    /** Pide al sistema que espacialice (Android 12L+) cuando la salida lo permite. */
    val systemSpatializer: Boolean = true,
)

@Serializable
enum class OutputKind { SPEAKER, WIRED, BLUETOOTH, USB, OTHER }

/** Salida de audio actual. [id] es estable: "speaker", "wired", "bt:<nombre>", "usb:<nombre>". */
@Serializable
data class AudioOutput(val id: String, val name: String, val kind: OutputKind)

/** Estado del `Spatializer` del sistema (todo `false` antes de Android 12L). */
data class SystemSpatializerState(
    val supported: Boolean = false,
    val available: Boolean = false,
    val enabled: Boolean = false,
    /** `null` = sin sensor de cabeza en la salida actual. */
    val headTracking: Boolean? = null,
)

/** Una entrada del índice de AutoEq. */
@Serializable
data class AutoEqEntry(val model: String, val source: String, val path: String)

/** Todo lo que la pantalla necesita para dibujarse. */
data class AudioEffectsState(
    val enabled: Boolean = false,
    val profile: EqProfile = EqProfile(EqProfile.FLAT_ID, "Plano", builtIn = true),
    val tone: ToneEffects = ToneEffects(),
    val spatial: SpatialEffects = SpatialEffects(),
    val output: AudioOutput = AudioOutput("speaker", "Altavoz", OutputKind.SPEAKER),
    val system: SystemSpatializerState = SystemSpatializerState(),
    /** `true` mientras se mantiene presionado "Original" (A/B). */
    val bypass: Boolean = false,
    val presets: List<EqProfile> = emptyList(),
    /** Sesión de audio para el panel de efectos del sistema; 0 = sin sesión. */
    val audioSessionId: Int = 0,
    /** Hay una app de efectos del sistema que responde a `ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL`. */
    val systemPanelAvailable: Boolean = false,
)

/** Calidad real de lo que suena, para el indicador del reproductor. */
data class StreamInfo(
    val codec: String,
    val bitrate: Int,
    val sampleRateHz: Int? = null,
    val itag: Int? = null,
    val lossless: Boolean = false,
    val bitDepth: Int? = null,
)
