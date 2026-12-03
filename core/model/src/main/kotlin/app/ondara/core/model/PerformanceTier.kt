package app.ondara.core.model

/**
 * Nivel visual de la app (v6). Solo afecta a la **imagen**: nunca a la calidad ni a la ruta del audio.
 *
 * - [FULL]: vidrio líquido, blur en tiempo real, vídeo de fondo y carátulas animadas.
 * - [LIGHT]: sin vidrio ni blur en vivo; degradados estáticos; vídeo y carátulas animadas optimizados
 *   (decodificador por hardware, ≤ 720p, ≤ 30 fps, un solo decodificador de vídeo).
 * - [MINIMAL]: portadas estáticas, sin vídeo ni animaciones costosas.
 */
enum class PerformanceTier {
    FULL, LIGHT, MINIMAL;

    /** Un nivel por debajo (MINIMAL se queda igual). */
    fun lower(): PerformanceTier = entries[minOf(ordinal + 1, entries.lastIndex)]

    /** Un nivel por encima (FULL se queda igual). */
    fun higher(): PerformanceTier = entries[maxOf(ordinal - 1, 0)]

    /** Límite del lado mayor de las portadas decodificadas, en píxeles. */
    val maxArtworkPx: Int get() = when (this) {
        FULL -> 1440
        LIGHT -> 720
        MINIMAL -> 360
    }

    /** Compatibilidad con el modo ligero binario de v5 (`OndaraTheme.lite`). */
    val isLite: Boolean get() = this != FULL

    companion object {
        fun from(value: String?): PerformanceTier? = entries.firstOrNull { it.name == value }
    }
}

/** Por qué el gobernador está en el nivel actual (se muestra en Ajustes > Modo ligero). */
enum class PerformanceReason {
    /** Usuario eligió "Desactivado": siempre FULL. */
    USER_DISABLED,

    /** Usuario eligió "Siempre activo": LIGHT (o MINIMAL si hubo tirones graves). */
    USER_ALWAYS,

    /** Nivel inicial a partir del hardware (clase de rendimiento, RAM, núcleos, refresco). */
    HARDWARE,

    /** Nivel guardado de la sesión anterior. */
    PREVIOUS_SESSION,

    /** La sonda de desenfoque superó el umbral durante el onboarding. */
    BLUR_PROBE,

    /** Bajó por tirones medidos con JankStats. */
    JANK,

    /** Bajó temporalmente por temperatura severa. */
    THERMAL,

    /** Ahorro de batería del sistema activo. */
    POWER_SAVER,
}

/** Instantánea del gobernador para la UI y la superposición de depuración. */
data class PerformanceStatus(
    val tier: PerformanceTier = PerformanceTier.FULL,
    val reason: PerformanceReason = PerformanceReason.HARDWARE,
    /** "AUTO", "LITE" (siempre activo) o "FULL" (desactivado), como `UserSettings.performanceMode`. */
    val mode: String = UserSettings.PERFORMANCE_AUTO,
    /** % de frames con tirón en la última ventana, 0..100; `null` sin datos. */
    val jankPercent: Float? = null,
    /** p95 del tiempo de frame en ms de la última ventana; `null` sin datos. */
    val p95FrameMs: Float? = null,
    /** Presupuesto por frame según la frecuencia de refresco real. */
    val frameBudgetMs: Float = 16.6f,
    /** Pantalla (estado de `PerformanceMetricsState`) donde se midió el último tirón. */
    val jankScreen: String? = null,
)
