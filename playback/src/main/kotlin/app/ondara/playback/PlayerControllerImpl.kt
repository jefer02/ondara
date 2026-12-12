package app.ondara.playback

import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import app.ondara.playback.audio.AudioEffectsControllerImpl
import androidx.media3.common.TrackSelectionParameters
import android.content.ComponentName
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import kotlinx.coroutines.flow.combine
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.ondara.core.data.SettingsCache
import app.ondara.core.domain.BuildFlowQueueUseCase
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PerfLog
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.QueueShuffler
import app.ondara.core.model.BitPerfectState
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.EqualizerBand
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.model.RepeatMode
import app.ondara.core.model.ResolvedStream
import app.ondara.core.model.Song
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.StreamInfo
import app.ondara.source.resolver.StreamUnavailableException
import app.ondara.core.model.UserSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Implementación de [PlayerController] sobre un único ExoPlayer del proceso.
 * `PlaybackService` envuelve ese mismo reproductor en una MediaSession (notificación, pantalla de
 * bloqueo, Android Auto). Todas las operaciones sobre el reproductor ocurren en el hilo principal.
 */
@OptIn(UnstableApi::class)
@Singleton
class PlayerControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val factory: PlayerFactory,
    private val localTracks: app.ondara.core.database.LocalTrackDao,
    private val settings: SettingsCache,
    private val library: LibraryRepository,
    private val buildFlow: BuildFlowQueueUseCase,
    meter: AmplitudeMeter,
    private val effects: AudioEffectsControllerImpl,
    private val governor: app.ondara.core.domain.PerformanceGovernor,
    private val routes: app.ondara.playback.audio.AudioRouteMonitorImpl,
) : PlayerController, Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()
    private val _streamInfo = MutableStateFlow<StreamInfo?>(null)
    override val streamInfo: StateFlow<StreamInfo?> = _streamInfo.asStateFlow()
    override val amplitude: StateFlow<Float> = meter.amplitude

    private val songs = HashMap<String, Song>()
    private var retriedUrl = false
    private var lastRecoveryPosition = 0L
    private var recoveryJob: Job? = null

    /** Fallos seguidos sin que ninguna canción llegue a sonar; corta el bucle de saltos. */
    private var consecutiveFailures = 0
    private var originalOrder: List<String>? = null
    private var sleepJob: Job? = null
    private var flowJob: Job? = null
    private var pendingFlowSkip: String? = null
    private var exhaustedFlowSeed: String? = null
    private var radio = false
    private var prefetchJob: Job? = null
    private var prefetchPlan: Pair<List<String>, AudioQuality>? = null
    private var touchedId: String? = null
    private var sessionConnection: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var normalizationGain = 1f
    private val autoMixPreload = ExoPlayer.PreloadConfiguration(12_000_000L)
    private var fadeGain = 1f
    private var transportRevision = 0L
    private val transition = MixTransition()
    private val mixAnalysis = MixAnalysis()
    private var mixJob: Job? = null
    private var mixArrival: Any? = null
    private val mixWorker = Dispatchers.IO.limitedParallelism(1)

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        transportRevision++
        if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
            mixArrival = newPosition.periodUid
        } else if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
            scheduleMix(force = true)
        }
    }

    private var crossfadingFrom: String? = null
    private var loggedStream = false

    /** Reproductor principal; lo comparte la MediaSession del servicio. */
    val player: ExoPlayer by lazy {
        factory.create(handleAudioFocus = true, transition = transition).also { p ->
            p.addListener(this)
            scope.launch(Dispatchers.Main) { settings.state.collect(::applySettings) }
            scope.launch { crossfadeLoop() }
            scope.launch { governor.tier.drop(1).collect { scheduleMix(force = true) } }
            scope.launch { routes.route.drop(1).collect { scheduleMix(force = true) } }
            scope.launch { effects.chainEnabled.drop(1).collect { rebuildAudioChain() } }
            scope.launch { effects.state.map { it.spatial.systemSpatializer }.distinctUntilChanged().collect { applyAudioAttributes(p) } }
            observeBitPerfect(p)
        }
    }

    /** Ruta bit a bit (v6): formato real de cada AudioTrack, reconfiguración al cambiar de mezclador y cadena limpia. */
    private fun observeBitPerfect(p: ExoPlayer) {
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                routes.onTrackFormat(audioTrackConfig.encoding, audioTrackConfig.sampleRate, audioTrackConfig.channelConfig)
            }
        })
        routes.onMixerChanged = { rebuildAudioChain() }
        scope.launch {
            // Entrar o salir de la ruta limpia exige recrear la cadena (otro sink, sin EQ ni saltar silencios).
            // La configuración del motor por DAC decide si se usa el controlador propio o el mezclador de Android.
            combine(settings.state, routes.usbDac, routes.directTargets, routes.engineConfigs) { prefs, _, _, _ ->
                Triple(routes.cleanAudioRequested, routes.directRequested, prefs.usbDirect)
            }.distinctUntilChanged().drop(1).collect { (_, requested, enabled) ->
                applySettings(settings.value)
                applyAudioAttributes(p)
                // El sink conserva los buffers del decodificador al pasar a Android tras una desconexión.
                if (requested || !enabled || !routes.usbDirect.value.claimed) rebuildAudioChain()
            }
        }
        scope.launch {
            val directFormat = routes.usbDirect.map { it.sampleRateHz to it.bitPerfect }.distinctUntilChanged()
            combine(routes.bitPerfect, routes.route, routes.outputSampleRateHz, directFormat) { _, _, _, _ -> }.collect { updateStreamInfo() }
        }
        scope.launch {
            routes.usbDirect.map { it.claimed }.distinctUntilChanged().collect { p.setHandleAudioBecomingNoisy(!it) }
        }
        scope.launch {
            // Con el DAC reclamado Android no avisa de «audio becoming noisy»: al desconectarlo se pausa aquí, para
            // que la música no siga de golpe por el altavoz.
            routes.usbDirect.map { it.failure == app.ondara.playback.audio.UsbDirectAudioSink.DISCONNECTED }
                .distinctUntilChanged()
                .collect { disconnected -> if (disconnected) p.pause() }
        }
    }

    /** Segundo reproductor: solo suena la cola de la canción saliente durante un crossfade. */
    private val outgoing: ExoPlayer by lazy { factory.create(handleAudioFocus = false) }

    // ---- PlayerController -------------------------------------------------------------------

    override fun positionMs(): Long = if (_state.value.currentIndex >= 0) player.currentPosition.coerceAtLeast(0) else 0

    override fun positionFlow(periodMs: Long): Flow<Long> = flow {
        while (true) {
            emit(positionMs())
            delay(periodMs)
        }
    }.flowOn(Dispatchers.Main)

    override fun play(songs: List<Song>, startIndex: Int, shuffle: Boolean, context: PlaybackContext?) {
        if (songs.isEmpty()) return
        val index = startIndex.coerceIn(0, songs.lastIndex)
        touch(songs[index].id, "play")
        ensureService()
        val ordered = if (shuffle) QueueShuffler.shuffle(songs, index) else songs
        originalOrder = if (shuffle) songs.map { it.id } else null
        register(ordered)
        flowJob?.cancel()
        pendingFlowSkip = null
        exhaustedFlowSeed = null
        radio = context?.type == "Radio"
        consecutiveFailures = 0
        player.setMediaItems(ordered.map { it.toMediaItem() }, if (shuffle) 0 else index, 0)
        player.prepare()
        player.play()
        _state.update { it.copy(shuffle = shuffle, error = null, context = context) }
    }

    override fun playNext(song: Song) {
        if (player.mediaItemCount == 0) return play(listOf(song))
        register(listOf(song))
        player.addMediaItem(player.currentMediaItemIndex + 1, song.toMediaItem())
    }

    override fun addToQueue(songs: List<Song>) {
        if (player.mediaItemCount == 0) return play(songs)
        register(songs)
        player.addMediaItems(songs.map { it.toMediaItem() })
    }

    override fun togglePlayPause() {
        setPlaying(!(player.isPlaying || player.playWhenReady && player.playbackState == Player.STATE_BUFFERING))
    }

    internal fun setPlaying(playing: Boolean) {
        if (!playing) {
            player.pause()
            return
        }
        val ended = player.playbackState == Player.STATE_ENDED
        val item = if (ended && player.mediaItemCount > 0) player.getMediaItemAt(0) else player.currentMediaItem
        item?.let { if (ended) touch(it.mediaId, "play") else PerfLog.begin(it.mediaId, "play") }
        ensureService()
        if (player.playbackState == Player.STATE_IDLE) {
            retriedUrl = false
            player.prepare()
        }
        if (ended) player.seekTo(0, 0)
        player.play()
    }

    override fun next() {
        if (player.hasNextMediaItem()) {
            touch(player.getMediaItemAt(player.nextMediaItemIndex).mediaId, "next")
            player.seekToNextMediaItem()
            if (player.playerError != null) player.prepare()
        } else if (canExtendQueue()) {
            pendingFlowSkip = player.currentMediaItem?.mediaId
            extendWithFlow()
        }
    }

    override fun previous() {
        pendingFlowSkip = null
        if (player.currentPosition > 4_000 || !player.hasPreviousMediaItem()) player.seekTo(0) else player.seekToPreviousMediaItem()
        if (player.playerError != null) player.prepare()
    }

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    internal fun seekTo(index: Int, positionMs: Long) {
        if (index !in 0 until player.mediaItemCount) return
        if (index != player.currentMediaItemIndex) touch(player.getMediaItemAt(index).mediaId, "salto")
        player.seekTo(index, positionMs)
        if (player.playerError != null) player.prepare()
    }

    override fun seekBy(deltaMs: Long) {
        val position = positionMs()
        val duration = state.value.durationMs.coerceAtLeast(0)
        val target = if (deltaMs > 0 && position > Long.MAX_VALUE - deltaMs) Long.MAX_VALUE else position + deltaMs
        player.seekTo(target.coerceIn(0, duration))
    }

    override fun skipToIndex(index: Int) {
        if (index in 0 until player.mediaItemCount) {
            touch(player.getMediaItemAt(index).mediaId, "salto")
            player.seekTo(index, 0)
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
            player.play()
        }
    }

    override fun moveQueueItem(from: Int, to: Int) {
        if (from in 0 until player.mediaItemCount && to in 0 until player.mediaItemCount) player.moveMediaItem(from, to)
    }

    override fun removeQueueItem(index: Int) {
        if (index in 0 until player.mediaItemCount) player.removeMediaItem(index)
    }

    /**
     * Baraja físicamente la cola (Fisher–Yates, O(n)) dejando la canción actual en la posición 0
     * sin interrumpirla; al desactivar se restaura el orden original.
     */
    override fun toggleShuffle() {
        val count = player.mediaItemCount
        val current = player.currentMediaItemIndex
        if (count < 2 || current < 0) return _state.update { it.copy(shuffle = !it.shuffle) }
        val items = List(count) { player.getMediaItemAt(it) }
        val saved = originalOrder
        if (saved == null) {
            originalOrder = items.map { it.mediaId }
            val order = QueueShuffler.shuffledOrder(count, current)
            player.moveMediaItem(current, 0)
            player.replaceMediaItems(1, count, order.drop(1).map { items[it] })
            _state.update { it.copy(shuffle = true) }
        } else {
            originalOrder = null
            val byId = items.associateBy { it.mediaId }
            val currentId = items[current].mediaId
            // Lo añadido tras barajar no estaba en el orden original: va al final.
            val restored = (saved + items.map { it.mediaId }).distinct().mapNotNull(byId::get)
            val target = restored.indexOfFirst { it.mediaId == currentId }.coerceAtLeast(0)
            player.moveMediaItem(current, 0)
            player.replaceMediaItems(1, count, restored.filter { it.mediaId != currentId })
            player.moveMediaItem(0, target)
            _state.update { it.copy(shuffle = false) }
        }
    }

    override fun cycleRepeat() {
        setRepeatMode(when (player.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        })
    }

    internal fun setRepeatMode(mode: Int) {
        player.repeatMode = mode
    }

    override fun startRadio(seed: Song) {
        if (seed.isLocal) return
        play(listOf(seed), context = PlaybackContext("Radio", "Radio de ${seed.title}"))
        extendWithFlow()
    }

    override fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) {
            _state.update { it.copy(sleepTimerEndsAtMs = null) }
            return
        }
        val end = System.currentTimeMillis() + minutes * 60_000L
        _state.update { it.copy(sleepTimerEndsAtMs = end) }
        sleepJob = scope.launch {
            delay(minutes * 60_000L)
            player.pause()
            _state.update { it.copy(sleepTimerEndsAtMs = null) }
        }
    }

    /** v5: el ecualizador del sistema se sustituyó por el motor propio ([AudioEffectsControllerImpl]). */
    override fun equalizerBands(): List<EqualizerBand> = emptyList()

    /** La usan el servicio (Android Auto) y el widget para resolver ids a canciones conocidas. */
    fun register(list: List<Song>) = list.forEach {
        songs[it.id] = it
        factory.rememberCatalogVideo(it)
    }

    fun knownSong(id: String): Song? = songs[id]

    // ---- Player.Listener --------------------------------------------------------------------

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED)) scheduleMix()
        if (events.containsAny(
                Player.EVENT_TRACKS_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED,
            )
        ) {
            updateStreamInfo()
        }
        if (events.containsAny(
                Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED,
                Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
            )
        ) {
            val changed = events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)
            publish(queueChanged = changed)
            if (changed || events.containsAny(Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED)) prefetchNext()
            if (player.playbackState == Player.STATE_READY) player.currentMediaItem?.let { PerfLog.event(it.mediaId)?.once("STATE_READY") }
            if (player.isPlaying) player.currentMediaItem?.let { PerfLog.event(it.mediaId)?.once("primer_audio") }
        }
    }

    private fun touch(id: String, action: String) {
        touchedId = id
        PerfLog.begin(id, action)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        if (isPlaying) player.currentMediaItem?.let { PerfLog.event(it.mediaId)?.once("primer_audio") }
        effects.onAudioSession(player.audioSessionId, isPlaying)
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        effects.onAudioSession(audioSessionId, player.isPlaying)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        recoveryJob?.cancel()
        retriedUrl = false
        _state.update { it.copy(error = null) }
        _streamInfo.value = null
        loggedStream = false
        val id = mediaItem?.mediaId ?: return
        if (touchedId != id) PerfLog.begin(id, "transicion")
        touchedId = null
        val song = songs[id] ?: mediaItem.toSong().also { songs[id] = it }
        pendingFlowSkip = null
        if (song.isLocal) flowJob?.cancel()
        scope.launch { runCatching { library.recordPlay(song) } }
        updateNormalization(id)
        extendWithFlow()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        // Con la canción ya sonando su entrada de caché existe: es el momento de leer la loudness.
        if (playbackState == Player.STATE_READY) {
            player.currentMediaItem?.mediaId?.let { id ->
                PerfLog.event(id)?.once("STATE_READY")
                _state.update { it.copy(error = null) }
                consecutiveFailures = 0
                updateNormalization(id)
            }
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        mixJob?.cancel()
        transition.clear()
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        val causes = generateSequence<Throwable>(error) { it.cause }
        val resolutionFailure = causes.filterIsInstance<StreamUnavailableException>().firstOrNull()
        val http = causes.filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()
        if (player.currentPosition - lastRecoveryPosition >= 30_000L) retriedUrl = false
        val song = songs[id] ?: item.toSong()
        val action = PlaybackErrors.action(error.errorCode, http?.responseCode, song.isLocal, retriedUrl, song.isMusicVideo())
        if (action != PlaybackErrors.Action.REFRESH_URL || resolutionFailure != null) {
            fail(PlaybackErrors.message(error.errorCode, http?.responseCode, resolutionFailure), action)
            return
        }

        lastRecoveryPosition = player.currentPosition
        retriedUrl = true
        val quality = factory.providerSelection(id)?.quality ?: factory.streamSelection(id)?.quality ?: factory.effectiveStreamQuality()
        recoveryJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { factory.recover(id, quality) }
                PlaybackErrors.resumeAfterRefresh(player, error, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (player.playerError === error) fail(PlaybackErrors.message(error.errorCode, http?.responseCode, e as? StreamUnavailableException), PlaybackErrors.Action.KEEP)
            }
        }
    }

    private fun fail(message: String?, action: PlaybackErrors.Action) {
        _state.update { it.copy(error = message ?: "No se pudo reproducir", isBuffering = false) }
        consecutiveFailures++
        if (PlaybackErrors.shouldAdvance(action, consecutiveFailures, player.playWhenReady) && player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
        }
    }

    // ---- Internos ---------------------------------------------------------------------------

    private fun publish(queueChanged: Boolean) {
        _state.update { old ->
            val queue = if (queueChanged || old.queue.size != player.mediaItemCount) {
                List(player.mediaItemCount) { i -> player.getMediaItemAt(i).let { songs[it.mediaId] ?: it.toSong() } }
            } else {
                old.queue
            }
            old.copy(
                queue = queue,
                currentIndex = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex,
                isPlaying = player.isPlaying,
                isBuffering = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady,
                canExtendQueue = canExtendQueue(),
                durationMs = player.duration.takeIf { it > 0 } ?: (queue.getOrNull(player.currentMediaItemIndex)?.durationSec ?: 0) * 1000L,
                repeatMode = when (player.repeatMode) {
                    Player.REPEAT_MODE_ALL -> RepeatMode.ALL
                    Player.REPEAT_MODE_ONE -> RepeatMode.ONE
                    else -> RepeatMode.OFF
                },
            )
        }
        OndaraWidget.update(context, _state.value)
    }

    /** O(1) al editar la cola: solo interesan las dos posiciones siguientes en su orden real. */
    private fun prefetchNext() {
        val indices = upcomingIndices(player.currentMediaItemIndex, player.mediaItemCount, player.repeatMode == Player.REPEAT_MODE_ALL)
        val ids = indices.map { player.getMediaItemAt(it) }
            .filterNot { (songs[it.mediaId] ?: it.toSong()).isLocal }.map { it.mediaId }.distinct()
        val quality = factory.effectiveStreamQuality()
        val plan = ids to quality
        if (plan == prefetchPlan) return
        prefetchJob?.cancel()
        prefetchPlan = null
        if (player.playbackState != Player.STATE_READY) return
        prefetchPlan = plan
        prefetchJob = scope.launch(Dispatchers.IO) {
            ids.forEach { id ->
                launch {
                    try {
                        factory.prefetch(id, quality)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // La reproducción volverá a intentar la resolución si falla la precarga.
                    }
                }
            }
        }
    }

    private fun canExtendQueue(): Boolean {
        if ((!radio && !settings.value.ondaraFlow) || player.repeatMode != Player.REPEAT_MODE_OFF) return false
        val current = player.currentMediaItem?.mediaId ?: return false
        return songs[current]?.isLocal == false && current != exhaustedFlowSeed
    }

    private fun extendWithFlow() {
        if (!canExtendQueue() || player.mediaItemCount - player.currentMediaItemIndex > 2 || flowJob?.isActive == true) return
        val seed = player.currentMediaItem?.mediaId?.let(songs::get) ?: return
        val existing = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
        flowJob = scope.launch {
            val more = try {
                withContext(Dispatchers.IO) { buildFlow(seed, existing) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                emptyList()
            }
            val loaded = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }.toHashSet()
            val additions = more.filter { loaded.add(it.id) }
            if (additions.isEmpty()) exhaustedFlowSeed = seed.id
            else addToQueue(additions)
            if (pendingFlowSkip != null && pendingFlowSkip == player.currentMediaItem?.mediaId) {
                pendingFlowSkip = null
                if (player.hasNextMediaItem()) next()
            }
            flowJob = null
            _state.update { it.copy(canExtendQueue = canExtendQueue()) }
            if (seed.id != player.currentMediaItem?.mediaId) extendWithFlow()
        }
    }

    private fun updateNormalization(id: String) {
        val stream = factory.streamSelection(id)?.stream
        normalizationGain = if (settings.value.normalizeVolume) Gain.normalization(stream?.loudnessDb) else 1f
        applyVolume()
    }

    private var qualityJob: Job? = null

    private fun updateStreamInfo() {
        qualityJob?.cancel()
        val item = player.currentMediaItem ?: return
        val format = player.currentAudioFormat()
        val stream = factory.streamSelection(item.mediaId)?.stream
        val local = item.mediaId.startsWith(Song.LOCAL_PREFIX)
        val info = format?.toStreamInfo(stream, local)?.withProvider(factory.providerSelection(item.mediaId)?.candidate?.quality)
            ?.let(::withOutputRoute)
        _streamInfo.value = info
        if (local && info != null) qualityJob = scope.launch {
            val row = localTracks.get(item.mediaId) ?: return@launch
            if (player.currentMediaItem?.mediaId == item.mediaId) {
                _streamInfo.value = withOutputRoute(
                    info.copy(
                        bitDepth = row.bits ?: info.bitDepth,
                        channels = row.channels ?: info.channels,
                        sampleRateHz = row.frequency ?: info.sampleRateHz,
                        bitrate = row.bitrate ?: info.bitrate,
                        dsdConverted = row.codec == "DSD" && info.codec == "PCM",
                    ),
                )
            }
        }
        if (player.isPlaying && !loggedStream && info != null) {
            loggedStream = true
            Log.d("OndaraAudio", "itag=${info.itag ?: "?"} códec=${info.codec} bitrate=${info.bitrate.takeIf { it > 0 } ?: "?"} bps")
        }
    }

    private fun withOutputRoute(info: StreamInfo): StreamInfo {
        val direct = routes.usbDirect.value
        val rate = direct.sampleRateHz
        return if (rate != null) {
            val exact = direct.bitPerfect && !info.dsdConverted
            info.copy(
                output = routes.usbDac.value,
                outputSampleRateHz = rate,
                bitPerfect = if (exact) BitPerfectState.USB_DIRECT_BIT_PERFECT else BitPerfectState.DIRECT,
            )
        } else {
            info.copy(output = routes.route.value, outputSampleRateHz = routes.outputSampleRateHz.value, bitPerfect = routes.bitPerfect.value)
        }
    }

    private fun applyVolume() {
        // Bit a bit: volumen digital 1,0 (sin normalización); el volumen lo lleva el DAC o el sistema.
        player.volume = if (routes.cleanAudioRequested) 1f else normalizationGain * fadeGain
    }

    private fun applySettings(s: UserSettings) {
        _state.update { it.copy(canExtendQueue = canExtendQueue()) }
        val clean = routes.cleanAudioRequested
        val preload = if (s.autoMix && !clean) autoMixPreload else ExoPlayer.PreloadConfiguration.DEFAULT
        if (player.preloadConfiguration.targetPreloadDurationUs != preload.targetPreloadDurationUs) {
            player.preloadConfiguration = preload
        }
        val skip = s.skipSilence && !clean
        val changed = player.skipSilenceEnabled != skip
        player.skipSilenceEnabled = skip
        val lab = s.audioLab
        val parameters = if (clean) PlaybackParameters.DEFAULT else PlaybackParameters(lab.rate, lab.pitch)
        if (player.playbackParameters != parameters) player.playbackParameters = parameters
        if (changed) rebuildAudioChain()
        prefetchNext()
        player.currentMediaItem?.mediaId?.let(::updateNormalization)
        applyOffload(s)
        scheduleMix(force = true)
    }

    /**
     * Al cambiar el interruptor general del ecualizador, Media3 solo reconstruye la cadena de procesadores
     * al reconfigurar el *sink*: se vuelve a preparar en la misma posición (corte de ~100 ms, solo al
     * encender o apagar; los demás cambios son instantáneos).
     */
    private fun rebuildAudioChain() {
        transition.clear()
        mixJob?.cancel()
        applyOffload(settings.value)
        if (player.playbackState == Player.STATE_IDLE || player.mediaItemCount == 0) return
        val index = player.currentMediaItemIndex
        val position = player.currentPosition
        player.stop()
        player.seekTo(index, position)
        player.prepare()
    }

    /** Offload solo sin efectos ni crossfade: la ruta queda bit-exact y el DSP del sistema ahorra batería. */
    @Suppress("ComplexCondition") // el offload exige que ninguna etapa altere la señal
    private fun applyOffload(s: UserSettings) {
        // Bit a bit: sin offload (la pista va al mezclador bit a bit del DAC, no al DSP del sistema).
        val mode = if (!routes.cleanAudioRequested && !effects.chainEnabled.value && s.audioLab.rate == 1f && s.audioLab.pitch == 1f && !s.skipSilence && s.crossfadeSeconds == 0 && !s.autoMix) {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else {
            TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        }
        val preferences = TrackSelectionParameters.AudioOffloadPreferences.Builder().setAudioOffloadMode(mode).build()
        if (player.trackSelectionParameters.audioOffloadPreferences != preferences) {
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setAudioOffloadPreferences(preferences).build()
        }
    }

    /** Pide al sistema que espacialice (Android 12L+) salvo que el usuario lo desactive. */
    private fun applyAudioAttributes(p: ExoPlayer) {
        val spatial = effects.state.value.spatial.systemSpatializer && !routes.cleanAudioRequested
        val behavior = if (spatial) C.SPATIALIZATION_BEHAVIOR_AUTO else C.SPATIALIZATION_BEHAVIOR_NEVER
        if (p.audioAttributes.spatializationBehavior == behavior) return
        p.setAudioAttributes(p.audioAttributes.buildUpon().setSpatializationBehavior(behavior).build(), true)
    }

    /**
     * Crossfade real con dos reproductores: cuando a la canción le quedan `crossfadeSeconds`, su cola
     * pasa al reproductor secundario (fade-out `cos`) y el principal salta a la siguiente (fade-in `sin`):
     * curva de igual potencia. Sin crossfade, ExoPlayer ya encadena las pistas sin huecos (gapless).
     */
    /** Bit a bit: un solo AudioTrack; el crossfade mezclaría dos pistas. */
    private fun crossfadeSeconds() = if (routes.cleanAudioRequested) 0 else settings.value.crossfadeSeconds

    @Suppress("CyclomaticComplexMethod") // un bucle de fundido: manual, automático y CrossMix comparten el reloj
    private suspend fun crossfadeLoop() {
        while (scope.isActive) {
            delay(200)
            // Con Automix, el fundido alternativo usa también PCM precargado. Si no llegó,
            // Media3 conserva el avance normal de la cola.
            if (settings.value.autoMix) continue
            val seconds = crossfadeSeconds()
            if (seconds <= 0 || !player.isPlaying || player.repeatMode == Player.REPEAT_MODE_ONE || !player.hasNextMediaItem()) continue
            val duration = player.duration
            val item = player.currentMediaItem ?: continue
            if (duration <= seconds * 2000L || crossfadingFrom == item.mediaId) continue
            val remaining = duration - player.currentPosition
            if (remaining > seconds * 1000L) continue
            crossfadingFrom = item.mediaId
            val outGain = normalizationGain
            outgoing.playbackParameters = player.playbackParameters
            outgoing.setMediaItem(item, player.currentPosition)
            outgoing.volume = outGain
            outgoing.prepare()
            outgoing.play()
            fadeGain = 0f
            applyVolume()
            player.seekToNextMediaItem()
            val total = remaining.coerceAtLeast(500)
            val crossMix = settings.value.transitionStyle == "crossmix"
            val revision = transportRevision
            try {
                while (!routes.cleanAudioRequested && revision == transportRevision && crossfadeSeconds() == seconds) {
                    val paused = !player.playWhenReady ||
                        player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE
                    outgoing.playWhenReady = !paused
                    if (outgoing.playbackState == Player.STATE_ENDED || outgoing.playerError != null) break
                    val t = player.currentPosition.toFloat() / total
                    if (t >= 1f) break
                    val blend = t * t * (3f - 2f * t)
                    fadeGain = if (crossMix) blend else Gain.fadeIn(t)
                    applyVolume()
                    outgoing.volume = outGain * (if (crossMix) 1f - blend else Gain.fadeOut(t))
                    delay(40)
                }
            } finally {
                fadeGain = 1f
                applyVolume()
                outgoing.stop()
                outgoing.clearMediaItems()
            }
        }
    }

    private fun scheduleMix(force: Boolean = false) {
        val prefs = settings.value
        val p = player
        val nextIndex = p.nextMediaItemIndex
        val timeline = p.currentTimeline
        val duration = p.duration
        val eligible = prefs.autoMix && !routes.cleanAudioRequested && !prefs.skipSilence &&
            prefs.audioLab.rate == 1f && prefs.audioLab.pitch == 1f && p.repeatMode != Player.REPEAT_MODE_ONE &&
            nextIndex != C.INDEX_UNSET && duration > 8_000 && p.playbackState in Player.STATE_BUFFERING..Player.STATE_READY
        val pair = if (eligible) {
            val window = Timeline.Window()
            val from = timeline.getWindow(p.currentMediaItemIndex, window)
            val fromUid = timeline.getUidOfPeriod(from.firstPeriodIndex)
                .takeIf { from.firstPeriodIndex == from.lastPeriodIndex && from.positionInFirstPeriodUs == 0L }
            val to = timeline.getWindow(nextIndex, window)
            val toUid = timeline.getUidOfPeriod(to.firstPeriodIndex)
                .takeIf { to.firstPeriodIndex == to.lastPeriodIndex && to.positionInFirstPeriodUs == 0L }
            if (fromUid != null && toUid != null && fromUid != toUid) MixPair(fromUid, toUid) else null
        } else null
        if (force || !prefs.autoMix || routes.cleanAudioRequested) mixArrival = null
        if (!transition.select(pair, force, mixArrival)) return
        mixJob?.cancel()
        if (pair == null) return
        val from = p.currentMediaItem ?: return
        val to = p.getMediaItemAt(nextIndex)
        if (listOf(from, to).any { songs[it.mediaId]?.videoType == app.ondara.core.model.MusicVideoType.PODCAST }) return
        val tier = governor.tier.value
        val sources = factory.dataSourceFactory()
        mixJob = scope.launch {
            val pcm = withContext(mixWorker) {
                try {
                    mixAnalysis.prepare(sources, from, to, duration * 1000, tier, prefs.crossfadeSeconds,
                        prefs.transitionStyle == "crossmix", coroutineContext[Job]!!)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.d("Ondara", "Ventana PCM no disponible para Automix", e)
                    null
                }
            }
            if (pcm != null && player.currentPosition * 1000 < pcm.cueUs) transition.publish(pair, pcm)
        }
    }

    internal fun onPlaybackServiceDestroyed() {
        val connection = sessionConnection
        sessionConnection = null
        connection?.let(MediaController::releaseFuture)
        mixJob?.cancel()
        transition.clear()
        if (routes.usbDirect.value.claimed) player.stop()
    }

    private fun ensureService() {
        if (sessionConnection != null) return
        // La conexión mantiene la sesión disponible para los controles del sistema.
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val connection = MediaController.Builder(context, token).buildAsync()
        sessionConnection = connection
        connection.addListener({
            if (sessionConnection === connection && runCatching { connection.get() }.isFailure) {
                sessionConnection = null
                MediaController.releaseFuture(connection)
            }
        }, androidx.core.content.ContextCompat.getMainExecutor(context))
    }
}

/** Formato de la pista seleccionada; el renderizador puede conservar el anterior durante la transición. O(t) con t pistas. */
@OptIn(UnstableApi::class)
private fun ExoPlayer.currentAudioFormat(): Format? {
    val group = currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected } ?: return null
    val index = (0 until group.length).firstOrNull { group.isTrackSelected(it) } ?: return null
    val selected = group.getTrackFormat(index)
    return audioFormat?.takeIf { it == selected } ?: selected
}

@OptIn(UnstableApi::class)
private fun Format.toStreamInfo(stream: ResolvedStream?, local: Boolean): StreamInfo? {
    val mime = sampleMimeType ?: codecs?.let(MimeTypes::getAudioMediaMimeType) ?: return null
    val codec = app.ondara.core.model.audioCodec(mime)
    val lossless = app.ondara.core.model.isLosslessCodec(codec)
    val bitrate = averageBitrate.takeIf { it > 0 } ?: stream?.bitrate?.takeIf { it > 0 } ?: this.bitrate.coerceAtLeast(0)
    return StreamInfo(
        codec = codec,
        bitrate = bitrate,
        sampleRateHz = sampleRate.takeIf { it > 0 },
        itag = stream?.itag,
        lossless = lossless,
        channels = channelCount.takeIf { it > 0 },
        sourceName = if (local) "En este dispositivo" else null,
        providerId = if (local) "local" else null,
        bitDepth = if (lossless && Util.isEncodingLinearPcm(pcmEncoding)) Util.getPcmFrameSize(pcmEncoding, 1) * 8 else null,
    )
}

/**
 * Completa la calidad leída del `Format` real con lo que declara el servidor: nombre de la fuente y, si el códec
 * **real** coincide con el declarado, la profundidad (el `Format` de un FLAC comprimido no siempre la trae). El códec
 * nunca se toma del servidor, así que un MP3 servido como "lossless" no consigue insignia. O(1).
 */
internal fun StreamInfo.withProvider(declared: AudioQualityInfo?): StreamInfo {
    if (declared == null) return this
    val sameCodec = declared.codec.equals(codec, ignoreCase = true)
    return copy(
        sourceName = declared.sourceName ?: sourceName,
        providerId = declared.providerId ?: providerId,
        bitDepth = bitDepth ?: declared.bitDepth.takeIf { sameCodec && lossless },
        channels = channels ?: declared.channels,
        sampleRateHz = sampleRateHz ?: declared.sampleRateHz.takeIf { sameCodec },
    )
}

/** Como máximo dos posiciones distintas, con vuelta al inicio si se repite la cola. O(1). */
internal fun upcomingIndices(index: Int, count: Int, repeatAll: Boolean): List<Int> {
    if (index !in 0 until count) return emptyList()
    return (1..minOf(2, count - 1)).mapNotNull { offset ->
        val next = index + offset
        if (repeatAll) next % count else next.takeIf { it < count }
    }
}
