package app.ondara.playback

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import android.media.AudioFormat
import android.media.MediaCrypto
import android.media.MediaFormat
import android.os.Build
import androidx.media3.common.MimeTypes
import androidx.media3.common.Format
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.extractor.FlacStreamMetadata
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RendererConfiguration
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import androidx.media3.exoplayer.source.SampleStream
import app.ondara.core.data.SettingsCache
import app.ondara.core.domain.PerfLog
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.domain.provider.StreamCandidate
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.domain.provider.pickCandidate
import app.ondara.core.domain.provider.toStreamingTier
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.domain.audio.engine.allowsMixer
import app.ondara.playback.audio.EffectsHub
import app.ondara.playback.audio.FlacReference
import app.ondara.playback.audio.OndaraEffectsProcessor
import app.ondara.core.model.ResolvedStream
import app.ondara.core.model.Song
import app.ondara.core.usbaudio.IsoStreamFactory
import app.ondara.playback.audio.UsbDirectAudioSink
import app.ondara.playback.audio.UsbDirectOpenResult
import app.ondara.playback.audio.UsbDirectOutput
import app.ondara.playback.audio.UsbDirectTarget
import app.ondara.playback.audio.UsbPcm
import app.ondara.playback.audio.UsbRouteInfo
import app.ondara.playback.audio.directAlts
import app.ondara.playback.audio.dopMarker
import app.ondara.source.resolver.StreamResolver
import app.ondara.source.resolver.StreamProbe
import app.ondara.core.domain.KeyedMutex
import kotlinx.coroutines.Dispatchers
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Optional
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

internal const val SONG_SCHEME = "ondara"

@OptIn(UnstableApi::class)
fun Song.toMediaItem(): MediaItem = MediaItem.Builder()
    .setMediaId(id)
    .setUri(playbackUri())
    .setCustomCacheKey(id.takeUnless { isLocal })
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artistLine)
            .setAlbumTitle(album?.title)
            .setDurationMs(durationSec.takeIf { it > 0 }?.times(1000L))
            .setArtworkUri(thumbnailUrl?.let(Uri::parse))
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .build(),
    )
    .build()

private fun Song.playbackUri(): Uri {
    if (!isLocal) return Uri.Builder().scheme(SONG_SCHEME).authority("song").appendPath(id).build()
    val value = id.removePrefix(Song.LOCAL_PREFIX)
    return (if (value.startsWith("content://")) value else Uri.decode(value)).toUri().takeIf { it.scheme == ContentResolver.SCHEME_CONTENT } ?: Uri.EMPTY
}

/** Reconstruye un [Song] mínimo desde un MediaItem ajeno (p. ej. pedido por Android Auto). */
internal fun MediaItem.toSong(): Song = Song(
    id = mediaId,
    title = mediaMetadata.title?.toString().orEmpty(),
    artists = listOfNotNull(mediaMetadata.artist?.toString()?.let { ArtistRef(null, it) }),
    thumbnailUrl = mediaMetadata.artworkUri?.toString(),
)

/** Las dos cachés en disco: descargas (permanente) y streaming (LRU de 256 MB). */
@OptIn(UnstableApi::class)
@Singleton
class PlaybackCaches @Inject constructor(@ApplicationContext context: Context, internal val probe: StreamProbe) {
    private val database = StandaloneDatabaseProvider(context)
    val downloads = SimpleCache(File(context.filesDir, "downloads"), NoOpCacheEvictor(), database)
    internal val files = DownloadFiles(downloads)
    val streaming = SimpleCache(File(context.cacheDir, "stream"), LeastRecentlyUsedCacheEvictor(256L * 1024 * 1024), database)
}

/**
 * Amplitud RMS del PCM que pasa por el sink (0..1), para el tema Neón.
 * No necesita permiso de micrófono: se mide el audio propio con un `TeeAudioProcessor`.
 * O(n) sobre las muestras de cada buffer, submuestreadas ×4.
 */
@OptIn(UnstableApi::class)
@Singleton
class AmplitudeMeter @Inject constructor() {
    val amplitude = MutableStateFlow(0f)

    internal fun tap(ownsOutput: () -> Boolean): TeeAudioProcessor = TeeAudioProcessor(object : TeeAudioProcessor.AudioBufferSink {
        private var encoding = C.ENCODING_PCM_16BIT

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            this.encoding = encoding
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (ownsOutput()) measure(buffer, encoding)
        }
    })

    private fun measure(buffer: ByteBuffer, encoding: Int) {
        var sum = 0.0
        var count = 0
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                val samples = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                var i = samples.position()
                while (i < samples.limit()) {
                    val v = samples.get(i) / 32768.0
                    sum += v * v
                    count++
                    i += 4
                }
            }
            C.ENCODING_PCM_FLOAT -> {
                val samples = buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
                var i = samples.position()
                while (i < samples.limit()) {
                    val v = samples.get(i).toDouble()
                    sum += v * v
                    count++
                    i += 4
                }
            }
            else -> return
        }
        if (count == 0) return
        val rms = sqrt(sum / count).toFloat()
        // Ataque rápido, caída lenta: el pulso se ve musical y no parpadea.
        val previous = amplitude.value
        amplitude.value = if (rms > previous) rms.coerceAtMost(1f) else previous * 0.86f + rms * 0.14f
    }
}

@OptIn(UnstableApi::class)
@Singleton
class PlayerFactory @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttp: OkHttpClient,
    private val caches: PlaybackCaches,
    private val resolver: StreamResolver,
    private val settings: SettingsCache,
    private val meter: AmplitudeMeter,
    private val effects: EffectsHub,
    private val soundMixers: SoundMixerFactory,
    private val servers: ServerRepository,
    private val routes: app.ondara.playback.audio.AudioRouteMonitorImpl,
    private val isoStreamFactory: Optional<IsoStreamFactory>,
) {
    internal data class StreamSelection(val quality: AudioQuality, val stream: ResolvedStream, val endpoint: String = "") {
        val cacheId = streamKey(catalogStreamCacheId(stream, endpoint), quality)
    }

    /** Versión elegida de una canción de servidor/extensión (lo que el servidor declara). */
    internal data class ProviderSelection(val quality: AudioQuality, val candidate: StreamCandidate, val expiresMs: Long)

    internal val network = PlaybackNetwork(context)
    private val providerLocks = KeyedMutex()
    private val catalogVideos = LruCache<String, Song>(512)

    internal fun rememberCatalogVideo(song: Song) {
        if (!song.isLocal && !song.id.startsWith(SERVER_PREFIX) && song.isMusicVideo()) catalogVideos.put(song.id, song)
    }

    private val selections = LruCache<String, StreamSelection>(128)
    private data class Renewal(val id: String, val selection: StreamSelection, val untilMs: Long)
    private val renewal = AtomicReference<Renewal?>()
    private val providerSelections = LruCache<String, ProviderSelection>(128)

    internal fun effectiveStreamQuality(server: Boolean = false): AudioQuality {
        val clean = routes.cleanAudioRequested || routes.usbDirect.value.claimed || routes.route.value?.kind == AudioRouteKind.USB_DAC
        return network.estimator.state.value.quality(settings.value, clean, server)
    }

    internal fun streamSelection(id: String): StreamSelection? = selections.get(id)

    /**
     * Olvida el enlace elegido para [id] antes de reintentar desde cero: un enlace que falló no se vuelve a usar
     * aunque siga dentro de su TTL. Los bytes ya guardados se conservan (la clave no depende de la URL). O(q).
     */
    internal fun forget(id: String) {
        selections.remove(id)
        renewal.getAndUpdate { if (it?.id == id) null else it }
        if (!id.startsWith(SERVER_PREFIX) && !id.startsWith(Song.LOCAL_PREFIX)) {
            AudioQuality.entries.map { it.forYouTube() }.distinct().forEach { resolver.invalidate(id, it) }
        } else {
            providerSelections.remove(id)
        }
    }

    /** YouTube firma cada enlace para la IP que lo pidió: al cambiar de red (wifi ↔ datos) todos darían 403. O(c). */
    private fun forgetAll() {
        selections.evictAll()
        renewal.set(null)
        resolver.clear()
    }

    init {
        network.onChanged = ::forgetAll
    }

    internal fun providerSelection(id: String): ProviderSelection? = providerSelections.get(id)

    /** Proveedor dueño de un id prefijado (`srv.<id>:…`), o `null` para YouTube Music. O(p). */
    private fun providerFor(id: String): MusicProvider? =
        if (id.startsWith(SERVER_PREFIX)) servers.providers.value.firstOrNull { id.startsWith(it.id + ":") } else null

    /**
     * Precarga y reproducción comparten la misma representación aunque rote la firma. O(1).
     */
    private fun streamingFactory(upstream: DataSource.Factory, serverQuality: AudioQuality) =
        CacheDataSource.Factory()
            .setCache(caches.streaming).setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory { spec ->
                val id = requireNotNull(spec.key ?: spec.streamSongId())
                if (id.startsWith(SERVER_PREFIX)) streamKey(id, serverQuality) else id
            }
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /** Las descargas completas y documentos locales se abren antes de resolver fuentes de catálogo. */
    fun dataSourceFactory(): DataSource.Factory {
        val upstream = OkHttpDataSource.Factory(okHttp)
        val http = DataSource.Factory { TimedAudioSource(upstream.createDataSource(), network.estimator) }
        return DataSource.Factory {
            val quality = effectiveStreamQuality()
            val serverQuality = effectiveStreamQuality(server = true)
            val providers = ResolvingDataSource.Factory(http) { spec ->
                val id = spec.streamSongId()
                if (id != null && id.startsWith(SERVER_PREFIX)) resolveProvider(spec, id, serverQuality) else spec
            }
            val streaming = streamingFactory(providers, serverQuality)
            var pinned: Pair<String, StreamSelection>? = null
            val catalog = ResolvingDataSource.Factory(streaming) { spec ->
                val id = spec.streamSongId()
                if (id == null || id.startsWith(SERVER_PREFIX)) spec else {
                    val selection = pinned?.takeIf { it.first == id }?.second ?: selectCatalog(id, quality).also {
                        pinned = id to it
                    }
                    spec.forCatalogStream(selection)
                }
            }
            val remote = DefaultDataSource.Factory(context, catalog)
            val uncached = DefaultDataSource.Factory(context, providers)
            val cached = downloadOrStream(caches.downloads, remote.createDataSource())
            FirstByteSource(RoutingDataSource(cached, uncached.createDataSource()) { spec ->
                spec.streamSongId() == null || spec.key?.let(::providerFor)?.capabilities?.cacheAllowed == false
            })
        }
    }

    /**
     * O(b) con b ≤ 256 KiB. CacheWriter comparte los bytes de la misma fuente con los lectores
     * que reproduzcan o analicen la pista.
     */
    suspend fun prefetch(id: String, requested: AudioQuality, maxBytes: Long) {
        if (settings.value.offlineMode || id.startsWith(Song.LOCAL_PREFIX) || caches.downloads.completeLength(id) > 0) return
        // Media3 se encarga de precargar muestras del servidor; aquí solo adelantamos la resolución.
        if (id.startsWith(SERVER_PREFIX)) {
            providerFor(id)?.let { selectProvider(it, id, effectiveStreamQuality(server = true)) }
            return
        }
        val quality = requested.forYouTube()
        if (maxBytes == 0L) return resolver.prefetchMetadata(id, quality)
        val stream = resolver.resolve(id, quality, catalogVideos.get(id))
        val bytes = minOf(maxBytes, stream.contentLength?.takeIf { it > 0 } ?: Long.MAX_VALUE)
        val selection = selection(quality, stream)
        val spec = DataSpec.Builder().setUri(stream.url).setKey(selection.cacheId).setLength(bytes)
            .setHttpRequestHeaders(stream.headers).build()
        streamingFactory(OkHttpDataSource.Factory(okHttp), quality).warm(spec)
    }

    private fun selection(quality: AudioQuality, stream: ResolvedStream): StreamSelection {
        val selection = StreamSelection(quality, stream, settings.value.extensionEndpoint.takeIf { stream.source == "extension" }.orEmpty())
        caches.probe.takePrefix(stream)?.let { caches.streaming.seedPrefix(selection.cacheId, it) }
        return selection
    }

    /** Los spans válidos sobreviven a una renovación de firma. El formato forma parte de la clave. */
    suspend fun recover(id: String, requested: AudioQuality) {
        if (settings.value.offlineMode) return
        if (id.startsWith(SERVER_PREFIX)) {
            providerSelections.remove(id)
            caches.streaming.removeResource(streamKey(id, requested))
            return
        }
        val quality = requested.forYouTube()
        val failed = selections.remove(id) ?: resolver.cached(id, quality)?.let { StreamSelection(quality, it) }
        val fresh = resolver.resolveAfterFailure(id, quality, failed?.stream, catalogVideos.get(id))
        // prepare() puede crear otra fuente con la nueva estimación de red. Consumir una vez la variante renovada.
        renewal.set(Renewal(id, selection(quality, fresh), PerfLog.now() + 30_000))
    }

    private fun selectCatalog(id: String, requested: AudioQuality): StreamSelection {
        if (settings.value.offlineMode) throw java.io.IOException("Modo sin conexión: esta canción no está descargada")
        val pending = renewal.get()
        if (pending?.id == id && PerfLog.now() < pending.untilMs && !pending.selection.stream.isExpired() &&
            renewal.compareAndSet(pending, null)
        ) return pending.selection.also { selections.put(id, it) }
        val quality = requested.forYouTube()
        PerfLog.event(id)?.once("inicio_resolucion")
        val stream = try {
            resolver.cached(id, quality) ?: runBlocking(Dispatchers.IO) { resolver.resolve(id, quality, catalogVideos.get(id)) }
        } catch (e: Exception) {
            throw IOException("No se pudo resolver la fuente de audio", e)
        }
        PerfLog.event(id)?.once("candidato_elegido")
        return selection(quality, stream).also { selections.put(id, it) }
    }

    /**
     * Canción de servidor/extensión: pide sus versiones (una petición, cacheada por id y calidad) y elige la del
     * nivel pedido con [pickCandidate]; si no existe, la mejor inferior (p. ej. Lossless → High). La calidad real se
     * lee después del `Format` que decodifica Media3. O(c) candidatos.
     */
    private fun resolveProvider(spec: DataSpec, id: String, quality: AudioQuality): DataSpec {
        if (settings.value.offlineMode) throw java.io.IOException("Modo sin conexión: esta canción no está descargada")
        val provider = providerFor(id) ?: throw java.io.IOException("El servidor de esta canción ya no está configurado")
        val chosen = try {
            runBlocking { selectProvider(provider, id, quality) }
        } catch (e: Exception) {
            throw IOException("No se pudo resolver la fuente de audio", e)
        } ?: throw java.io.IOException("${provider.displayName} no ofrece ninguna versión reproducible")
        return spec.buildUpon().setUri(chosen.url.toUri()).setHttpRequestHeaders(spec.httpRequestHeaders + chosen.headers).build()
    }

    private suspend fun selectProvider(provider: MusicProvider, id: String, quality: AudioQuality): StreamCandidate? =
        providerLocks.withKey(id) {
            providerSelections.get(id)?.takeIf { it.quality == quality && it.expiresMs > PerfLog.now() }?.candidate
                ?: pickCandidate(provider.streamCandidates(id), quality.toStreamingTier())?.also {
                    providerSelections.put(id, ProviderSelection(quality, it, PerfLog.now() + 5 * 60_000))
                }
        }

    fun create(handleAudioFocus: Boolean): ExoPlayer = create(handleAudioFocus, null)

    internal fun setMixerServiceActive(active: Boolean) = soundMixers.setServiceActive(active)

    @OptIn(ExperimentalApi::class)
    internal fun create(
        handleAudioFocus: Boolean,
        transition: MixTransition?,
        ownsOutput: () -> Boolean = { handleAudioFocus },
    ): ExoPlayer {
        val soundMixer = if (handleAudioFocus) soundMixers.create({ routes.cleanAudioRequested }, ownsOutput) else null
        val renderers = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink {
                // La ruta de alta resolución solo se usa cuando el EQ no procesa (o con bit a bit): sin su
                // procesador. TeeAudioProcessor es pasivo (copia las muestras al medidor sin alterarlas).
                fun sink(highResolution: Boolean) = DefaultAudioSink.Builder(context)
                    .setAudioProcessors(
                        if (highResolution) arrayOf(meter.tap(ownsOutput)) else arrayOf(meter.tap(ownsOutput), OndaraEffectsProcessor(effects)),
                    )
                    .setEnableFloatOutput(highResolution)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
                val direct = if (handleAudioFocus) usbDirectSink() else null
                // Solo el reproductor principal decide y publica la ruta de las salidas internas.
                val internal = if (handleAudioFocus) routes.internalRoute(ownsOutput) else null
                return DeviceAudioSink(
                    sink(true), sink(false), direct, { ownsOutput() && routes.directRequested },
                    internal = internal?.let { route -> route::plan },
                    soundMixer = soundMixer,
                    cleanMixerRoute = { MixerRoute.BIT_PERFECT.takeIf { routes.bitPerfectRequested } },
                    mix = transition?.let {
                        SinkMix(it, { routes.cleanAudioRequested || routes.routeDecision.value?.mode?.allowsMixer == false }) { active ->
                            if (ownsOutput()) routes.publishMixing(active)
                        }
                    },
                ) {
                    !routes.cleanAudioRequested && (effects.wantsProcessor || settings.value.skipSilence ||
                        settings.value.audioLab.rate != 1f || settings.value.audioLab.pitch != 1f)
                }
            }

            /** Sustituye el renderer de MediaCodec por [LosslessFloatAudioRenderer] (misma configuración). */
            override fun buildAudioRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: android.os.Handler,
                eventListener: AudioRendererEventListener, out: ArrayList<Renderer>,
            ) {
                val first = out.size
                super.buildAudioRenderers(
                    context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out,
                )
                val index = out.indexOfFirst { it is MediaCodecAudioRenderer }
                if (index >= 0) out[index] = LosslessFloatAudioRenderer(
                    context, IntegerPcmCodecAdapterFactory(codecAdapterFactory), mediaCodecSelector,
                    enableDecoderFallback, eventHandler, eventListener, audioSink, { ownsOutput() && routes.directRequested },
                )
                if ((soundMixer != null || transition != null) && audioSink is DeviceAudioSink) {
                    for (rendererIndex in first until out.size) {
                        val renderer = out[rendererIndex]
                        if (renderer.trackType == C.TRACK_TYPE_AUDIO) out[rendererIndex] = SinkRenderer(renderer, audioSink)
                    }
                }
            }
        }
        renderers.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
        return ExoPlayer.Builder(context, renderers)
            .experimentalSetDynamicSchedulingEnabled(soundMixer != null)
            .setBandwidthMeter(network.meter)
            .setLoadControl(NetworkLoadControl(network.estimator.state))
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(dataSourceFactory(), app.ondara.playback.audio.OndaraExtractorsFactory())
                    .setLoadErrorHandlingPolicy(NetworkLoadErrors(network.estimator)),
            )
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                handleAudioFocus,
            )
            .setHandleAudioBecomingNoisy(handleAudioFocus)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build().apply {
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true).build()
            }
    }

    private fun usbDirectSink(): UsbDirectAudioSink {
        val output = isoStreamFactory.orElse(null)?.let { UsbDirectOutput(context, it) }
        var opened: UsbDirectTarget? = null
        return UsbDirectAudioSink(
            supports = { format, bits ->
                routes.directTarget?.descriptors?.directAlts(format.sampleRate, format.channelCount, bits)?.isNotEmpty() == true
            },
            open = { format, bits ->
                val target = routes.directTarget
                opened = target
                val bufferMs = routes.directEngineConfig()?.bufferMs
                target?.let { output?.open(it, format.sampleRate, format.channelCount, bits, bufferMs) } ?: UsbDirectOpenResult.Failure.START
            },
            publish = routes::publishDirect,
            connected = { routes.directTarget?.device == opened?.device && opened != null },
            route = routes::publishUsbRoute,
            engine = routes::directEngineConfig,
        )
    }
}

/** La clave que Media3 pasa al upstream incluye la calidad; la URI conserva el id original. */
@OptIn(UnstableApi::class)
internal fun DataSpec.streamSongId(): String? = uri.takeIf { it.scheme == SONG_SCHEME }?.lastPathSegment

internal fun streamKey(id: String, quality: AudioQuality) = "$id@${quality.name}"

/** Huella estable del proveedor, grabación y formato, sin la URL temporal ni sus credenciales. O(n) en los metadatos. */
internal fun catalogStreamCacheId(stream: ResolvedStream, endpoint: String = ""): String {
    val identity = listOf(endpoint, stream.source, stream.videoId, stream.itag, stream.mimeType, stream.bitrate, stream.contentLength)
        .joinToString { "${it.toString().length}:$it" }
    return "catalog/" + MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8)).toHexString()
}

/** O(b), b ≤ 4096. Un lector concurrente nunca espera el bloqueo de una escritura de precarga. */
@OptIn(UnstableApi::class)
internal fun SimpleCache.seedPrefix(key: String, prefix: ByteArray) {
    try {
        val hole = startReadWriteNonBlocking(key, 0, prefix.size.toLong()) ?: return
        if (hole.isCached) return
        try {
            val length = minOf(prefix.size.toLong(), hole.length).toInt()
            val file = startFile(key, 0, length.toLong())
            try {
                file.outputStream().use { it.write(prefix, 0, length) }
                commitFile(file, length.toLong())
            } catch (error: IOException) {
                file.delete()
                throw error
            }
        } finally {
            releaseHoleSpan(hole)
        }
    } catch (_: IOException) {
        // El fallo de la caché opcional no impide abrir la fuente HTTP.
    }
}

/** Resuelve URI y clave antes de abrir la caché, conservando el rango original de Media3. */
@OptIn(UnstableApi::class)
internal fun DataSpec.forCatalogStream(selection: PlayerFactory.StreamSelection): DataSpec {
    val stream = selection.stream
    val resolved = withAdditionalHeaders(stream.headers).buildUpon().setUri(stream.url).setKey(selection.cacheId)
    // Algunos CDN rechazan bytes=N- al continuar tras el prefijo precargado.
    val remaining = stream.contentLength?.minus(position)
    if (length == C.LENGTH_UNSET.toLong() && remaining != null && remaining > 0) resolved.setLength(remaining)
    return resolved.build()
}

/**
 * Solo los códecs sin pérdida (FLAC, ALAC, PCM) se decodifican en float, para conservar 24 bits. Opus, AAC, MP3 y
 * Vorbis vuelven a 16 bits como en v5: pedir float a sus decodificadores no aporta nada y en muchos equipos de
 * gama baja falla (`ERROR_CODE_DECODING_FAILED`), lo que hacía saltar la canción. O(1).
 */
@OptIn(UnstableApi::class)
private class LosslessFloatAudioRenderer(
    context: Context, factory: MediaCodecAdapter.Factory, selector: MediaCodecSelector,
    fallback: Boolean, handler: android.os.Handler, listener: AudioRendererEventListener, private val sink: AudioSink,
    private val directRequested: () -> Boolean,
) : MediaCodecAudioRenderer(context, factory, selector, fallback, handler, listener, sink) {
    override fun getMediaFormat(format: Format, codecMimeType: String, codecMaxInputSize: Int, codecOperatingRate: Float): MediaFormat {
        val media = super.getMediaFormat(format, codecMimeType, codecMaxInputSize, codecOperatingRate)
        if (format.sampleMimeType !in LOSSLESS_MIMES && media.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
            media.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
        }
        return media
    }

    override fun getMediaCodecConfiguration(
        codecInfo: MediaCodecInfo, format: Format, crypto: MediaCrypto?, codecOperatingRate: Float,
    ): MediaCodecAdapter.Configuration {
        val configuration = super.getMediaCodecConfiguration(codecInfo, format, crypto, codecOperatingRate)
        val bits = format.integerSourceBits() ?: return configuration
        if (!directRequested() || bits <= UsbPcm.INT16.bits || format.sampleMimeType == MimeTypes.AUDIO_RAW) return configuration
        val encoding = when {
            codecInfo.name in PLATFORM_FLOAT_FLAC_DECODERS -> AudioFormat.ENCODING_PCM_FLOAT
            Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> AudioFormat.ENCODING_PCM_FLOAT
            bits <= UsbPcm.INT24.bits -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            else -> AudioFormat.ENCODING_PCM_32BIT
        }
        configuration.mediaFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, encoding)
        return configuration
    }

    override fun onOutputFormatChanged(format: Format, mediaFormat: MediaFormat?) {
        (sink as? DeviceAudioSink)?.let {
            it.decodedSourceBits = format.integerSourceBits()
            it.decodedFlac = if (format.sampleMimeType in FLAC_MIMES) FlacReference.parse(format.initializationData.firstOrNull()) else null
            it.decodedCodec = format.dopMarker()?.let { dop -> "DSD${dop.dsdRate / DSD_BASE_RATE}" } ?: UsbRouteInfo.codecName(format.sampleMimeType)
        }
        super.onOutputFormatChanged(format, mediaFormat)
    }

    private companion object {
        val PLATFORM_FLOAT_FLAC_DECODERS = setOf("c2.android.flac.decoder", "OMX.google.flac.decoder")
        val LOSSLESS_MIMES = setOf(MimeTypes.AUDIO_FLAC, MimeTypes.AUDIO_ALAC, MimeTypes.AUDIO_RAW, "audio/x-flac")
    }
}

/** Registra los mismos periodos para MediaCodec y FFmpeg y propaga los avisos del mezclador. */
@OptIn(UnstableApi::class)
private class SinkRenderer(renderer: Renderer, private val sink: DeviceAudioSink) : ForwardingRenderer(renderer) {
    override fun enable(
        configuration: RendererConfiguration, formats: Array<out Format>, stream: SampleStream,
        positionUs: Long, joining: Boolean, mayRenderStartOfStream: Boolean,
        startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaPeriodId,
    ) {
        sink.registerMixStream(offsetUs, mediaPeriodId.periodUid)
        super.enable(configuration, formats, stream, positionUs, joining, mayRenderStartOfStream, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun replaceStream(
        formats: Array<out Format>, stream: SampleStream, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaPeriodId,
    ) {
        sink.registerMixStream(offsetUs, mediaPeriodId.periodUid)
        super.replaceStream(formats, stream, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun handleMessage(messageType: Int, message: Any?) {
        super.handleMessage(messageType, message)
        if (messageType == Renderer.MSG_SET_WAKEUP_LISTENER && message is Renderer.WakeupListener) {
            sink.setMixerWakeupListener(message)
        }
    }

    override fun getDurationToProgressUs(positionUs: Long, elapsedRealtimeUs: Long): Long {
        // Mientras mezcla, un rechazo del sink no implica que AudioTrack esté lleno.
        if (sink.waitingForMixer) return Renderer.DEFAULT_DURATION_TO_PROGRESS_US
        return super.getDurationToProgressUs(positionUs, elapsedRealtimeUs)
    }
}

/** Algunos decodificadores solo aceptan float para audio de alta resolución. */
@OptIn(UnstableApi::class)
private class IntegerPcmCodecAdapterFactory(private val delegate: MediaCodecAdapter.Factory) : MediaCodecAdapter.Factory {
    override fun createAdapter(configuration: MediaCodecAdapter.Configuration): MediaCodecAdapter {
        val media = configuration.mediaFormat
        val encoding = if (media.containsKey(MediaFormat.KEY_PCM_ENCODING)) media.getInteger(MediaFormat.KEY_PCM_ENCODING) else C.ENCODING_INVALID
        return try {
            delegate.createAdapter(configuration)
        } catch (failure: IOException) {
            retryFloat(configuration, encoding, failure)
        } catch (failure: RuntimeException) {
            retryFloat(configuration, encoding, failure)
        }
    }

    private fun retryFloat(configuration: MediaCodecAdapter.Configuration, encoding: Int, failure: Exception): MediaCodecAdapter {
        if (encoding != AudioFormat.ENCODING_PCM_24BIT_PACKED && encoding != AudioFormat.ENCODING_PCM_32BIT) throw failure
        configuration.mediaFormat.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
        return delegate.createAdapter(configuration)
    }
}

@OptIn(UnstableApi::class)
private fun Format.integerSourceBits(): Int? {
    if (sampleMimeType == MimeTypes.AUDIO_RAW) return UsbPcm.from(this)?.takeUnless { it == UsbPcm.FLOAT }?.bits
    if (sampleMimeType != MimeTypes.AUDIO_FLAC && sampleMimeType != "audio/x-flac") return null
    val header = initializationData.firstOrNull()?.takeIf { it.size >= FLAC_HEADER_LENGTH } ?: return null
    if (header[0] != 'f'.code.toByte() || header[1] != 'L'.code.toByte() ||
        header[2] != 'a'.code.toByte() || header[3] != 'C'.code.toByte()
    ) return null
    return FlacStreamMetadata(header, FLAC_STREAMINFO_OFFSET).bitsPerSample
}

private const val DSD_BASE_RATE = 44_100
private val FLAC_MIMES = setOf(MimeTypes.AUDIO_FLAC, "audio/x-flac")
private const val FLAC_STREAMINFO_OFFSET = 8
private const val FLAC_HEADER_LENGTH = FLAC_STREAMINFO_OFFSET + 34

/** Prefijo de los ids de canción de servidores y extensiones (`srv.<servidor>:<id>`). */
internal const val SERVER_PREFIX = "srv."

/** Elige por petición entre la cadena con caché y una sin caché (extensiones que la prohíben). */
@OptIn(UnstableApi::class)
private class RoutingDataSource(
    private val cached: DataSource,
    private val direct: DataSource,
    private val bypass: (DataSpec) -> Boolean,
) : DataSource {
    private var active: DataSource = cached

    override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
        cached.addTransferListener(transferListener)
        direct.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        active = if (bypass(dataSpec)) direct else cached
        return active.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)
    override fun getUri(): Uri? = active.uri
    override fun getResponseHeaders(): Map<String, List<String>> = active.responseHeaders
    override fun close() = active.close()
}

/** Una descarga íntegra abre una fuente exclusivamente local, incluso al buscar dentro de la pista. */
@OptIn(UnstableApi::class)
internal fun downloadOrStream(cache: SimpleCache, stream: DataSource): DataSource {
    val local = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory(null).createDataSource()
    return RoutingDataSource(stream, local) { spec -> spec.key?.let { cache.completeLength(it) > 0 } == true }
}

/** Mide la primera lectura positiva, tanto desde disco como desde la red. */
@OptIn(UnstableApi::class)
private class FirstByteSource(private val source: DataSource) : DataSource by source {
    private var event: PerfLog.Event? = null

    override fun open(dataSpec: DataSpec): Long {
        event = PerfLog.event(dataSpec.key)
        return source.open(dataSpec)
    }

    override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val bytes = source.read(buffer, offset, length)
        if (bytes > 0) {
            event?.once("primer_byte_audio")
            event = null
        }
        return bytes
    }
}

/** Matemática de volumen: normalización por loudness y curvas de crossfade. */
object Gain {
    /**
     * Ganancia lineal para normalizar. YouTube da `loudnessDb` relativo a su referencia:
     * positivo = la pista suena más fuerte → se atenúa `10^(−dB/20)`. Nunca se amplifica (evita clipping).
     */
    fun normalization(loudnessDb: Float?): Float {
        if (loudnessDb == null || loudnessDb <= 0f) return 1f
        return Math.pow(10.0, -loudnessDb / 20.0).toFloat().coerceIn(0.25f, 1f)
    }

    /** Curva de igual potencia: la suma de potencias (in² + out²) es 1 durante todo el fundido. */
    fun fadeIn(t: Float): Float = kotlin.math.sin(t.coerceIn(0f, 1f) * Math.PI / 2).toFloat()

    fun fadeOut(t: Float): Float = kotlin.math.cos(t.coerceIn(0f, 1f) * Math.PI / 2).toFloat()
}
