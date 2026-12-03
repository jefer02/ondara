package app.ondara.core.domain

import app.ondara.core.model.PerformanceStatus
import app.ondara.core.model.PerformanceTier
import kotlinx.coroutines.flow.StateFlow

/**
 * Decide el nivel visual ([PerformanceTier]) a partir del ajuste del usuario, el hardware, los tirones reales
 * (JankStats), la temperatura y el ahorro de batería. Lo implementa `:app` (necesita la ventana) y lo leen la
 * raíz del tema y el reproductor. Nunca toca el audio.
 */
interface PerformanceGovernor {
    val tier: StateFlow<PerformanceTier>
    val status: StateFlow<PerformanceStatus>

    /** El aviso "Activamos el modo ligero…" debe mostrarse (una sola vez por instalación). */
    val showLiteNotice: StateFlow<Boolean>

    fun dismissLiteNotice()
}

/** Valores fijos (tests, previsualizaciones y Robolectric). */
class FixedPerformanceGovernor(tier: PerformanceTier = PerformanceTier.FULL) : PerformanceGovernor {
    override val tier: StateFlow<PerformanceTier> = kotlinx.coroutines.flow.MutableStateFlow(tier)
    override val status: StateFlow<PerformanceStatus> = kotlinx.coroutines.flow.MutableStateFlow(PerformanceStatus(tier))
    override val showLiteNotice: StateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false)
    override fun dismissLiteNotice() = Unit
}
