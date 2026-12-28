package app.ondara.tv

import android.content.Context
import android.os.Build
import android.os.PowerManager
import androidx.metrics.performance.FrameData
import app.ondara.core.data.ApplicationScope
import app.ondara.core.domain.PerformanceGovernor
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.perf.GovernorPolicy
import app.ondara.core.domain.perf.SessionPerformance
import app.ondara.core.domain.perf.TvHardware
import app.ondara.core.domain.perf.TvProbe
import app.ondara.core.domain.perf.TvVisualMode
import app.ondara.core.domain.perf.governorProfile
import app.ondara.core.domain.perf.tvCeiling
import app.ondara.core.domain.perf.tvTierStart
import app.ondara.core.domain.perf.tvVideoCeiling
import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceStatus
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.UserSettings
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Module
@InstallIn(SingletonComponent::class)
abstract class TvPerformanceModule {
    @Binds abstract fun governor(impl: TvPerformanceGovernor): PerformanceGovernor
}

/** Lo que muestra Ajustes → Calidad visual: modo, nivel efectivo y medición. */
data class TvPerformanceSnapshot(
    val mode: TvVisualMode = TvVisualMode.AUTO,
    val status: PerformanceStatus = PerformanceStatus(PerformanceTier.LIGHT),
    val hardware: TvHardware? = null,
    /** % de fotogramas lentos en la prueba del primer inicio; `null` si aún no se hizo. */
    val probePercent: Float? = null,
)

/**
 * Nivel visual de Ondara TV. Usa el perfil propio de TV (`tvInitialTier`) dentro de la misma ventana de tirones que el
 * teléfono (`GovernorPolicy` con JankStats), así que en Automático baja de nivel ante tirones repetidos y solo prueba
 * uno superior en la sesión siguiente. Los modos Alto, Medio y Bajo son fijos. Nunca toca el audio.
 */
@Singleton
class TvPerformanceGovernor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : PerformanceGovernor {
    @Volatile private var hardware: TvHardware = TvDeviceProbe.memory(context, 60f)

    /** Antes de leer los ajustes ya se aplica el techo del hardware (sin prueba: nunca empieza en alto). */
    override val tier = MutableStateFlow(tvCeiling(hardware, -1f))
    override val status = MutableStateFlow(PerformanceStatus(tier.value, PerformanceReason.HARDWARE, "AUTO"))
    override val showLiteNotice: StateFlow<Boolean> = MutableStateFlow(false)
    override fun dismissLiteNotice() = Unit

    private val _snapshot = MutableStateFlow(TvPerformanceSnapshot(hardware = hardware))
    val snapshot: StateFlow<TvPerformanceSnapshot> = _snapshot.asStateFlow()

    /** `true` hasta que el primer inicio haya medido la prueba de animación. */
    private val _needsProbe = MutableStateFlow(false)
    val needsProbe: StateFlow<Boolean> = _needsProbe.asStateFlow()

    private var policy: GovernorPolicy? = null
    private var settings: UserSettings? = null
    private var mode = TvVisualMode.AUTO
    private var refresh = 0f
    private var observing = false
    private var severe = false
    private val saves = Channel<SessionPerformance>(Channel.CONFLATED)

    init {
        scope.launch {
            for (session in saves) {
                repository.update { it.copy(perfLastTier = session.tier.name, perfLastJankPercent = session.jankPercent) }
            }
        }
        scope.launch { repository.settings.collect { configure(it) } }
        scope.launch(Dispatchers.Default) {
            val decoders = TvDeviceProbe.decoders()
            synchronized(this@TvPerformanceGovernor) {
                hardware = hardware.copy(decoders = decoders)
                publish()
            }
        }
        val power = context.getSystemService(PowerManager::class.java)
        if (power != null && Build.VERSION.SDK_INT >= 29) runCatching {
            power.addThermalStatusListener { thermal(it >= PowerManager.THERMAL_STATUS_SEVERE) }
            thermal(power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
        }
    }

    /** ¿Hay decodificador por hardware para los clips de fondo y los vídeos? (lo usa el nivel medio). */
    val clipHardware: Boolean get() = tvVideoCeiling(hardware.decoders).canPlayVideo || hardware.decoders.isEmpty()

    /**
     * Altura máxima del vídeo de fondo: lo que decodifica el hardware, sin pasar de la pantalla (una caja de 720p no
     * gana nada bajando 1080p). Sin datos de decodificadores todavía, 720p.
     */
    val videoMaxHeight: Int get() {
        val decodable = tvVideoCeiling(hardware.decoders).maxHeight.takeIf { it > 0 } ?: VIDEO_FALLBACK_HEIGHT
        val screen = context.resources.displayMetrics.let { maxOf(it.widthPixels, it.heightPixels) * 9 / 16 }
        return minOf(decodable, if (screen >= FULL_HD) FULL_HD else VIDEO_FALLBACK_HEIGHT)
    }

    @Synchronized private fun thermal(value: Boolean) {
        severe = value
        policy?.thermalSevere(value)
        publish()
    }

    @Synchronized fun resume(refreshHz: Float) {
        observing = true
        policy?.resetWindow()
        refreshRate(refreshHz)
    }

    @Synchronized fun refreshRate(value: Float) {
        val hz = value.takeIf { it > 0f } ?: 60f
        if (hz != refresh) hardware = hardware.copy(refreshHz = hz)
        refresh = hz
        settings?.let(::configure)
    }

    @Synchronized private fun configure(prefs: UserSettings) {
        val previousSettings = settings
        settings = prefs
        mode = TvVisualMode.from(prefs.tvVisualMode)
        _needsProbe.value = prefs.blurProbeJankPercent < 0f
        if (refresh == 0f) {
            publish()
            return
        }
        val probeChanged = previousSettings?.blurProbeJankPercent != prefs.blurProbeJankPercent
        if (policy == null || probeChanged) {
            val previous = PerformanceTier.from(prefs.perfLastTier)?.let { SessionPerformance(it, prefs.perfLastJankPercent) }
            policy = GovernorPolicy(
                hardware.governorProfile(refresh), previous, "AUTO", prefs.blurProbeJankPercent, tvTierStart(hardware),
            ).apply { thermalSevere(severe) }
        } else {
            policy?.configure("AUTO", refresh)
        }
        publish()
    }

    /** Resultado de la prueba oculta del primer inicio. Se guarda: no se repite en cada arranque. */
    fun probeMeasured(probe: TvProbe) {
        val percent = probe.slowPercent.takeIf { it >= 0f } ?: 0f
        scope.launch { repository.update { it.copy(blurProbeJankPercent = percent) } }
    }

    fun setMode(next: TvVisualMode) {
        scope.launch { repository.update { it.copy(tvVisualMode = next.name) } }
    }

    @Synchronized fun interaction() {
        if (policy?.interaction() == true) publish()
    }

    @Synchronized fun navigated() {
        policy?.navigated()
    }

    @Synchronized fun frame(data: FrameData) {
        if (!observing || mode != TvVisualMode.AUTO) return
        if (policy?.frame(data.frameDurationUiNanos, data.isJank, data.frameStartNanos, null) == true) publish()
    }

    @Synchronized fun pause() {
        observing = false
        policy?.resetWindow()
        publish()
        if (mode != TvVisualMode.AUTO) return
        val session = policy?.session() ?: return
        saves.trySend(session)
    }

    private fun publish() {
        val fixed = mode.fixedTier
        val auto = policy?.status ?: PerformanceStatus(tvCeiling(hardware, settings?.blurProbeJankPercent ?: -1f), PerformanceReason.HARDWARE, "AUTO")
        val next = if (fixed != null) {
            PerformanceStatus(fixed, PerformanceReason.USER_ALWAYS, mode.name, auto.jankPercent, auto.p95FrameMs, auto.frameBudgetMs)
        } else {
            auto
        }
        status.value = next
        tier.value = next.tier
        _snapshot.value = TvPerformanceSnapshot(
            mode = mode,
            status = next,
            hardware = hardware,
            probePercent = settings?.blurProbeJankPercent?.takeIf { it >= 0f },
        )
    }
}

private const val FULL_HD = 1080
private const val VIDEO_FALLBACK_HEIGHT = 720
