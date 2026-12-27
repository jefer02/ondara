package app.ondara.playback

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.ondara.core.domain.PerfLog
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.source.resolver.StreamHttpException
import app.ondara.source.resolver.StreamUnavailableException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeoutException
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal enum class NetworkClass { OFFLINE, VERY_SLOW, SLOW, NORMAL, FAST, UNSTABLE }

internal data class AudioBuffer(val startMs: Int, val resumeMs: Int, val minimumMs: Int, val maximumMs: Int)
internal data class AudioPrefetch(val next: Int, val previous: Boolean, val bytes: Long) {
    /** Sigue el orden efectivo de la línea de tiempo, incluida la mezcla nativa y la cola de Flow. O(1), máximo tres. */
    fun indices(current: Int, back: Int, following: (Int) -> Int): List<Int> = buildList {
        var index = current
        repeat(next) {
            if (index >= 0) index = following(index)
            if (index >= 0 && index != current && index !in this) add(index)
        }
        if (previous && back >= 0 && back != current && back !in this) add(back)
    }
}

/** Decisiones O(1). La calidad solo se elige al abrir la pista, nunca en un cambio de red durante la lectura. */
internal data class NetworkProfile(val kind: NetworkClass, val metered: Boolean, val saver: Boolean) {
    val buffer = when (kind) {
        NetworkClass.FAST -> AudioBuffer(400, 1_800, 15_000, 50_000)
        NetworkClass.SLOW -> AudioBuffer(850, 3_000, 25_000, 60_000)
        NetworkClass.VERY_SLOW, NetworkClass.UNSTABLE -> AudioBuffer(1_200, 4_500, 30_000, 75_000)
        else -> AudioBuffer(600, 2_000, 15_000, 50_000)
    }
    val prefetch = when {
        kind == NetworkClass.OFFLINE -> AudioPrefetch(0, false, 0)
        saver || kind == NetworkClass.VERY_SLOW || kind == NetworkClass.UNSTABLE -> AudioPrefetch(1, false, 0)
        kind == NetworkClass.SLOW -> AudioPrefetch(1, false, 48 * 1024L)
        metered -> AudioPrefetch(1, false, 96 * 1024L)
        else -> AudioPrefetch(2, true, 256 * 1024L)
    }

    fun quality(settings: UserSettings, cleanRoute: Boolean, server: Boolean = false): AudioQuality {
        val fixed = if (metered) settings.streamQualityMobile else settings.streamQuality
        val automatic = if (metered) settings.automaticStreamQualityMobile else settings.automaticStreamQuality
        if (!automatic || server || settings.extensionEndpoint.isNotBlank()) return fixed
        if (cleanRoute || settings.usbBitPerfect || settings.usbDirect) return fixed
        return when {
            kind == NetworkClass.VERY_SLOW || kind == NetworkClass.UNSTABLE -> AudioQuality.LOW
            saver || kind == NetworkClass.SLOW -> AudioQuality.NORMAL
            else -> AudioQuality.HIGH
        }
    }
}

/**
 * Solo muestras del reproductor. Media exponencial de caudal y tiempo hasta el primer byte,
 * dos observaciones para bajar, tres para subir. Dos errores en 30 s frenan la precarga. O(1).
 */
@OptIn(UnstableApi::class)
internal class NetworkEstimator(private val clock: () -> Long = PerfLog::now) : BandwidthMeter.EventListener {
    private var bitrate = 0L
    private var latency = -1L
    private var lastError: Long? = null
    private var unstableUntil = 0L
    private var level = NetworkClass.NORMAL
    private var candidate = NetworkClass.NORMAL
    private var votes = 0
    private val mutable = MutableStateFlow(NetworkProfile(level, metered = false, saver = false))
    val state: StateFlow<NetworkProfile> = mutable

    @Synchronized
    fun connection(online: Boolean, metered: Boolean, saver: Boolean, reset: Boolean) {
        if (reset) {
            bitrate = 0
            latency = -1
            level = NetworkClass.NORMAL
            votes = 0
            lastError = null
            unstableUntil = 0
        }
        mutable.value = NetworkProfile(if (online) current() else NetworkClass.OFFLINE, metered, saver)
    }

    override fun onBandwidthSample(elapsedMs: Int, bytesTransferred: Long, bitrateEstimate: Long) {
        if (elapsedMs > 0 && bytesTransferred >= 16 * 1024) sample(bps = bitrateEstimate)
    }

    @Synchronized
    fun sample(bps: Long? = null, ttfbMs: Long? = null) {
        if (state.value.kind == NetworkClass.OFFLINE) return
        if (bps != null && bps > 0) bitrate = if (bitrate == 0L) bps else (2 * bitrate + bps) / 3
        if (ttfbMs != null) latency = if (latency < 0) ttfbMs else (2 * latency + ttfbMs) / 3
        val observed = when {
            bitrate in 1..159_999 || latency >= 1_500 -> NetworkClass.VERY_SLOW
            bitrate in 1..511_999 || latency >= 700 -> NetworkClass.SLOW
            bitrate >= 3_000_000 && latency in 0..250 -> NetworkClass.FAST
            else -> NetworkClass.NORMAL
        }
        votes = if (candidate == observed) votes + 1 else 1
        candidate = observed
        if (votes >= if (observed < level) 2 else 3) level = observed
        mutable.value = state.value.copy(kind = current())
    }

    @Synchronized
    fun failure() {
        val now = clock()
        if (lastError?.let { now - it < 30_000 } == true) unstableUntil = now + 30_000
        lastError = now
        if (state.value.kind != NetworkClass.OFFLINE) mutable.value = state.value.copy(kind = current())
    }

    private fun current() = if (clock() < unstableUntil) NetworkClass.UNSTABLE else level
}

/** Conectividad del servicio y medidor exclusivo de audio. No genera solicitudes de prueba. */
@OptIn(UnstableApi::class)
internal class PlaybackNetwork(private val context: Context) {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private var network: Network? = null

    private var lastOnline: Network? = null

    /** Se llama al pasar de una red a otra (no al perderla ni al recuperar la misma). */
    @Volatile var onChanged: (() -> Unit)? = null
    val estimator = NetworkEstimator()
    val meter = DefaultBandwidthMeter.Builder(context).build()
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = refresh()
        override fun onLost(network: Network) = refresh()
    }
    private val saver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    init {
        refresh()
        meter.addEventListener(Handler(Looper.getMainLooper()), estimator)
    }

    fun start() {
        refresh()
        manager?.registerDefaultNetworkCallback(callback)
        ContextCompat.registerReceiver(context, saver, IntentFilter(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    fun stop() {
        manager?.unregisterNetworkCallback(callback)
        context.unregisterReceiver(saver)
    }

    @Synchronized
    private fun refresh() {
        val active = manager?.activeNetwork
        val caps = manager?.getNetworkCapabilities(active)
        val measured = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true
        estimator.connection(
            online = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true,
            metered = measured,
            saver = measured && manager?.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED,
            reset = active != network,
        )
        network = active
        if (active != null) {
            val previous = lastOnline
            lastOnline = active
            if (previous != null && previous != active) onChanged?.invoke()
        }
    }
}

/** O(1) por edición de la cola. La selección de índices se hace en el hilo de Media3 y la E/S fuera. */
@OptIn(UnstableApi::class)
internal class AudioPreloader(private val scope: CoroutineScope, private val factory: PlayerFactory) {
    private data class Plan(val ids: List<String>, val quality: AudioQuality, val bytes: Long)
    private val profile get() = factory.network.estimator.state.value
    private val nextTrack = ExoPlayer.PreloadConfiguration(4_000_000L)
    private var job: Job? = null
    private var plan: Plan? = null

    fun cancel() {
        job?.cancel()
        job = null
        plan = null
    }

    fun allowSamples(settings: UserSettings) = settings.offlineMode || profile.kind == NetworkClass.OFFLINE || profile.prefetch.bytes > 0

    fun update(player: ExoPlayer, settings: UserSettings, clean: Boolean) {
        configureSamples(player, settings, clean)
        val policy = profile.prefetch
        if (player.playbackState != Player.STATE_READY || policy.next == 0 || settings.offlineMode || player.repeatMode == Player.REPEAT_MODE_ONE) {
            cancel()
            return
        }
        val timeline = player.currentTimeline
        val indices = policy.indices(player.currentMediaItemIndex, player.previousMediaItemIndex) {
            timeline.getNextWindowIndex(it, player.repeatMode, player.shuffleModeEnabled)
        }
        val ids = indices.map { player.getMediaItemAt(it).mediaId }.filterNot { it.startsWith(Song.LOCAL_PREFIX) }.distinct()
        val next = Plan(ids, factory.effectiveStreamQuality(), policy.bytes)
        if (next == plan) return
        cancel()
        plan = next
        job = scope.launch(Dispatchers.IO) {
            for (id in next.ids) {
                try {
                    factory.prefetch(id, next.quality, next.bytes)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // La apertura real conserva sus propios intentos.
                }
            }
        }
    }

    private fun configureSamples(player: ExoPlayer, settings: UserSettings, clean: Boolean) {
        // El prefijo acotado basta en datos móviles. Evita otra precarga independiente de cuatro segundos.
        val preload = when {
            profile.metered || profile.prefetch.bytes == 0L || profile.kind == NetworkClass.SLOW -> ExoPlayer.PreloadConfiguration.DEFAULT
            settings.crossfadeSeconds > 0 && settings.transitionStyle != "auto" && !clean ->
                ExoPlayer.PreloadConfiguration(maxOf(4, settings.crossfadeSeconds.coerceAtMost(12) + 1) * 1_000_000L)
            else -> nextTrack
        }
        if (player.preloadConfiguration.targetPreloadDurationUs != preload.targetPreloadDurationUs) player.preloadConfiguration = preload
    }
}

/** Mide hasta la primera lectura HTTP positiva. Disco, documentos SAF y resolución quedan fuera. */
@OptIn(UnstableApi::class)
internal class TimedAudioSource(
    private val source: DataSource,
    private val network: NetworkEstimator,
    private val clock: () -> Long = PerfLog::now,
) : DataSource by source {
    private var started: Long? = null
    private var elapsedMs = 0L
    private var transferred = 0L

    override fun open(dataSpec: DataSpec): Long {
        elapsedMs = 0
        transferred = 0
        started = clock()
        return source.open(dataSpec)
    }

    // Kotlin no delega los métodos default de una interfaz Java.
    override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val before = clock()
        val count = source.read(buffer, offset, length)
        if (count <= 0) return count
        val after = clock()
        started?.let {
            network.sample(ttfbMs = after - it)
            started = null
        }
        // En una conexión progresiva larga Media3 no publica el caudal hasta cerrar. Medir solo tiempo
        // de lectura (sin pausas impuestas por el búfer) para detectar un enlace lento antes de la transición.
        elapsedMs += after - before
        transferred += count
        if (elapsedMs >= 1_500 && transferred >= 16_384) {
            network.sample(bps = transferred * 8_000 / elapsedMs)
            elapsedMs = 0
            transferred = 0
        }
        return count
    }
}

/** Conserva el asignador y el límite de memoria de Media3. Adapta el arranque y el rebuffer sin recrear el reproductor. */
@OptIn(UnstableApi::class)
internal class NetworkLoadControl(
    private val profiles: StateFlow<NetworkProfile>,
    private val base: DefaultLoadControl = DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 75_000, 1_200, 4_500).build(),
) : LoadControl by base {
    private var filling = false

    // Kotlin no delega los métodos default de LoadControl (interfaz Java): sin estas sobrescrituras se ejecutan
    // las variantes obsoletas, que lanzan IllegalStateException al crear, preparar o liberar el reproductor.
    // Deben coincidir con las variantes que implementa DefaultLoadControl (lo comprueba PlaybackNetworkTest).
    override fun onPrepared(playerId: PlayerId) = base.onPrepared(playerId)

    // Media3 1.11 llama a esta variante al preparar cada canción; sin ella todas fallaban con «Unexpected runtime error».
    override fun onTracksSelected(
        parameters: LoadControl.Parameters, trackGroups: TrackGroupArray, trackSelections: Array<out ExoTrackSelection?>,
    ) = base.onTracksSelected(parameters, trackGroups, trackSelections)

    override fun onStopped(playerId: PlayerId) = base.onStopped(playerId)

    override fun onReleased(playerId: PlayerId) = base.onReleased(playerId)

    override fun getBackBufferDurationUs(playerId: PlayerId) = base.getBackBufferDurationUs(playerId)

    override fun retainBackBufferFromKeyframe(playerId: PlayerId) = base.retainBackBufferFromKeyframe(playerId)

    // Media3 sigue decidiendo si admite más bytes. La ventana de tiempo puede reducirse al cambiar de red.
    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val allowed = base.shouldContinueLoading(parameters)
        if (parameters.playerId == PlayerId.PRELOAD) return allowed && profiles.value.prefetch.bytes > 0
        val buffer = profiles.value.buffer
        val duration = parameters.bufferedDurationUs
        val minimumUs = Util.getMediaDurationForPlayoutDuration(buffer.minimumMs * 1000L, parameters.playbackSpeed.coerceAtLeast(1f))
        filling = allowed && duration < buffer.maximumMs * 1000L && (filling || duration < minimumUs)
        return filling
    }

    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        val buffer = profiles.value.buffer
        val minimum = if (parameters.rebuffering) buffer.resumeMs else buffer.startMs
        return Util.getPlayoutDurationForMediaDuration(parameters.bufferedDurationUs, parameters.playbackSpeed) >= minimum * 1000L ||
            base.shouldStartPlayback(parameters)
    }

    override fun shouldContinuePreloading(
        playerId: PlayerId, timeline: Timeline, mediaPeriodId: MediaSource.MediaPeriodId, bufferedDurationUs: Long,
    ) = profiles.value.prefetch.bytes > 0 && !filling
}

/** O(1). Retry-After acepta segundos o fecha HTTP. Un plazo excesivo detiene el reintento interactivo. */
internal class NetworkRetry(
    private val now: () -> Long = System::currentTimeMillis,
    private val jitter: (Long) -> Long = { Random.nextLong(it) },
) {
    fun delayMs(attempt: Int, retryAfter: String? = null): Long? {
        if (attempt !in 1..3) return null
        val base = 500L shl (attempt - 1)
        val floor = retryAfter?.trim()?.let(::parse) ?: 0L
        return maxOf(base + jitter(base / 2), floor).takeIf { it <= 60_000L }
    }

    private fun parse(value: String): Long? {
        value.toLongOrNull()?.takeIf { it >= 0 }?.let { return it.coerceAtMost(61) * 1000 }
        return try {
            (ZonedDateTime.parse(value, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - now()).coerceAtLeast(0)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

internal fun Throwable.transientCause(): Throwable? = generateSequence(this) { it.cause }.firstOrNull {
    it is SocketTimeoutException || it is SocketException || it is UnknownHostException || it is TimeoutException || it is StreamHttpException
}

internal fun StreamUnavailableException.transientFailure() = errors.mapNotNull { it.transientCause() }
    .let { causes -> causes.filterIsInstance<StreamHttpException>().firstOrNull { it.retryAfter != null } ?: causes.firstOrNull() }

/** Los errores transitorios conservan el DataSpec y la posición. Cuenta por tarea aunque Media3 reinicie errorCount tras leer. */
@OptIn(UnstableApi::class)
internal class NetworkLoadErrors(
    private val estimator: NetworkEstimator,
    private val retry: NetworkRetry = NetworkRetry(),
    private val fallback: LoadErrorHandlingPolicy = AudioLoadErrors(),
) : LoadErrorHandlingPolicy by fallback {
    private val attempts = mutableMapOf<Long, Int>()

    override fun onLoadTaskConcluded(loadTaskId: Long) {
        attempts.remove(loadTaskId)
        fallback.onLoadTaskConcluded(loadTaskId)
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val error = loadErrorInfo.exception
        val causes = generateSequence<Throwable>(error) { it.cause }
        val resolution = causes.filterIsInstance<StreamUnavailableException>().firstOrNull()?.transientFailure()
        if (resolution == null && PlaybackErrors.needsNewSource(error)) return C.TIME_UNSET
        val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        val retryable = if (http != null) http.responseCode == 429 || http.responseCode in 500..599
        else resolution != null || error.transientCause() != null
        if (!retryable) return fallback.getRetryDelayMsFor(loadErrorInfo)
        estimator.failure()
        val id = loadErrorInfo.loadEventInfo.loadTaskId
        val count = maxOf(loadErrorInfo.errorCount, (attempts[id] ?: 0) + 1)
        attempts[id] = count
        val after = http?.headerFields?.entries?.firstOrNull { it.key.equals("Retry-After", true) }?.value?.firstOrNull()
        return retry.delayMs(count, after ?: (resolution as? StreamHttpException)?.retryAfter) ?: C.TIME_UNSET
    }
}
