package app.ondara.tv.connect

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import app.ondara.connect.ConnectIdentity
import app.ondara.connect.ConnectNsd
import app.ondara.connect.PairedDevice
import app.ondara.connect.PairedPhones
import app.ondara.connect.displayTrack
import app.ondara.connect.toSong
import app.ondara.core.connect.net.ConnectServer
import app.ondara.core.connect.net.ConnectServerHost
import app.ondara.core.connect.net.ConnectSession
import app.ondara.core.connect.net.PairingPrompt
import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.ErrorCode
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.connect.protocol.MediaKind
import app.ondara.core.connect.protocol.Volume
import app.ondara.core.data.ApplicationScope
import app.ondara.core.domain.PlayerController
import app.ondara.core.model.Album
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlayerState
import app.ondara.tv.TvPlayActions
import app.ondara.tv.player.TvVideoBackground
import app.ondara.tv.search.TvTextInbox
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Ondara Connect en el televisor: el servidor, el anuncio en la red, el código de emparejamiento y las órdenes del
 * teléfono aplicadas al mismo [PlayerController] que usa el mando (no hay otro reproductor).
 *
 * Vida: el servidor está abierto mientras la app está a la vista o suena música (la cola sigue en segundo plano y el
 * teléfono puede seguir mandando). Sin ninguna de las dos durante [IDLE_STOP_MS] se cierra y deja de anunciarse.
 * Coste en cajas de 2 GB: un hilo que acepta y, por teléfono conectado, uno que lee y otro que escribe; el estado se
 * agrupa (como mucho 4 por segundo) y la posición va 1 vez por segundo solo mientras hay alguien conectado y suena.
 */
@Singleton
class TvConnect @Inject constructor(
    @ApplicationContext private val context: Context,
    private val identity: ConnectIdentity,
    private val nsd: ConnectNsd,
    private val pairedPhones: PairedPhones,
    private val player: PlayerController,
    private val playActions: TvPlayActions,
    private val inbox: TvTextInbox,
    private val video: TvVideoBackground,
    @ApplicationScope private val scope: CoroutineScope,
) : ConnectServerHost {
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }
    private val server = ConnectServer(this)
    private val revision = AtomicLong(0)
    private val _prompt = MutableStateFlow<PairingPrompt?>(null)
    private val _connected = MutableStateFlow<Set<String>>(emptySet())
    private val _openPlayer = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    private val volume = MutableStateFlow<Volume?>(null)
    private val startStop = Mutex()
    private var bound = false

    @Volatile private var running = false
    private var stopJob: Job? = null
    private var publishJob: Job? = null

    /** Código en pantalla, o `null`. */
    val prompt: StateFlow<PairingPrompt?> = _prompt.asStateFlow()

    /** Teléfonos emparejados (Ajustes › Teléfonos conectados). */
    val phones: StateFlow<List<PairedDevice>> = pairedPhones.devices

    /** Ids de los teléfonos conectados ahora. */
    val connected: StateFlow<Set<String>> = _connected.asStateFlow()

    /** Una cola recibida del teléfono empezó: la raíz abre «Reproduciendo» (mismo contrato que [TvPlayActions.started]). */
    val openPlayer: SharedFlow<Long> = _openPlayer.asSharedFlow()

    override val tvId: String get() = identity.id

    override fun tvName(): String = identity.name("Ondara TV")

    /** Se llama al crear la actividad; idempotente. */
    fun bind() {
        if (bound) return
        bound = true
        scope.launch { pairedPhones.load() }
        val visible = MutableStateFlow(false)
        scope.launch(Dispatchers.Main) {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            lifecycle.currentStateFlow.collect { visible.value = it.isAtLeast(Lifecycle.State.STARTED) }
        }
        scope.launch(Dispatchers.Main) {
            combine(visible, player.state.map { it.current != null && it.isPlayingOrBuffering }.distinctUntilChanged()) { v, p -> v || p }
                .distinctUntilChanged()
                .collect { active -> if (active) activate() else scheduleStop() }
        }
    }

    fun cancelPairing() {
        scope.launch(Dispatchers.IO) { server.cancelPairing() }
    }

    /** Olvidar un teléfono: se borra su secreto y se corta su sesión. */
    suspend fun forget(id: String): Boolean {
        val ok = runCatching { pairedPhones.forget(id) }.isSuccess
        withContext(Dispatchers.IO) { server.disconnect(id) }
        return ok
    }

    /** Arranque y parada en serie: una parada a medias termina antes de volver a arrancar. */
    private suspend fun activate() {
        stopJob?.cancel()
        stopJob = null
        startStop.withLock {
            if (running) return
            val port = withContext(Dispatchers.IO) { runCatching { server.start() }.getOrNull() } ?: return
            running = true
            nsd.advertise(tvName(), tvId, port)
            publishJob = scope.launch {
                launch(Dispatchers.Main) { tick() }
                publishState()
            }
        }
    }

    private fun scheduleStop() {
        if (!running || stopJob != null) return
        stopJob = scope.launch(Dispatchers.Main) {
            delay(IDLE_STOP_MS)
            withContext(NonCancellable) {
                startStop.withLock {
                    if (!running) return@withLock
                    running = false
                    publishJob?.cancel()
                    publishJob = null
                    nsd.stopAdvertising()
                    withContext(Dispatchers.IO) { server.stop() }
                    _prompt.value = null
                    _connected.value = emptySet()
                }
            }
            stopJob = null
        }
    }

    // ---- ConnectServerHost (hilos del servidor) ----

    override fun pairingKey(phoneId: String): ByteArray? = runBlocking { pairedPhones.key(phoneId) }

    override fun savePairing(phoneId: String, name: String, key: ByteArray): Boolean =
        runBlocking { runCatching { pairedPhones.save(phoneId, name, key) }.isSuccess }

    override fun showPairing(prompt: PairingPrompt) {
        _prompt.value = prompt
    }

    override fun hidePairing(id: Long, paired: Boolean) {
        _prompt.update { if (it?.id == id) null else it }
    }

    override fun onAuthenticated(session: ConnectSession) {
        _connected.value = _connected.value + session.phoneId
        scope.launch(Dispatchers.Main) {
            readVolume()
            session.send(snapshot(player.state.value, video.playing.value, volume.value))
        }
    }

    override fun onClosed(session: ConnectSession) {
        _connected.value = server.authenticated.map { it.phoneId }.toSet()
    }

    override fun onCommand(session: ConnectSession, command: Command) {
        scope.launch(Dispatchers.Main) {
            val error = runCatching { apply(session, command) }.getOrElse { ErrorCode.UNAVAILABLE }
            session.ack(command.ref, error)
        }
    }

    // ---- Órdenes (hilo principal) ----

    private suspend fun apply(session: ConnectSession, command: Command): String? {
        val state = player.state.value
        return when (command) {
            is Command.Play, is Command.Pause, is Command.Next, is Command.Previous, is Command.SkipTo -> control(state, command)
            is Command.Seek -> seek(state, command.positionMs)
            is Command.SetVolume -> setVolume(command.level)
            is Command.PlayMedia -> playMedia(command)
            is Command.Transfer -> transfer(command)
            is Command.QueueAdd -> null.also { player.addToQueue(command.items.map { it.toSong() }) }
            is Command.QueueNext -> queueNext(command.items.map { it.toSong() })
            is Command.SearchText -> null.also {
                // Buscar se abre sola al llegar texto (TvSearchEntryViewModel) y no lo pierde si aún no estaba abierta.
                inbox.post(command.text.trim())
            }
            is Command.StateRequest -> null.also {
                readVolume()
                session.send(snapshot(state, video.playing.value, volume.value))
            }
        }
    }

    /** Transporte. `play`/`pause` no alternan: repetirlos no cambia nada. */
    private fun control(state: PlayerState, command: Command): String? {
        val hasTrack = state.current != null
        when (command) {
            is Command.Play -> if (hasTrack && !state.isPlayingOrBuffering) player.togglePlayPause()
            is Command.Pause -> if (state.isPlayingOrBuffering) player.togglePlayPause()
            is Command.Next -> if (hasTrack) player.next() else return ErrorCode.NOT_FOUND
            is Command.Previous -> if (hasTrack) player.previous() else return ErrorCode.NOT_FOUND
            is Command.SkipTo -> if (command.index in state.queue.indices) player.skipToIndex(command.index) else return ErrorCode.NOT_FOUND
            else -> return ErrorCode.UNSUPPORTED
        }
        return null
    }

    private fun seek(state: PlayerState, positionMs: Long): String? {
        if (state.current == null) return ErrorCode.NOT_FOUND
        val target = if (state.durationMs > 0) positionMs.coerceAtMost(state.durationMs) else positionMs
        player.seekTo(target)
        server.broadcast(Event.Position(target, state.durationMs.coerceIn(0, Limits.MAX_POSITION_MS), state.isPlayingOrBuffering))
        return null
    }

    private suspend fun playMedia(command: Command.PlayMedia): String? {
        val item = when (command.kind) {
            MediaKind.SONG, MediaKind.VIDEO -> {
                val track = command.track ?: app.ondara.core.connect.protocol.Track(command.id, "", video = command.kind == MediaKind.VIDEO)
                MusicItem.SongItem(track.toSong(command.id))
            }
            MediaKind.ALBUM -> MusicItem.AlbumItem(Album(command.id, command.track?.title.orEmpty()))
            MediaKind.PLAYLIST -> MusicItem.PlaylistItem(Playlist(command.id, command.track?.title.orEmpty()))
        }
        return if (playActions.play(item)) null else ErrorCode.NOT_FOUND
    }

    /** «Reproducir a continuación» desde el teléfono: las pistas, en su orden, justo después de la actual. */
    private fun queueNext(songs: List<app.ondara.core.model.Song>): String? {
        if (player.state.value.current == null) {
            player.play(songs)
        } else {
            // Cada una se inserta tras la actual: al revés quedan en su orden.
            songs.asReversed().forEach(player::playNext)
        }
        return null
    }

    private suspend fun transfer(command: Command.Transfer): String? {
        val requestedAt = SystemClock.uptimeMillis()
        val songs = command.items.map { it.toSong() }
        if (command.radio) {
            // Una radio pedida en el teléfono: la TV arma la suya con su propio reproductor, igual que allí.
            player.startRadio(songs.first())
            _openPlayer.tryEmit(requestedAt)
            return null
        }
        player.play(songs, command.index)
        if (command.positionMs > 0) player.seekTo(command.positionMs)
        _openPlayer.tryEmit(requestedAt)
        if (!command.playing) {
            // La cola tarda un momento en arrancar: se pausa en cuanto empieza a sonar.
            scope.launch(Dispatchers.Main) {
                withTimeoutOrNull(START_TIMEOUT_MS) { player.state.first { it.isPlayingOrBuffering } } ?: return@launch
                if (player.state.value.isPlayingOrBuffering) player.togglePlayPause()
            }
        }
        return null
    }

    private fun setVolume(level: Int): String? {
        val manager = audio ?: return ErrorCode.UNSUPPORTED
        if (manager.isVolumeFixed) return ErrorCode.UNSUPPORTED
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceIn(1, Limits.MAX_VOLUME)
        return runCatching {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, level.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
            readVolume()
            null
        }.getOrElse { ErrorCode.UNSUPPORTED }
    }

    private fun readVolume() {
        val manager = audio ?: return
        volume.value = runCatching {
            val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceIn(1, Limits.MAX_VOLUME)
            Volume(manager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, max), max, manager.isVolumeFixed)
        }.getOrNull()
    }

    // ---- Estado hacia los teléfonos ----

    /** Posición y volumen: una vez por segundo, solo con alguien conectado (hilo principal: lee el reproductor). */
    private suspend fun tick() {
        while (true) {
            delay(TICK_MS)
            if (_connected.value.isEmpty()) continue
            val before = volume.value
            readVolume()
            val state = player.state.value
            if (volume.value != before) server.broadcast(snapshot(state, video.playing.value, volume.value))
            if (state.current != null && state.isPlaying) {
                val duration = state.durationMs.coerceIn(0, Limits.MAX_POSITION_MS)
                server.broadcast(Event.Position(player.positionMs().coerceIn(0, Limits.MAX_POSITION_MS), duration, true))
            }
        }
    }

    /** Estado completo en cada cambio, agrupado: como mucho uno cada [STATE_MIN_GAP_MS]. */
    private suspend fun publishState() {
        combine(player.state, video.playing, _connected) { state, videoOn, phones -> if (phones.isEmpty()) null else Content(state, videoOn) }
            .distinctUntilChanged()
            .conflate()
            .collect { content ->
                if (content == null) return@collect
                val event = withContext(Dispatchers.Main) { snapshot(content.state, content.videoOn, volume.value) }
                server.broadcast(event)
                delay(STATE_MIN_GAP_MS)
            }
    }

    /** Lo que cambia el estado que ve el teléfono (la posición va aparte). */
    private data class Content(val state: PlayerState, val videoOn: Boolean)

    private fun snapshot(state: PlayerState, videoOn: Boolean, volume: Volume?, positionMs: Long = player.positionMs()): Event.State {
        val current = state.current
        val index = if (current == null) -1 else state.currentIndex.coerceIn(0, Limits.MAX_INDEX)
        val upcoming = if (current == null) emptyList() else state.queue.drop(state.currentIndex + 1).take(Limits.UPCOMING_ITEMS)
        return Event.State(
            rev = revision.incrementAndGet(),
            track = current?.displayTrack(),
            index = index,
            queueSize = state.queue.size.coerceAtMost(Limits.MAX_INDEX + 1),
            playing = state.isPlaying,
            buffering = state.isBuffering,
            positionMs = positionMs.coerceIn(0, Limits.MAX_POSITION_MS),
            durationMs = state.durationMs.coerceIn(0, Limits.MAX_POSITION_MS),
            canNext = state.canSkipNext,
            canPrevious = current != null,
            upcoming = upcoming.map { it.displayTrack() },
            lyrics = current?.canShowLyrics == true,
            videoOn = videoOn,
            volume = volume,
        )
    }

    private companion object {
        const val IDLE_STOP_MS = 60_000L
        const val TICK_MS = 1_000L
        const val STATE_MIN_GAP_MS = 250L
        const val START_TIMEOUT_MS = 15_000L
    }
}
