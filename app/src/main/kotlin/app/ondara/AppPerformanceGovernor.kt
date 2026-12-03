package app.ondara

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.mutableIntStateOf
import androidx.metrics.performance.FrameData
import app.ondara.core.data.ApplicationScope
import app.ondara.core.designsystem.theme.DevicePerformance
import app.ondara.core.designsystem.theme.PerformanceMode
import app.ondara.core.domain.PerformanceGovernor
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.perf.FrameStats
import app.ondara.core.domain.perf.GovernorPolicy
import app.ondara.core.domain.perf.initialTier
import app.ondara.core.domain.perf.HardwareProfile
import app.ondara.core.domain.perf.SessionPerformance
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Module
@InstallIn(SingletonComponent::class)
abstract class PerformanceModule {
    @Binds abstract fun governor(impl: AppPerformanceGovernor): PerformanceGovernor
}

@Singleton
class AppPerformanceGovernor @Inject constructor(
    @ApplicationContext context: Context,
    private val repository: SettingsRepository,
    @ApplicationScope private val scope: CoroutineScope,
) : PerformanceGovernor {
    private val hardware = DevicePerformance.specs(context)

    private fun hardwareProfile(refreshHz: Float) = HardwareProfile(
        hardware.totalRamBytes, hardware.lowRamFlag, hardware.cores,
        if (Build.VERSION.SDK_INT >= 31) Build.VERSION.MEDIA_PERFORMANCE_CLASS else 0,
        refreshHz, DevicePerformance.isLowEnd(hardware),
    )

    /**
     * Antes de leer los ajustes y el refresco de la pantalla ya se aplica el nivel del hardware: un equipo de gama
     * baja no pasa por FULL durante el arranque (era el peor momento: todo se compone y anima a la vez).
     */
    override val tier = MutableStateFlow(initialTier(hardwareProfile(60f), null))
    override val status = MutableStateFlow(PerformanceStatus(tier = tier.value))
    override val showLiteNotice = MutableStateFlow(false)
    val fps = mutableIntStateOf(0)
    val overlayJank = mutableIntStateOf(0)
    private val recent = FrameStats()
    private var fpsStart = 0L
    private var observing = false
    private var frameCount = 0
    private var policy: GovernorPolicy? = null
    private var screen: String? = null
    private var refresh = 0f
    private var settings: UserSettings? = null
    private var shown = false
    private var saving = false
    private var severe = false

    private val saves = Channel<SessionPerformance>(Channel.CONFLATED)

    init {
        scope.launch {
            for (session in saves) {
                repository.update { it.copy(perfLastTier = session.tier.name, perfLastJankPercent = session.jankPercent) }
            }
        }
        scope.launch { repository.settings.collect { configure(it) } }
        val power = context.getSystemService(PowerManager::class.java)
        if (power != null) observePower(context, power)
    }

    private fun observePower(context: Context, power: PowerManager) {
        runCatching {
            context.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) = powerSave(power.isPowerSaveMode)
            }, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
            powerSave(power.isPowerSaveMode)
        }
        if (Build.VERSION.SDK_INT >= 29) runCatching {
            power.addThermalStatusListener { thermal(it >= PowerManager.THERMAL_STATUS_SEVERE) }
            thermal(power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE)
        }
    }

    @Synchronized private fun powerSave(value: Boolean) {
        saving = value
        policy?.powerSave(value)
        publish()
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
        refresh = value.takeIf { it > 0f } ?: 60f
        settings?.let(::configure)
    }

    @Synchronized private fun configure(prefs: UserSettings) {
        if (settings?.perfOverlay != prefs.perfOverlay) {
            recent.clear()
            fpsStart = 0L
            frameCount = 0
        }
        settings = prefs
        shown = shown || prefs.liteNoticeShown
        if (refresh == 0f) return
        val mode = PerformanceMode.from(prefs.performanceMode).name
        val current = policy
        if (current == null) {
            val previous = PerformanceTier.from(prefs.perfLastTier)?.let { SessionPerformance(it, prefs.perfLastJankPercent) }
            policy = GovernorPolicy(hardwareProfile(refresh), previous, mode, prefs.blurProbeJankPercent).apply {
                thermalSevere(severe)
                powerSave(saving)
            }
        } else {
            current.blurProbeMeasured(prefs.blurProbeJankPercent)
            current.configure(mode, refresh)
        }
        publish()
    }

    @Synchronized fun interaction() {
        if (policy?.interaction() == true) publish()
    }

    @Synchronized fun navigated(route: String) {
        screen = route
        policy?.navigated()
    }

    /**
     * Alta O(1), sin copiar FrameData ni su lista de estados. La ruta se etiqueta al navegar y la política
     * descarta por timestamp los frames en vuelo de la pantalla anterior. Solo el cierre recorre las B cubetas.
     */
    @Synchronized fun frame(data: FrameData) {
        if (!observing) return
        val now = data.frameStartNanos
        if (settings?.perfOverlay == true) {
            recent.add(data.frameDurationUiNanos, data.isJank)
            updateFps(now)
        }
        if (policy?.frame(data.frameDurationUiNanos, data.isJank, now, screen) == true) publish()
    }

    private fun updateFps(now: Long) {
        if (fpsStart == 0L) {
            fpsStart = now
            return
        }
        frameCount++
        if (now - fpsStart >= 1_000_000_000L) {
            overlayJank.intValue = recent.jankPercent().toInt()
            fps.intValue = (frameCount * 1_000_000_000L / (now - fpsStart)).toInt()
            fpsStart = now
            frameCount = 0
        }
    }

    private fun publish() {
        val next = policy?.status ?: return
        status.value = next
        tier.value = next.tier
        showLiteNotice.value = !shown && next.tier.isLite &&
            (next.mode == "AUTO" || next.reason == PerformanceReason.JANK || next.reason == PerformanceReason.THERMAL)
    }

    @Synchronized override fun dismissLiteNotice() {
        shown = true
        showLiteNotice.value = false
        scope.launch { repository.update { it.copy(liteNoticeShown = true) } }
    }

    @Synchronized fun pause() {
        observing = false
        recent.clear()
        fpsStart = 0L
        frameCount = 0
        policy?.resetWindow()
        publish()
        val session = policy?.session() ?: return
        saves.trySend(session)
    }

    companion object { const val SCREEN = "Pantalla" }
}
