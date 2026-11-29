package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceTier

/**
 * Cómo se reproduce el vídeo de fondo (canvas) en cada nivel de rendimiento (v6 `ligero-video`). Pura, O(1).
 *
 * - FULL: comportamiento de siempre: dos ranuras con cruce de 350 ms en el bucle, sin topes.
 * - LIGHT en un equipo capaz (bajó de nivel por tirones o por elección): **se conserva el vídeo**, optimizado: un
 *   único decodificador (una ranura, bucle con `REPEAT_MODE_ONE`), solo decodificadores por hardware, ≤ 540p (720p
 *   si el decodificador lo admite a 30 fps), ≤ 30 fps, precarga solo con Wi‑Fi y nunca a la vez que el modo vídeo.
 * - LIGHT en gama baja: sin vídeo, como el modo ligero de v5 (probado en un teléfono real: decodificar el clip
 *   competía con la resolución del audio y daba tirones).
 * - MINIMAL: sin vídeo, portada estática.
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
const val LIGHT_VIDEO_FPS = 30

fun videoPlan(
    tier: PerformanceTier,
    hasHardwareDecoder: Boolean,
    canDo720: Boolean,
    lowEnd: Boolean,
    wifi: Boolean,
    videoModeOn: Boolean,
): VideoPlan = when (tier) {
    PerformanceTier.FULL -> VideoPlan(enabled = true, reason = "completo")
    PerformanceTier.MINIMAL -> VideoPlan(enabled = false, slots = 0, preload = false, reason = "nivel mínimo")
    PerformanceTier.LIGHT -> when {
        lowEnd -> VideoPlan(enabled = false, slots = 0, preload = false, reason = "ligero: equipo de gama baja")
        videoModeOn -> VideoPlan(enabled = false, slots = 0, preload = false, reason = "ligero: modo vídeo activo")
        !hasHardwareDecoder -> VideoPlan(enabled = false, slots = 0, preload = false, reason = "ligero: sin decodificador por hardware")
        else -> VideoPlan(
            enabled = true,
            maxHeight = if (canDo720) LIGHT_VIDEO_HEIGHT_HD else LIGHT_VIDEO_HEIGHT,
            maxFps = LIGHT_VIDEO_FPS,
            slots = 1,
            hardwareOnly = true,
            preload = wifi,
            reason = "ligero",
        )
    }
}
