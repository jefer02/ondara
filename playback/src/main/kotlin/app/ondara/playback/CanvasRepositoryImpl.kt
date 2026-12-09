// Adaptado de Echo Music (https://github.com/EchoMusicApp/Echo-Music), GPL-3.0.
package app.ondara.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import app.ondara.core.data.SettingsCache
import app.ondara.core.domain.CanvasRepository
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.model.Canvas
import app.ondara.core.model.CanvasSource
import app.ondara.core.model.CanvasState
import app.ondara.core.model.Song
import app.ondara.source.canvas.AppleMusicCanvasProvider
import app.ondara.source.canvas.CanvasChain
import app.ondara.source.canvas.TidalCanvasProvider
import app.ondara.source.canvas.canvasAttempt
import app.ondara.source.resolver.StreamResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.client.HttpClient
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Caché exclusiva del canvas, separada de las descargas permanentes del usuario. */
@OptIn(UnstableApi::class)
@Singleton
class CanvasMediaCache @Inject constructor(@ApplicationContext context: Context, http: OkHttpClient) {
    private val cache = SimpleCache(
        File(context.cacheDir, "canvas-media"), LeastRecentlyUsedCacheEvictor(200L * 1024 * 1024), StandaloneDatabaseProvider(context),
    )
    val factory: CacheDataSource.Factory = CacheDataSource.Factory().setCache(cache)
        .setUpstreamDataSourceFactory(OkHttpDataSource.Factory(http)).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
}

/** Política común para resolver y precargar: el Wi-Fi restringe únicamente YouTube. */
@OptIn(UnstableApi::class)
@Singleton
class CanvasRepositoryImpl @Inject constructor(
    @ApplicationContext context: Context,
    http: HttpClient,
    resolver: StreamResolver,
    lyrics: LyricsRepository,
    store: RoomCanvasStore,
    private val settings: SettingsCache,
    private val mediaCache: CanvasMediaCache,
) : CanvasRepository {
    private val environment = VideoEnvironment(context) {}

    /**
     * Tope de altura de los clips de YouTube que se resuelvan a partir de ahora (0 = sin tope). Lo fija
     * [CanvasControllerImpl] según el nivel de rendimiento. Un canvas ya guardado en Room conserva su URL hasta
     * caducar; Apple Music y Tidal sirven un único MP4 sin alternativas.
     */
    @Volatile var maxClipHeight: Int = 0
    private val chain = CanvasChain(
        listOf(AppleMusicCanvasProvider(http), TidalCanvasProvider(http), YouTubeCanvasProvider(resolver, lyrics, { maxClipHeight }, ::youtubeAllowed)),
        store,
    )

    private fun youtubeAllowed() = !settings.value.offlineMode && environment.allowed(settings.value.videoBackground, settings.value.videoWifiOnly)

    fun permitted(canvas: Canvas): Boolean = settings.value.videoBackground &&
        (canvas.source != CanvasSource.YOUTUBE_CLIP || youtubeAllowed())

    private suspend fun resolve(song: Song): Canvas? {
        if (settings.value.offlineMode || !settings.value.videoBackground) return null
        return chain.resolve(song, youtubeAllowed())?.canvas?.takeIf(::permitted)
    }

    /** La próxima resolución de [song] vuelve a la red. */
    suspend fun invalidate(song: Song) = chain.invalidate(song)

    override fun observeCanvas(song: Song) = flow<CanvasState> {
        if (settings.value.offlineMode || !settings.value.videoBackground) {
            emit(CanvasState.Loading(song.id))
            emit(CanvasState.None(song.id))
        } else {
            chain.observeCanvas(song, youtubeAllowed()).collect { result ->
                val permitted = result !is CanvasState.Ready || permitted(result.canvas)
                emit(if (permitted) result else CanvasState.None(song.id))
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Precarga el inicio del clip sin adquirir reproductores, superficies ni decodificadores. */
    override suspend fun prefetch(song: Song) {
        withContext(Dispatchers.IO) {
            if (settings.value.offlineMode || !environment.visible) return@withContext
            val canvas = resolve(song) ?: return@withContext
            if (permitted(canvas) && environment.visible) canvasAttempt { mediaCache.warmClip(canvas) }
        }
    }
}

/** Configura el recorte en tiempo del medio original. O(1). */
internal fun Canvas.mediaItem(): MediaItem = MediaItem.Builder().setUri(url).setClippingConfiguration(
    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(clipStartMs).apply {
        clipEndMs?.let { setEndPositionMs(it) }
    }.build(),
).build()
