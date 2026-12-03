package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceTier

/**
 * Cómo se reproduce el vídeo de fondo (canvas) en cada nivel de rendimiento (v6 `ligero-video`). Pura, O(1).
 *
 * - FULL: comportamiento de siempre: dos ranuras con cruce de 350 ms en el bucle, sin topes.
 * - LIGHT en un equipo capaz (bajó de nivel por tirones o por elección): **se conserva el vídeo**, optimizado: un
 *   único decodificador (una ranura, bucle con `REPEAT_MODE_ONE`), solo decodificadores por hardware, ≤ 540p (720p
 *   si el decodificador lo admite a 30 fps), ≤ 30 fps, precarga solo con Wi‑Fi y nunca a la vez que el modo vídeo.
 * - LIGHT en gama baja (Helio, Unisoc, Snapdragon 4xx…): **también conserva los clips** (el usuario lo pidió
 *   expresamente tras probarlo en su teléfono), pero más ligeros: ≤ 480p, ≤ 30 fps, una ranura, solo hardware y
 *   precarga solo con Wi‑Fi. 480p ocupa menos de la mitad de ancho de banda de memoria que 720p.
 * - MINIMAL: solo al activar expresamente el vídeo. Entonces funciona igual que LIGHT en gama baja, sin precarga nunca: el clip solo se decodifica mientras se ve.
 */
data class VideoPlan(
    val enabled: Boolean,
    /** Altura máxima del clip; [Int.MAX_VALUE] = sin tope. */
    val maxHeight: Int = Int.MAX_VALUE,
    /** Fotogramas por segundo máximos; [Int.MAX_VALUE] = sin tope. */
    val maxFps: Int = Int.MAX_VALUE,
    /** Reproductores (decodificadores) simultáneos del canvas. */
    val slots: Int = 2,
    val hardwareOnly: Boolean = false,
    /** Precargar el clip de las canciones siguientes. */
    val preload: Boolean = true,
    /** Motivo legible (para `Log.d("OndaraPerf")` y el overlay de depuración). */
    val reason: String,
)

const val LIGHT_VIDEO_HEIGHT = 540
const val LIGHT_VIDEO_HEIGHT_HD = 720
const val LIGHT_VIDEO_HEIGHT_LOW = 480
const val LIGHT_VIDEO_FPS = 30

fun videoPlan(
    tier: PerformanceTier,
    hasHardwareDecoder: Boolean,
    canDo720: Boolean,
    lowEnd: Boolean,
    wifi: Boolean,
    videoModeOn: Boolean,
    videoExplicitlyEnabled: Boolean = false,
): VideoPlan {
    if (tier == PerformanceTier.FULL) return VideoPlan(enabled = true, reason = "completo")
    val name = if (tier == PerformanceTier.MINIMAL) "mínimo" else "ligero"
    return when {
        tier == PerformanceTier.MINIMAL && !videoExplicitlyEnabled ->
            VideoPlan(enabled = false, slots = 0, preload = false, reason = "mínimo: vídeo desactivado por defecto")
        videoModeOn -> VideoPlan(enabled = false, slots = 0, preload = false, reason = "$name: modo vídeo activo")
        !hasHardwareDecoder -> VideoPlan(enabled = false, slots = 0, preload = false, reason = "$name: sin decodificador por hardware")
        else -> VideoPlan(
            enabled = true,
            maxHeight = when {
                tier == PerformanceTier.MINIMAL || lowEnd -> LIGHT_VIDEO_HEIGHT_LOW
                canDo720 -> LIGHT_VIDEO_HEIGHT_HD
                else -> LIGHT_VIDEO_HEIGHT
            },
            maxFps = LIGHT_VIDEO_FPS,
            slots = 1,
            hardwareOnly = true,
            preload = wifi && tier == PerformanceTier.LIGHT,
            reason = if (lowEnd) "$name (gama baja)" else name,
        )
    }
}
