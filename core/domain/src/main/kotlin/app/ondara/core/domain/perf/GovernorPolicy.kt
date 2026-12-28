package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceStatus
import app.ondara.core.model.PerformanceTier

data class HardwareProfile(
    val ramBytes: Long,
    val lowRam: Boolean,
    val cores: Int,
    val mediaClass: Int,
    val refreshHz: Float,
    val lowEnd: Boolean,
)

data class SessionPerformance(val tier: PerformanceTier, val jankPercent: Float)

/**
 * Nivel con el que arranca una sesión. El teléfono usa [initialTier]; la TV inyecta su propio perfil
 * (`tvInitialTier`) sin tocar el comportamiento del teléfono.
 */
fun interface TierStart {
    fun tier(specs: HardwareProfile, previous: SessionPerformance?, blurProbeJankPercent: Float): PerformanceTier
}

/** Techo físico y prueba de un solo escalón tras una sesión estable. Tiempo y espacio O(1). */
fun initialTier(specs: HardwareProfile, previous: SessionPerformance?, blurProbeJankPercent: Float = -1f): PerformanceTier {
    val ceiling = when {
        specs.lowRam || specs.ramBytes in 1L..(2L shl 30) -> PerformanceTier.MINIMAL
        // Gama baja (incluidos todos los Helio) antes que la clase de rendimiento: siempre arranca en ligero.
        specs.lowEnd || specs.cores in 1..4 || specs.refreshHz in 1f..49f -> PerformanceTier.LIGHT
        blurProbeJankPercent > BLUR_PROBE_LIMIT -> PerformanceTier.LIGHT
        specs.mediaClass >= 31 -> PerformanceTier.FULL
        else -> PerformanceTier.FULL
    }
    if (previous == null) return ceiling
    val candidate = if (previous.jankPercent >= 0f && previous.jankPercent < 5f) previous.tier.higher() else previous.tier
    return maxOf(ceiling, candidate)
}

/**
 * Ventanas de cinco segundos en tiempo monótono (ns). Cada alta cuesta O(1), salvo el cierre O(B).
 * El histograma incluye todos los fotogramas de la ventana con espacio O(B), incluso a 120 Hz.
 * FULL respeta el límite térmico del sistema y permite ignorar el ahorro de batería.
 */
class GovernorPolicy(
    specs: HardwareProfile,
    previous: SessionPerformance?,
    mode: String,
    blurProbeJankPercent: Float = -1f,
    tierStart: TierStart = TierStart(::initialTier),
    private val clock: () -> Long = System::nanoTime,
) {
    private var autoTier = tierStart.tier(specs, previous, blurProbeJankPercent)
    private val reactFast = specs.lowEnd || specs.lowRam
    private var autoReason = when {
        autoTier != tierStart.tier(specs, previous, -1f) -> PerformanceReason.BLUR_PROBE
        previous == null -> PerformanceReason.HARDWARE
        else -> PerformanceReason.PREVIOUS_SESSION
    }
    private var alwaysTier = PerformanceTier.LIGHT
    private var mode = mode
    private var severe = false
    private var saving = false
    private var hz = validHz(specs.refreshHz)
    private val frames = FrameHistogram()
    private var overBudget = 0L
    private var thresholdNs = 1_500_000_000.0 / hz
    private var start = clock() + WINDOW
    private var ignoreUntil = start
    private var active = false
    private var count = 0L
    private var slow = 0L
    private var sessionCount = 0L
    private var sessionSlow = 0L
    private var strikes = 0
    private var percent: Float? = null
    private var p95: Float? = null
    var jankScreen: String? = null
        private set

    val status: PerformanceStatus get() {
        val base = when (mode) {
            "FULL" -> PerformanceTier.FULL
            "LITE" -> alwaysTier
            else -> autoTier
        }
        val limited = if (saving && mode != "FULL") maxOf(base, PerformanceTier.LIGHT) else base
        val reason = when {
            severe -> PerformanceReason.THERMAL
            limited != base -> PerformanceReason.POWER_SAVER
            mode == "FULL" -> PerformanceReason.USER_DISABLED
            mode == "LITE" && alwaysTier == PerformanceTier.LIGHT -> PerformanceReason.USER_ALWAYS
            mode == "LITE" -> PerformanceReason.JANK
            else -> autoReason
        }
        return PerformanceStatus(if (severe) limited.lower() else limited, reason, mode, percent, p95, 1000f / hz, jankScreen)
    }

    /** El onboarding puede terminar cuando el gobernador ya está observando la primera sesión. */
    fun blurProbeMeasured(percent: Float) {
        if (percent > BLUR_PROBE_LIMIT && autoTier == PerformanceTier.FULL) {
            autoTier = PerformanceTier.LIGHT
            autoReason = PerformanceReason.BLUR_PROBE
        }
    }

    fun thermalSevere(value: Boolean) { severe = value }
    fun powerSave(value: Boolean) { saving = value }
    fun interaction(): Boolean {
        val now = clock()
        val changed = advance(now)
        if (now >= ignoreUntil) active = true
        return changed
    }
    fun navigated() { ignoreUntil = maxOf(ignoreUntil, clock() + 500_000_000L) }

    fun configure(newMode: String, refreshHz: Float) {
        val refresh = validHz(refreshHz)
        if (newMode == mode && hz == refresh) return
        resetWindow()
        hz = refresh
        mode = newMode
        thresholdNs = 1_500_000_000.0 / hz
    }

    /** Descarta la ventana incompleta al interrumpirse la observación. */
    fun resetWindow() {
        val now = clock()
        advance(now)
        if (active && mode == "AUTO") {
            sessionCount += count
            sessionSlow += slow
        }
        start = maxOf(now, start)
        strikes = 0
        clearWindow()
    }

    /** La instantánea solo cambia al cerrar ventana o al cambiar la ruta del último tirón. */
    fun frame(durationNs: Long, isJank: Boolean, timestamp: Long, screen: String? = null): Boolean {
        val changed = advance(timestamp)
        if (timestamp < start || timestamp < ignoreUntil) return changed
        frames.add(durationNs)
        if (durationNs > thresholdNs) overBudget++
        count++
        if (isJank) slow++
        if (isJank && screen != null && screen != jankScreen) {
            jankScreen = screen
            return true
        }
        return changed
    }

    /** Solo AUTO enseña al siguiente arranque. Los límites transitorios se quedan en la sesión. O(1). */
    fun session(): SessionPerformance? {
        val pending = active && mode == "AUTO"
        val total = sessionCount + if (pending) count else 0L
        if (total == 0L) return null
        return SessionPerformance(autoTier, 100f * (sessionSlow + if (pending) slow else 0L) / total)
    }

    private fun advance(now: Long): Boolean {
        val elapsed = now - start
        if (elapsed < WINDOW) return false
        if (active && count > 0) closeValid() else strikes = 0
        if (elapsed / WINDOW > 1) strikes = 0
        start += elapsed / WINDOW * WINDOW
        clearWindow()
        return true
    }

    private fun closeValid() {
        val rate = 100f * slow / count
        val duration = frames.p95Ms(count)
        percent = rate
        p95 = duration
        if (mode == "AUTO") {
            sessionCount += count
            sessionSlow += slow
        }
        // p95 real por encima del umbral, incluso cuando ambos caen en la misma cubeta de 1 ms.
        strikes = if (rate > 15f && overBudget > count / 20) strikes + 1 else 0
        // Gama baja con tirones graves (> 30 % y el 10 % por encima del umbral): basta una ventana. En equipos
        // capaces un pico aislado (abrir una pantalla pesada) no baja el nivel.
        val severeJank = reactFast && rate > SEVERE_RATE && overBudget > count / 10
        if (strikes == 2 || (strikes == 1 && severeJank)) {
            if (mode == "AUTO" && autoTier != PerformanceTier.MINIMAL) {
                autoTier = autoTier.lower()
                autoReason = PerformanceReason.JANK
            }
            if (mode == "LITE") alwaysTier = alwaysTier.lower()
            strikes = 0
        }
    }

    private fun clearWindow() {
        active = false
        count = 0
        slow = 0
        overBudget = 0
        frames.clear()
    }

    private fun validHz(value: Float) = if (value in 1f..1000f) value else 60f

    private companion object { const val WINDOW = 5_000_000_000L }
}

private const val BLUR_PROBE_LIMIT = 20f
private const val SEVERE_RATE = 30f
