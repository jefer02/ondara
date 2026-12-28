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
import kotlinx.coroutines.flow.combine
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.ondara.core.data.SettingsCache
import app.ondara.core.domain.BuildFlowQueueUseCase
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PerfLog
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.PendingPlayback
import app.ondara.core.domain.PlaybackAction
import app.ondara.core.domain.PlaybackRedirectSlot
import app.ondara.core.model.BitPerfectState
import app.ondara.core.model.EqualizerBand
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.model.RepeatMode
import app.ondara.core.model.ResolvedStream
import app.ondara.core.model.Song
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.StreamInfo
import app.ondara.core.model.UserSettings
import app.ondara.core.domain.audio.OverlapPolicy
import app.ondara.core.domain.audio.engine.allowsMixer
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
 * Implementación de [PlayerController] sobre el ExoPlayer principal del proceso.
 * `PlaybackService` envuelve ese mismo reproductor en una MediaSession (notificación, pantalla de
 * bloqueo, Android Auto). Todas las operaciones sobre el reproductor ocurren en el hilo principal.
 */
// Supera el umbral de LargeClass por el pegamento de la cola guardada y del conteo de escuchas (la lógica vive en
// QueueStore, MediaQueue y ListenTracker).
// Partir el controlador queda pendiente: tocarlo a fondo arriesga la
// reproducción, que es lo que más se rompía. Por lo mismo recibe sus dependencias tal cual (LongParameterList): la
// ranura de Ondara Connect (decisión 163) es la que pasa del umbral.
@Suppress("LargeClass", "LongParameterList")
@OptIn(UnstableApi::class)
@Singleton
class PlayerControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val factory: PlayerFactory,
    private val caches: PlaybackCaches,
    private val storage: PlaybackStorage,
    private val settings: SettingsCache,
    private val library: LibraryRepository,
    private val buildFlow: BuildFlowQueueUseCase,
    meter: AmplitudeMeter,
    private val effects: AudioEffectsControllerImpl,
    private val routes: app.ondara.playback.audio.AudioRouteMonitorImpl,
    private val taste: app.ondara.core.domain.taste.TasteRepository,
    /** Ondara Connect: con un televisor conectado, lo que haría sonar música aquí va allí (decisión 163). */
    private val redirects: PlaybackRedirectSlot,
    /**
     * Ondara Connect en el teléfono (ausente en la TV): con un televisor conectado la sesión del sistema lo muestra.
     * `Provider` porque Connect depende de este controlador: se pide después de construirlo.
     */
    remote: java.util.Optional<javax.inject.Provider<app.ondara.core.domain.RemotePlayback>>,
) : PlayerController, Player.Listener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(PlayerState())
    override val state: StateFlow<PlayerState> = _state.asStateFlow()
    private val _streamInfo = MutableStateFlow<StreamInfo?>(null)
    override val streamInfo: StateFlow<StreamInfo?> = _streamInfo.asStateFlow()
    override val amplitude: StateFlow<Float> = meter.amplitude

    private val songs = HashMap<String, Song>()

    /** Renovaciones del enlace en la canción actual; YouTube puede entregar varios enlaces seguidos que rechaza. */
    private var recoveries = 0

    private var lastRecoveryPosition = 0L
    private var recoveryJob: Job? = null

    /** Fallos seguidos sin que ninguna canción llegue a sonar; corta el bucle de saltos. */
    private var consecutiveFailures = 0

    /** Aparición que eligió el usuario (tocarla, siguiente, anterior, saltar): si falla no se cambia sola por otra. */
    private var chosenItem: MediaItem? = null

    /** Reintentos automáticos desde cero de la canción actual tras un fallo pasajero. */
    private val autoRetries = RetryBudget()

    /** El último fallo ocurrió sin conexión: se reintenta al volver la red. */
    private var retryWhenOnline = false
    override val pendingPlayback = PendingPlayback()
    private val playbackQueue = MediaQueue()
    private val queueSaver = QueueSaver(scope, storage.queue) {
        playbackQueue.snapshot(player, queueSongs(), _state.value.shuffle, _state.value.context, radio)
    }
    private var restoreJob: Job? = null

    /** Instalando la cola guardada: no es una reproducción nueva (no se marca como reciente). */
    private var restoring = false

    /** Historial y estadísticas solo cuentan escuchas reales (30 s o media canción). */
    private val listens = ListenTracker(scope) { song -> scope.launch { runCatching { library.recordPlay(song) } } }
    private var sleepJob: Job? = null
    private var flowJob: Job? = null
    private var pendingFlowSkip: String? = null
    private var exhaustedFlowSeed: String? = null
    private var radio = false
    private val preloader = AudioPreloader(scope, factory)
    private var appliedSettings: UserSettings? = null
    private var touchedId: String? = null
    private var sessionConnection: com.google.common.util.concurrent.ListenableFuture<MediaController>? = null
    private var normalizationGain = 1f
    private class OutputOwner(@Volatile var active: Boolean = true)
    private var outputOwner = OutputOwner()
    private var primary: ExoPlayer? = null
    internal var onPlayerReplaced: ((ExoPlayer) -> Unit)? = null
    private var incomingGain = 1f
    private val automatic = AutomaticTransition(
        scope, { primary }, ::automaticEnabled, { settings.value.automaticGaplessAlbums },
        ::prepareAutomatic, ::promoteAutomatic, { gain -> incomingGain = gain; applyVolume() }, routes::publishAutomaticFade,
    )
    private val transition = MixTransition()
    private var mixJob: Job? = null
    private val mixWorker = Dispatchers.IO.limitedParallelism(1)

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
            automatic.finish()
            scheduleMix(force = true)
            queueSaver.stateChanged()
        }
    }

    private var loggedStream = false

    /** Reproductor principal; lo comparte la MediaSession del servicio. */
    val player: ExoPlayer
        get() = primary ?: createPrimary()

    private fun createPrimary(): ExoPlayer {
        val owner = outputOwner
        val p = factory.create(handleAudioFocus = true, transition = transition, ownsOutput = { owner.active })
        primary = p
        attach(p)
        scope.launch { settings.state.collect { applySettings(it) } }
        scope.launch {
            factory.network.estimator.state.collect {
                prefetchNext()
                scheduleMix()
            }
        }
        scope.launch {
            factory.network.estimator.state.map { it.kind != NetworkClass.OFFLINE }.distinctUntilChanged().drop(1).collect { online ->
                if (online && retryWhenOnline && player.playerError != null && player.playWhenReady) retryCurrent()
            }
        }
        scope.launch {
            routes.route.map { it?.id }.distinctUntilChanged().drop(1).collect {
                if (!routes.usbDirect.value.claimed && !routes.cleanAudioRequested) rebuildAudioChain()
                scheduleMix(force = true)
            }
        }
        scope.launch { routes.routeDecision.collect {
            if (it?.mode?.allowsMixer == false) automatic.finish()
            automatic.schedule()
        } }
        scope.launch { effects.chainEnabled.drop(1).collect { rebuildAudioChain() } }
        scope.launch { effects.state.map { it.spatial.systemSpatializer }.distinctUntilChanged().collect { applyAudioAttributes(player) } }
        observeBitPerfect()
        restoreJob = scope.launch { restoreSavedQueue() }
        return p
    }

    /** Cola de la sesión anterior, en pausa. Si el usuario ya empezó a reproducir otra cosa, no se toca. */
    private suspend fun restoreSavedQueue() {
        try {
            val saved = runCatching { storage.queue.load() }.getOrNull() ?: return
            if (player.mediaItemCount > 0) return
            register(saved.songs)
            restoring = true
            try {
                playbackQueue.restore(player, saved)
            } finally {
                restoring = false
            }
            radio = saved.radio
            chosenItem = player.currentMediaItem
            _state.update { it.copy(shuffle = saved.shuffle, context = saved.context) }
            publish(queueChanged = true)
        } finally {
            queueSaver.enable()
        }
    }

    /** Cola para la reanudación del sistema (botón multimedia con la app cerrada), o `null` si no hay. */
    internal suspend fun resumableQueue(): androidx.media3.session.MediaSession.MediaItemsWithStartPosition? {
        player // Crea el reproductor (y lanza la restauración) si el servicio arrancó antes que la interfaz.
        restoreJob?.join()
        return player.resumptionItems()
    }

    private fun queueSongs(): List<Song> =
        List(player.mediaItemCount) { i -> player.getMediaItemAt(i).let { it.queuedSong ?: songs[it.mediaId] ?: it.toSong() } }

    private fun attach(p: ExoPlayer) {
        p.addListener(this)
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                val id = p.currentMediaItem?.mediaId ?: return
                if (primary === p) PerfLog.event(id)?.once("primer_audio")
            }

            override fun onDownstreamFormatChanged(eventTime: AnalyticsListener.EventTime, mediaLoadData: androidx.media3.exoplayer.source.MediaLoadData) {
                if (primary === p && mediaLoadData.trackType == C.TRACK_TYPE_AUDIO) {
                    val window = eventTime.timeline
                    if (eventTime.windowIndex in 0 until window.windowCount) {
                        val id = window.getWindow(eventTime.windowIndex, androidx.media3.common.Timeline.Window()).mediaItem.mediaId
                        PerfLog.event(id)?.once("primer_buffer")
                    }
                }
            }

            override fun onAudioTrackInitialized(eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig) {
                if (primary === p) routes.onTrackFormat(audioTrackConfig.encoding, audioTrackConfig.sampleRate, audioTrackConfig.channelConfig)
            }
        })
    }

    /** Ruta bit a bit (v6): se vuelve a configurar el reproductor activo al cambiar de mezclador. */
    private fun observeBitPerfect() {
        routes.onMixerChanged = { rebuildAudioChain() }
        scope.launch {
            // Entrar o salir de la ruta limpia exige recrear la cadena (otro sink, sin EQ ni saltar silencios).
            // La configuración del motor por DAC decide si se usa el controlador propio o el mezclador de Android.
            combine(settings.state, routes.usbDac, routes.directTargets, routes.engineConfigs) { prefs, _, _, _ ->
                Triple(routes.cleanAudioRequested, routes.directRequested, prefs.usbDirect)
            }.distinctUntilChanged().drop(1).collect { (_, requested, enabled) ->
                applySettings(settings.value, routeChanged = true)
                applyAudioAttributes(player)
                // El sink conserva los buffers del decodificador al pasar a Android tras una desconexión.
                if (requested || !enabled || !routes.usbDirect.value.claimed) rebuildAudioChain()
            }
        }
        scope.launch {
            val directFormat = routes.usbDirect.map { it.sampleRateHz to it.bitPerfect }.distinctUntilChanged()
            combine(routes.bitPerfect, routes.route, routes.outputSampleRateHz, directFormat) { _, _, _, _ -> }.collect { updateStreamInfo() }
        }
        scope.launch {
            routes.usbDirect.map { it.claimed }.distinctUntilChanged().collect { player.setHandleAudioBecomingNoisy(!it) }
        }
        scope.launch {
            // Con el DAC reclamado Android no avisa de «audio becoming noisy»: al desconectarlo se pausa aquí, para
            // que la música no siga de golpe por el altavoz.
            routes.usbDirect.map { it.failure == app.ondara.playback.audio.UsbDirectAudioSink.DISCONNECTED }
                .distinctUntilChanged()
                .collect { disconnected -> if (disconnected) player.pause() }
        }
    }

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
        if (redirects.redirect(PlaybackAction.Play(songs, startIndex, shuffle))) return
        if (!shuffle) return startQueue(songs.map(Song::queueItem), startIndex, false, context)
        scope.launch {
            val items = pendingPlayback.load { songs.shuffleCandidates(settings.value.offlineMode, caches) }
            if (items.isEmpty()) {
                _state.update { it.copy(error = "No hay canciones disponibles para reproducir") }
            } else {
                startQueue(items, null, true, context)
            }
        }
    }

    override fun playShuffledFrom(songs: List<Song>, startIndex: Int, context: PlaybackContext) {
        if (songs.isEmpty() || redirects.redirect(PlaybackAction.Play(songs, startIndex, shuffle = true, keepFirst = true))) return
        startQueue(songs.map(Song::queueItem), startIndex, true, context)
    }

    private fun startQueue(items: List<MediaItem>, selectedIndex: Int?, shuffle: Boolean, context: PlaybackContext?) {
        pendingPlayback.cancel()
        automatic.cancel()
        ensureService()
        register(items.mapNotNull { it.queuedSong })
        recoveryJob?.cancel()
        cancelFlow()
        exhaustedFlowSeed = null
        radio = context?.type == "Radio"
        consecutiveFailures = 0
        playbackQueue.start(player, items, selectedIndex, shuffle) { touch(it, "play") }
        // Con Aleatorio sobre la colección la primera la sortea Ondara: si falla puede pasar a otra.
        chosenItem = if (shuffle && selectedIndex == null) null else player.currentMediaItem
        _state.update { it.copy(shuffle = shuffle, error = null, context = context) }
    }

    override fun playNext(song: Song) {
        if (redirects.redirect(PlaybackAction.PlayNext(song))) return
        if (player.mediaItemCount == 0) return play(listOf(song))
        register(listOf(song))
        player.addMediaItem(player.currentMediaItemIndex + 1, song.queueItem())
    }

    override fun addToQueue(songs: List<Song>) {
        if (songs.isEmpty() || redirects.redirect(PlaybackAction.AddToQueue(songs))) return
        appendToQueue(songs)
    }

    /** Añade a la cola local (también lo usa Ondara Flow, que nunca se redirige: el televisor extiende su propia cola). */
    private fun appendToQueue(songs: List<Song>) {
        if (player.mediaItemCount == 0) return play(songs)
        register(songs)
        player.addMediaItems(songs.map(Song::queueItem))
    }

    override fun togglePlayPause() {
        if (redirects.redirect(PlaybackAction.SetPlaying(null))) return pauseHere()
        applyPlaying(!(player.isPlaying || player.playWhenReady && (player.playbackState == Player.STATE_BUFFERING || recovering())))
    }

    /** Se está renovando el enlace o esperando para reintentar: para el usuario la canción está cargando. */
    private fun recovering() = recoveryJob?.isActive == true

    /** Notificación, pantalla de bloqueo, auriculares y coche (mismo gancho que las pantallas). */
    internal fun setPlaying(playing: Boolean) {
        if (redirects.redirect(PlaybackAction.SetPlaying(playing))) return pauseHere()
        applyPlaying(playing)
    }

    /** Pausa aquí sin pasar por la redirección: la música ya suena en el televisor. */
    override fun pauseHere() = applyPlaying(false)

    private fun applyPlaying(playing: Boolean) {
        pendingPlayback.cancel()
        if (!playing) {
            // Pausar durante un reintento lo anula; al volver a reproducir se intenta desde cero.
            if (recovering()) recoveryJob?.cancel()
            player.pause()
            return
        }
        val ended = player.playbackState == Player.STATE_ENDED
        val item = if (ended && player.mediaItemCount > 0) player.getMediaItemAt(0) else player.currentMediaItem
        item?.let { if (ended) touch(it.mediaId, "play") else PerfLog.begin(it.mediaId, "play") }
        ensureService()
        if (player.playbackState == Player.STATE_IDLE && !recovering()) {
            if (player.playerError != null) {
                retryCurrent()
            } else {
                recoveries = 0
                player.prepare()
            }
        }
        if (ended) player.seekTo(0, 0)
        player.play()
    }

    /**
     * «Toca reproducir para reintentar»: vuelve a pedir la canción actual desde cero. El enlace que falló se olvida
     * aunque siga dentro de su TTL; si no, el reintento repetía la misma URL rechazada.
     */
    private fun retryCurrent() {
        recoveryJob?.cancel()
        player.currentMediaItem?.mediaId?.let(factory::forget)
        recoveries = 0
        autoRetries.reset()
        consecutiveFailures = 0
        retryWhenOnline = false
        _state.update { it.copy(error = null) }
        player.prepare()
    }

    override fun next() {
        if (redirects.redirect(PlaybackAction.Next)) return
        pendingPlayback.cancel()
        recordVoluntarySkip()
        advance()
    }

    /**
     * Señal negativa débil para el perfil (v9): solo un «siguiente» pulsado por el usuario en los primeros segundos de
     * una canción que estaba sonando sin error. Los avances automáticos, fallos de red o de fuente no pasan por aquí.
     */
    private fun recordVoluntarySkip() {
        if (player.playerError != null || player.playbackState != Player.STATE_READY) return
        val song = player.currentMediaItem?.let { it.queuedSong ?: songs[it.mediaId] } ?: return
        val position = player.currentPosition
        val duration = player.duration.takeIf { it > 0 } ?: (song.durationSec * 1_000L)
        scope.launch { runCatching { taste.recordSkip(song, position, duration) } }
    }

    private fun advance() {
        if (player.hasNextMediaItem()) {
            touch(player.getMediaItemAt(player.nextMediaItemIndex).mediaId, "next")
            player.seekToNextMediaItem()
            chosenItem = player.currentMediaItem
            if (player.playerError != null) player.prepare()
        } else if (canExtendQueue()) {
            pendingFlowSkip = player.currentMediaItem?.mediaId
            extendWithFlow()
        }
    }

    override fun previous() {
        if (redirects.redirect(PlaybackAction.Previous)) return
        pendingPlayback.cancel()
        pendingFlowSkip = null
        if (player.currentPosition > 4_000 || !player.hasPreviousMediaItem()) {
            player.seekTo(0)
            chosenItem = player.currentMediaItem
            if (player.playerError != null) retryCurrent()
        } else {
            touch(player.getMediaItemAt(player.previousMediaItemIndex).mediaId, "anterior")
            player.seekToPreviousMediaItem()
            chosenItem = player.currentMediaItem
            if (player.playerError != null) player.prepare()
        }
    }

    override fun seekTo(positionMs: Long) {
        if (!redirects.redirect(PlaybackAction.Seek(positionMs))) player.seekTo(positionMs)
    }

    internal fun seekTo(index: Int, positionMs: Long) {
        if (index !in 0 until player.mediaItemCount) return
        val action = if (index == player.currentMediaItemIndex) PlaybackAction.Seek(positionMs) else PlaybackAction.Play(queueSongs(), index)
        if (redirects.redirect(action)) return
        pendingPlayback.cancel()
        val same = index == player.currentMediaItemIndex
        if (!same) touch(player.getMediaItemAt(index).mediaId, "salto")
        player.seekTo(index, positionMs)
        chosenItem = player.currentMediaItem
        if (player.playerError != null) if (same) retryCurrent() else player.prepare()
    }

    override fun seekBy(deltaMs: Long) {
        if (redirects.redirect(PlaybackAction.SeekBy(deltaMs))) return
        val position = positionMs()
        val duration = state.value.durationMs.coerceAtLeast(0)
        val target = if (deltaMs > 0 && position > Long.MAX_VALUE - deltaMs) Long.MAX_VALUE else position + deltaMs
        player.seekTo(target.coerceIn(0, duration))
    }

    override fun skipToIndex(index: Int) {
        // Saltar en la cola del teléfono con el televisor conectado: esa cola, desde esa canción, pasa a sonar allí.
        if (index in 0 until player.mediaItemCount && redirects.redirect(PlaybackAction.Play(queueSongs(), index))) return
        if (index in 0 until player.mediaItemCount) {
            pendingPlayback.cancel()
            val same = index == player.currentMediaItemIndex
            touch(player.getMediaItemAt(index).mediaId, "salto")
            player.seekTo(index, 0)
            chosenItem = player.currentMediaItem
            if (player.playbackState == Player.STATE_IDLE) {
                if (same && player.playerError != null) retryCurrent() else player.prepare()
            }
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
        pendingPlayback.cancel()
        val enabled = playbackQueue.toggle(player)
        _state.update { it.copy(shuffle = enabled) }
        queueSaver.queueChanged()
        refreshFlow()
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
        if (seed.isLocal || redirects.redirect(PlaybackAction.Play(listOf(seed), radio = true))) return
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
            // Con un televisor conectado el temporizador lo pausa a él (decisión 171); el teléfono ya estaba callado.
            redirects.redirect(PlaybackAction.SetPlaying(false))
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
        if (events.containsAny(Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_IS_PLAYING_CHANGED)) {
            automatic.follow(player.playWhenReady)
            automatic.schedule()
        }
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
                Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
            )
        ) {
            val changed = events.containsAny(Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)
            publish(queueChanged = changed)
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) queueSaver.queueChanged()
            else if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_REPEAT_MODE_CHANGED)) queueSaver.stateChanged()
            if (changed || events.containsAny(Player.EVENT_REPEAT_MODE_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED,
                    Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED)) prefetchNext()
            if (player.playbackState == Player.STATE_READY) player.currentMediaItem?.let { PerfLog.event(it.mediaId)?.once("STATE_READY") }
        }
    }

    private fun touch(id: String, action: String) {
        touchedId = id
        preloader.cancel()
        PerfLog.begin(id, action)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        // Con el televisor conectado nada suena aquí, aunque llegue por un camino que no pasa por el controlador
        // (p. ej. reanudar desde el sistema con la app cerrada): se pausa y la orden va al televisor.
        if (isPlaying && redirects.redirect(PlaybackAction.LocalStarted)) player.pause()
        effects.onAudioSession(player.audioSessionId, isPlaying)
        queueSaver.playingChanged(isPlaying)
        listens.playing(isPlaying)
    }

    override fun onAudioSessionIdChanged(audioSessionId: Int) {
        effects.onAudioSession(audioSessionId, player.isPlaying)
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        recoveryJob?.cancel()
        cancelFlow()
        recoveries = 0
        autoRetries.reset()
        retryWhenOnline = false
        _state.update { it.copy(error = null) }
        _streamInfo.value = null
        loggedStream = false
        val id = mediaItem?.mediaId ?: return
        if (touchedId != id) PerfLog.begin(id, "transicion")
        touchedId = null
        val song = mediaItem.queuedSong ?: songs[id] ?: mediaItem.toSong().also { songs[id] = it }
        // «Escuchado recientemente» se actualiza al empezar; el historial espera a una escucha real.
        if (!restoring) scope.launch { runCatching { library.recordOpened(app.ondara.core.model.MusicItem.SongItem(song)) } }
        listens.start(song, player.duration, player.isPlaying)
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
                listens.durationKnown(player.duration)
            }
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        automatic.finish()
        mixJob?.cancel()
        transition.clear()
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        val song = songs[id] ?: item.toSong()
        if (player.currentPosition - lastRecoveryPosition >= 30_000L) recoveries = 0
        when (val decision = PlaybackErrors.decide(error, song.isLocal, song.isMusicVideo(), recoveries >= MAX_RECOVERIES)) {
            is PlaybackErrors.Decision.Fail -> fail(error, id, decision)
            PlaybackErrors.Decision.Refresh -> refreshSource(error, id)
        }
    }

    /** Pide otro enlace para la canción actual y la reanuda en la misma posición. */
    private fun refreshSource(error: PlaybackException, id: String) {
        lastRecoveryPosition = player.currentPosition
        recoveries++
        _state.update { it.copy(error = null, isBuffering = true) }
        val quality = factory.providerSelection(id)?.quality ?: factory.streamSelection(id)?.quality ?: factory.effectiveStreamQuality()
        recoveryJob = scope.launch {
            try {
                withContext(Dispatchers.IO) { factory.recover(id, quality) }
                PlaybackErrors.resumeAfterRefresh(player, error, id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (player.playerError === error) fail(error, id, PlaybackErrors.afterFailedRefresh(error, e))
            }
        }
    }

    private fun fail(error: PlaybackException, id: String, failure: PlaybackErrors.Decision.Fail) {
        if (failure.retryable && retryAutomatically(error, id)) return
        _state.update { it.copy(error = failure.message, isBuffering = false) }
        consecutiveFailures++
        val chosen = chosenItem != null && player.currentMediaItem == chosenItem
        if (PlaybackErrors.shouldAdvance(failure.action, consecutiveFailures, player.playWhenReady, chosen) && player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            player.prepare()
        }
    }

    /**
     * Un fallo pasajero (YouTube rechaza esa extracción, la red se corta un momento) se reintenta solo, desde cero y
     * tras una espera breve, mientras la interfaz muestra «Cargando…». Sin conexión se espera a que vuelva la red.
     * `false` si ya no quedan reintentos y hay que mostrar el error.
     */
    private fun retryAutomatically(error: PlaybackException, id: String): Boolean {
        if (!player.playWhenReady) return false
        if (factory.network.estimator.state.value.kind == NetworkClass.OFFLINE) {
            retryWhenOnline = true
            return false
        }
        val wait = autoRetries.next(player.currentPosition) ?: return false
        _state.update { it.copy(error = null, isBuffering = true) }
        recoveryJob = scope.launch {
            delay(wait)
            if (player.playerError === error && player.currentMediaItem?.mediaId == id) {
                factory.forget(id)
                player.prepare()
            }
        }
        return true
    }

    // ---- Internos ---------------------------------------------------------------------------

    private fun publish(queueChanged: Boolean) {
        _state.update { old ->
            val queue = if (queueChanged || old.queue.size != player.mediaItemCount) {
                queueSongs()
            } else {
                old.queue
            }
            old.copy(
                queue = queue,
                currentIndex = if (player.mediaItemCount == 0) -1 else player.currentMediaItemIndex,
                isPlaying = player.isPlaying,
                isBuffering = player.playWhenReady && (player.playbackState == Player.STATE_BUFFERING || recovering()),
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

    private fun prefetchNext() = preloader.update(player, settings.value, routes.cleanAudioRequested)

    private fun canExtendQueue(): Boolean {
        val current = player.currentMediaItem?.mediaId
        return allowsFlow(songs[current], settings.value.ondaraFlow, radio, player.repeatMode, exhaustedFlowSeed)
    }

    private fun cancelFlow() {
        flowJob?.cancel()
        flowJob = null
        pendingFlowSkip = null
    }

    override fun onRepeatModeChanged(repeatMode: Int) = refreshFlow()

    private fun refreshFlow() {
        if (canExtendQueue() && nearEnd()) extendWithFlow() else cancelFlow()
    }

    private fun nearEnd() = player.mediaItemCount - player.currentMediaItemIndex <= 2

    private fun extendWithFlow() {
        if (!canExtendQueue() || !nearEnd() || flowJob?.isActive == true) return
        val current = player.currentMediaItem ?: return
        val seed = current.queuedSong ?: songs[current.mediaId] ?: return
        flowJob = scope.launch {
            val additions = player.flowAdditions(seed, buildFlow, ::canExtendQueue) ?: return@launch
            if (additions.isEmpty()) exhaustedFlowSeed = seed.id
            else appendToQueue(additions)
            flowJob = null
            if (pendingFlowSkip != null && pendingFlowSkip == player.currentMediaItem?.mediaId) {
                pendingFlowSkip = null
                if (player.hasNextMediaItem()) advance()
            }
            _state.update { it.copy(canExtendQueue = canExtendQueue()) }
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
            val row = storage.localTracks.get(item.mediaId) ?: return@launch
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
        player.volume = if (routes.cleanAudioRequested) 1f else normalizationGain * incomingGain
    }

    private fun applySettings(s: UserSettings, routeChanged: Boolean = false) {
        val previous = appliedSettings
        appliedSettings = s
        if (previous?.ondaraFlow != s.ondaraFlow) refreshFlow()
        // El grafo se lee en el sink por búfer. Mover un fader no rearma el solapamiento.
        if (!routeChanged && previous != null && previous.soundMixer != s.soundMixer &&
            previous.copy(soundMixer = s.soundMixer) == s) {
            if (previous.soundMixer.enabled != s.soundMixer.enabled) applyOffload(s)
            return
        }
        _state.update { it.copy(canExtendQueue = canExtendQueue()) }
        val clean = routes.cleanAudioRequested
        if (!automaticEnabled()) automatic.finish()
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
        automatic.finish()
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
        val mode = if (!routes.cleanAudioRequested && !effects.chainEnabled.value && !s.soundMixer.enabled && s.audioLab.rate == 1f && s.audioLab.pitch == 1f && !s.skipSilence && s.crossfadeSeconds == 0) {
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

    private fun scheduleMix(force: Boolean = false) {
        val prefs = settings.value
        val p = player
        val nextIndex = p.nextMediaItemIndex
        val duration = p.duration
        val next = if (nextIndex == C.INDEX_UNSET) null else p.getMediaItemAt(nextIndex)
        val current = p.currentMediaItem
        val album = current?.mediaId?.let { songs[it]?.album?.id }
        val sameAlbum = album != null && next?.mediaId?.let { songs[it]?.album?.id } == album
        automatic.schedule()
        val available = !sameAlbum && next != null && manualMixReady(p, duration)
        val allowed = OverlapPolicy.allows(routes.cleanAudioRequested, p.repeatMode == Player.REPEAT_MODE_ONE,
            prefs.skipSilence, prefs.audioLab.rate, prefs.audioLab.pitch)
        val eligible = available && allowed && prefs.transitionStyle != "auto" && prefs.crossfadeSeconds > 0
        val pair = if (eligible) findMixPair(p, nextIndex) else null
        if (!transition.select(pair, force)) return
        mixJob?.cancel()
        if (pair == null) return
        val to = p.getMediaItemAt(nextIndex)
        val sources = factory.dataSourceFactory()
        mixJob = scope.launch {
            val pcm = withContext(mixWorker) {
                prepareManualOverlap(sources, to, pair.durationUs, prefs, coroutineContext[Job]!!)
            }
            pcm?.let { if (player.currentPosition * 1000 < it.cueUs) transition.publish(pair, it) }
        }
    }

    private fun prepareManualOverlap(
        sources: androidx.media3.datasource.DataSource.Factory, to: MediaItem, durationUs: Long, prefs: UserSettings, job: Job,
    ): PreparedMix? = try {
        prepareOverlap(sources, to, durationUs, prefs.crossfadeSeconds,
            equalPower = prefs.transitionStyle != "crossmix", job = job)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        Log.d("Ondara", "Ventana PCM no disponible para la transición")
        null
    }

    private fun manualMixReady(p: ExoPlayer, duration: Long) =
        preloader.allowSamples(settings.value) && duration >= 1_000 && p.playbackState in Player.STATE_BUFFERING..Player.STATE_READY

    private fun automaticEnabled(): Boolean =
        preloader.allowSamples(settings.value) && settings.value.crossfadeSeconds > 0 && settings.value.transitionStyle == "auto" &&
            !routes.cleanAudioRequested && routes.routeDecision.value?.mode?.allowsMixer != false

    private fun prepareAutomatic(outgoing: ExoPlayer, index: Int): AutomaticTransition.Incoming {
        val items = List(outgoing.mediaItemCount, outgoing::getMediaItemAt)
        val owner = OutputOwner(false)
        val next = factory.create(handleAudioFocus = true, transition = transition, ownsOutput = { owner.active })
        next.setMediaItems(items, index, 0)
        next.repeatMode = outgoing.repeatMode
        copyShuffle(outgoing, next, items.size)
        next.playbackParameters = outgoing.playbackParameters
        next.skipSilenceEnabled = outgoing.skipSilenceEnabled
        next.setAudioAttributes(outgoing.audioAttributes, false)
        next.volume = 0f
        next.preloadConfiguration = outgoing.preloadConfiguration
        next.trackSelectionParameters = outgoing.trackSelectionParameters
        next.prepare()
        return AutomaticTransition.Incoming(next) { owner.active = true; outputOwner = owner }
    }

    private fun promoteAutomatic(outgoing: ExoPlayer, candidate: AutomaticTransition.Incoming) {
        val next = candidate.player
        outgoing.setPauseAtEndOfMediaItems(true)
        outgoing.setAudioAttributes(outgoing.audioAttributes, false)
        outgoing.removeListener(this)
        outputOwner.active = false
        candidate.takeOutput()
        primary = next
        incomingGain = 0f
        next.setAudioAttributes(outgoing.audioAttributes, true)
        attach(next)
        applyOffload(settings.value)
        onPlayerReplaced?.invoke(next)
        onMediaItemTransition(next.currentMediaItem, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        publish(queueChanged = true)
        prefetchNext()
        next.play()
    }

    internal fun onPlaybackServiceCreated() = factory.setMixerServiceActive(true)

    internal fun onPlaybackServiceDestroyed() {
        factory.setMixerServiceActive(false)
        preloader.cancel()
        automatic.cancel()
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

    // Al final de la clase: el reproductor usa propiedades declaradas arriba. Sin esto la cola guardada solo volvía al
    // crear el reproductor, es decir, al pulsar reproducir: al abrir la app no se veía. Solo se crea si hay cola.
    init {
        scope.launch {
            if (primary == null && runCatching { storage.queue.hasSaved() }.getOrDefault(false)) player
        }
        // Con un televisor conectado la notificación, la pantalla de bloqueo y las teclas de volumen son de la TV
        // (decisión 172) aunque el teléfono no haya sonado: la sesión del sistema tiene que existir.
        remote.ifPresent { provider ->
            // Despachado (no inmediato): para entonces este singleton ya existe y Connect puede recibirlo.
            scope.launch(Dispatchers.Main) {
                provider.get().session.map { it != null }.distinctUntilChanged().collect { if (it) ensureService() }
            }
        }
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

/** Con un 50 % de enlaces rechazados, tres renovaciones seguidas fallan solo el 12 % de las veces (cada una ya reintenta). */
private const val MAX_RECOVERIES = 3
