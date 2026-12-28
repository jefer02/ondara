// Ondara TV comparte con el teléfono el catálogo, los datos, el reproductor y el resolvedor (GPL-3.0, ver CREDITS.md).
package app.ondara.tv

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import app.ondara.core.data.ApplicationScope
import app.ondara.core.domain.perf.tvEffects
import app.ondara.core.model.PerformanceTier
import app.ondara.source.resolver.NewPipeStrategy
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import coil3.request.maxBitmapSize
import coil3.size.Size
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

@HiltAndroidApp
class TvApp : Application(), Configuration.Provider, SingletonImageLoader.Factory {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var newPipe: dagger.Lazy<NewPipeStrategy>

    @Inject lateinit var okHttp: OkHttpClient

    @Inject lateinit var governor: TvPerformanceGovernor

    @Inject lateinit var accounts: app.ondara.tv.accounts.TvAccountSession

    @Inject @ApplicationScope
    lateinit var scope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        super.onCreate()
        // Cero telemetría: ni ACRA ni informes. La extracción de NewPipe se calienta en segundo plano.
        scope.launch { newPipe.get().warmUp() }
        // Sincronización periódica de las cuentas de este televisor y fecha de la última (ver TvAccountSession).
        accounts.start()
    }

    /**
     * Coil comparte el OkHttp de la app. La caché en memoria y el tamaño máximo de portada dependen del nivel visual
     * (memoria limitada por nivel): en un televisor de 1–2 GB la caché de imágenes es lo que más memoria se lleva.
     */
    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val tiers = governor.tier
        fun budget(tier: PerformanceTier) = (Runtime.getRuntime().maxMemory() * tvEffects(tier).imageCacheFraction).toLong()
        return ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { okHttp }))
                add(Interceptor { chain ->
                    val limit = tiers.value.maxArtworkPx
                    chain.withRequest(chain.request.newBuilder().maxBitmapSize(Size(limit, limit)).build()).proceed()
                })
            }
            .crossfade(tiers.value != PerformanceTier.MINIMAL)
            .memoryCache {
                MemoryCache.Builder().maxSizeBytes(budget(tiers.value)).build().also { cache ->
                    scope.launch { tiers.collect { cache.maxSize = budget(it) } }
                }
            }
            .build()
    }
}
