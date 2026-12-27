// Ondara parte en su v8 de las ideas de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0, realidkroo),
// que a su vez es un fork de ViviMusic y Metrolist. Ver CREDITS.md.
package app.ondara

import android.app.Application
import android.content.Context
import android.os.StrictMode
import android.util.Log
import app.ondara.core.domain.PerformanceGovernor
import app.ondara.core.model.PerformanceTier
import androidx.core.content.edit
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.ondara.core.data.ApplicationScope
import app.ondara.core.designsystem.theme.DevicePerformance
import app.ondara.core.domain.PerfLog
import app.ondara.core.domain.SettingsRepository
import app.ondara.source.resolver.NewPipeStrategy
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.intercept.Interceptor
import coil3.request.maxBitmapSize
import coil3.size.Size
import coil3.request.crossfade
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.acra.ReportField
import org.acra.builder.ReportBuilder
import org.acra.collector.Collector
import org.acra.config.CoreConfiguration
import org.acra.data.CrashReportData
import org.acra.data.StringFormat
import org.acra.ktx.initAcra
import org.acra.sender.ReportSender
import org.acra.sender.ReportSenderFactory

@HiltAndroidApp
class OndaraApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var newPipe: dagger.Lazy<NewPipeStrategy>

    @Inject lateinit var okHttp: OkHttpClient

    @Inject lateinit var downloads: dagger.Lazy<app.ondara.core.domain.DownloadRepository>

    @Inject lateinit var governor: dagger.Lazy<PerformanceGovernor>

    @Inject lateinit var settings: SettingsRepository

    @Inject lateinit var servers: dagger.Lazy<app.ondara.core.domain.provider.ServerRepository>

    @Inject lateinit var artworkCleanup: dagger.Lazy<app.ondara.core.data.ArtworkSecretsCleanup>

    @Inject @ApplicationScope
    lateinit var scope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    /**
     * Cero telemetría por defecto. ACRA solo se inicializa si el usuario lo activó (opt-in), y aun
     * así los informes se quedan en el dispositivo ([LocalCrashSenderFactory]).
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        if (base.getSharedPreferences(CRASH_PREFS, MODE_PRIVATE).getBoolean(CRASH_ENABLED, false)) {
            initAcra {
                buildConfigClass = BuildConfig::class.java
                reportFormat = StringFormat.JSON
                reportContent = listOf(ReportField.APP_VERSION_NAME, ReportField.ANDROID_VERSION)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
            StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().detectAll().penaltyLog().build())
        }
        if (BuildConfig.PLAYBACK_TRACE) PerfLog.sink = { Log.d("OndaraPerf", it) }
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            settings.settings.map { it.downloadsWifiOnly }.distinctUntilChanged().collect {
                downloads.get().restorePending()
            }
        }
        // La extensión de audio también es un servicio que el usuario configura: puede ir por http:// (CleartextPolicy).
        scope.launch {
            settings.settings.map { it.extensionEndpoint }.distinctUntilChanged().collect { endpoint ->
                app.ondara.core.network.CleartextPolicy.configure("extension", listOf(endpoint).filter(String::isNotBlank))
            }
        }
        scope.launch { newPipe.get().warmUp() }
        // Una vez: las portadas de Subsonic guardadas por versiones anteriores llevaban credenciales en la URL.
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { artworkCleanup.get().runOnce() } }
        // Espejo del ajuste en SharedPreferences: es lo único legible de forma síncrona en attachBaseContext.
        scope.launch {
            settings.settings.map { it.crashReports }.distinctUntilChanged().collect { enabled ->
                getSharedPreferences(CRASH_PREFS, MODE_PRIVATE).edit { putBoolean(CRASH_ENABLED, enabled) }
            }
        }
    }

    /**
     * Coil comparte el OkHttp de la app (mismo pool de conexiones que el resto de la red). En equipos de gama baja
     * la caché en memoria se limita al 15 % de la RAM de la app (menos presión del recolector y menos cierres por
     * memoria) y no hay fundido al cargar cada portada.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val lowEnd = DevicePerformance.isLowEnd(this)
        val tiers = governor.get().tier
        fun budget(tier: PerformanceTier): Long {
            val fraction = when (tier) {
                PerformanceTier.FULL -> 0.25
                PerformanceTier.LIGHT -> LOW_END_IMAGE_CACHE
                PerformanceTier.MINIMAL -> 0.08
            }
            return (Runtime.getRuntime().maxMemory() * fraction).toLong()
        }
        return ImageLoader.Builder(context)
            .components {
                add(ServerArtworkFetcher.Factory { servers.get() })
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttp }))
                add(Interceptor { chain ->
                    val limit = tiers.value.maxArtworkPx
                    val request = chain.request.newBuilder().maxBitmapSize(Size(limit, limit)).build()
                    chain.withRequest(request).proceed()
                })
            }
            .crossfade(!lowEnd)
            .memoryCache {
                MemoryCache.Builder().maxSizeBytes(budget(tiers.value)).build().also { cache ->
                    scope.launch { tiers.collect { cache.maxSize = budget(it) } }
                }
            }
            .build()
    }

    private companion object {
        const val CRASH_PREFS = "crash"
        const val CRASH_ENABLED = "enabled"
        const val LOW_END_IMAGE_CACHE = 0.15
    }
}

/** La traza que escribe ACRA en su cola local pasa por el mismo filtro que el informe final. */
class SafeCrashCollector : Collector {
    override fun collect(context: Context, config: CoreConfiguration, reportBuilder: ReportBuilder, crashReportData: CrashReportData) {
        val trace = reportBuilder.exception?.stackTraceToString() ?: return
        collectedCrashStack(trace)?.let { crashReportData.put(ReportField.STACK_TRACE, it) }
    }
}

/** Guarda cada informe como JSON en `Android/data/<app>/files/crash/`; no hay envío por red. */
class LocalCrashSenderFactory : ReportSenderFactory {
    override fun create(context: Context, config: CoreConfiguration): ReportSender = object : ReportSender {
        override fun send(context: Context, errorContent: CrashReportData) {
            val report = SafeCrashReport.parse(errorContent.toJSON()) ?: return
            val dir = crashDirectory(context.getExternalFilesDir(null) ?: context.filesDir).apply { mkdirs() }
            File(dir, "crash-${System.currentTimeMillis()}.json").writeText(report.asJson())
            // Solo se conservan los 10 más recientes.
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(10)?.forEach { it.delete() }
        }
    }
}
