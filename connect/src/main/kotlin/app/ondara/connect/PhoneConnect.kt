package app.ondara.connect

import app.ondara.core.connect.net.ClientClose
import app.ondara.core.connect.net.ConnectClient
import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.ErrorCode
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.connect.protocol.Track
import app.ondara.core.data.ApplicationScope
import app.ondara.connect.RemoteDisplay.frozen
import app.ondara.connect.RemoteDisplay.withPlaying
import app.ondara.core.domain.PlaybackRedirectSlot
import app.ondara.core.domain.RemoteSession
import app.ondara.core.domain.PlayerController
import app.ondara.core.model.Song
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Televisor que el teléfono puede elegir. [paired]: ya hay secreto guardado (no hace falta código). */
data class TvDevice(val id: String, val name: String, val host: String, val port: Int, val paired: Boolean)

/** Estado de la conexión del teléfono con un televisor. */
sealed interface PhoneConnectState {
    data object Idle : PhoneConnectState

    /** [reconnecting]: la sesión se cortó por la red y se reintenta; la música sigue yendo al televisor. */
    data class Connecting(val tv: TvDevice, val reconnecting: Boolean = false) : PhoneConnectState

    /** La TV muestra el código: el teléfono lo pide. [wrongCode]: el anterior no era. */
    data class AwaitingCode(val tv: TvDevice, val expiresAtMs: Long, val sending: Boolean = false) : PhoneConnectState
    data class Connected(val tv: TvDevice) : PhoneConnectState

    /** Algo salió mal. [message] ya está en español para mostrarlo; [canPair] ofrece volver a emparejar. */
    data class Failed(val tv: TvDevice, val message: String, val canPair: Boolean = false, val lost: Boolean = false) : PhoneConnectState
}

/** Lo último que contó la TV. La posición se extrapola con [positionAtMs] (reloj `elapsedRealtime`). */
data class RemoteTv(val state: Event.State, val positionMs: Long, val positionAtMs: Long) {
    fun positionNow(nowMs: Long): Long =
        if (state.playing) (positionMs + (nowMs - positionAtMs)).coerceIn(0, state.durationMs.coerceAtLeast(positionMs)) else positionMs
}

/**
 * El teléfono como mando de Ondara TV (como Spotify Connect). Una sola conexión a la vez; mientras no se use, no hay
 * sockets, búsquedas ni hilos: el teléfono funciona exactamente igual que sin esta función.
 *
 * Elegir un televisor **transfiere** (decisión 164): al autenticarse se pasa la cola del teléfono y el teléfono se
 * pausa cuando la TV confirma. Mientras dura la sesión, toda reproducción pedida en el teléfono va al televisor por
 * [ConnectRedirector], instalado en el [PlaybackRedirectSlot] que consulta el reproductor (decisión 163).
 *
 * Seguridad: solo salen órdenes y datos públicos (ids de YouTube Music, títulos, posiciones). Las canciones locales o de
 * servidores propios no se transfieren: su id no es público y su portada podría llevar un token.
 */
@Singleton
class PhoneConnect @Inject constructor(
    private val identity: ConnectIdentity,
    private val nsd: ConnectNsd,
    private val pairedTvs: PairedTvs,
    private val player: PlayerController,
    redirects: PlaybackRedirectSlot,
    private val last: LastActiveTv,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<PhoneConnectState>(PhoneConnectState.Idle)
    private val _remote = MutableStateFlow<RemoteTv?>(null)

    /** Lo que ve la interfaz: lo último de la TV, que se conserva quieto durante una reconexión. */
    private val _shown = MutableStateFlow<RemoteTv?>(null)
    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    private val refs = AtomicInteger(0)
    private val pendingTransfers = mutableSetOf<Int>()

    @Volatile private var client: ConnectClient? = null

    @Volatile private var job: Job? = null

    @Volatile private var reconnecting = false

    /** Reconexión al abrir la app ([resume]): conectado pero invisible hasta saber si la TV está sonando. */
    @Volatile private var probe: CompletableDeferred<Resume>? = null
    private val discoveryHolds = AtomicInteger(0)
    private val transferOnConnect = TransferOnConnect()

    val state: StateFlow<PhoneConnectState> = _state.asStateFlow()
    val remote: StateFlow<RemoteTv?> = _remote.asStateFlow()

    /** Lo que suena en el televisor mientras la música va allí; `null` si suena en el teléfono. */
    val nowPlaying: StateFlow<TvNowPlaying?> = combine(_state, _remote, TvNowPlaying::of)
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** Lo que suena en la TV para el reproductor de siempre del teléfono ([ConnectRemotePlayback]). */
    val remoteSession: StateFlow<RemoteSession?> = combine(_state, _shown, RemoteDisplay::sessionOf)
        .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        redirects.current = ConnectRedirector(
            session = { _state.value },
            remote = { _remote.value?.state },
            remotePositionMs = { _remote.value?.positionNow(now()) ?: 0 },
            tvVersion = { client?.tvVersion ?: 0 },
            send = ::sendRedirected,
            notify = { _notices.tryEmit(it) },
        )
    }

    /** Avisos breves para el usuario (en español). */
    val notices: SharedFlow<String> = _notices.asSharedFlow()
    val searching: StateFlow<Boolean> get() = nsd.searching
    val pairedDevices = pairedTvs.devices

    /** Televisores encontrados, marcando los emparejados. */
    val found get() = nsd.found

    fun startDiscovery() = acquireDiscovery()

    fun stopDiscovery() = releaseDiscovery()

    /** La búsqueda la comparten el selector y [ConnectAutoResume]: sigue mientras alguno la use. */
    fun acquireDiscovery() {
        scope.launch { pairedTvs.load() }
        discoveryHolds.incrementAndGet()
        nsd.startDiscovery()
    }

    fun releaseDiscovery() {
        if (discoveryHolds.updateAndGet { (it - 1).coerceAtLeast(0) } == 0) nsd.stopDiscovery()
    }

    fun device(tv: FoundTv): TvDevice = TvDevice(tv.id, tv.name, tv.host, tv.port, pairedTvs.devices.value.any { it.id == tv.id })

    /** Conecta (o empareja si no hay secreto). Corta la conexión anterior si la había. */
    fun connect(tv: TvDevice, forcePairing: Boolean = false) {
        disconnect(silent = true)
        transferOnConnect.arm()
        _state.value = PhoneConnectState.Connecting(tv)
        job = scope.launch(Dispatchers.IO) {
            val key = if (forcePairing) null else pairedTvs.key(tv.id)
            run(tv, key)
        }
    }

    fun submitCode(code: String) {
        val current = _state.value as? PhoneConnectState.AwaitingCode ?: return
        val sent = client?.submitCode(code) == true
        if (sent) _state.value = current.copy(sending = true)
    }

    fun cancel() {
        client?.cancelPairing()
        disconnect()
    }

    /**
     * Cierra la sesión. La TV sigue sonando (como Spotify al soltar un altavoz) y el teléfono queda con su cola
     * local en pausa: desde aquí todo vuelve a sonar en el teléfono.
     */
    fun disconnect(silent: Boolean = false) {
        // Soltar la TV a propósito: al volver a la app no se recupera sola (decisión 178).
        if (!silent) last.clear()
        probe?.complete(Resume.CANCELLED)
        probe = null
        reconnecting = false
        transferOnConnect.disarm()
        val previous = client
        client = null
        previous?.close()
        job?.cancel()
        job = null
        _remote.value = null
        _shown.value = null
        synchronized(pendingTransfers) { pendingTransfers.clear() }
        if (!silent) _state.value = PhoneConnectState.Idle
    }

    fun dismissFailure() {
        if (_state.value is PhoneConnectState.Failed) _state.value = PhoneConnectState.Idle
    }

    /** Olvida un televisor en este teléfono (la TV lo olvida desde sus Ajustes). */
    fun forget(tvId: String) {
        if (last.id == tvId) last.clear()
        scope.launch {
            val connectedTo = (_state.value as? PhoneConnectState.Connected)?.tv?.id
            if (connectedTo == tvId) disconnect()
            runCatching { pairedTvs.forget(tvId) }
        }
    }

    fun send(command: (ref: Int) -> Command): Boolean {
        val ref = refs.incrementAndGet() and Int.MAX_VALUE
        return client?.send(command(ref)) == true
    }

    fun play() = send { Command.Play(it) }
    fun pause() = send { Command.Pause(it) }
    fun next() = send { Command.Next(it) }
    fun previous() = send { Command.Previous(it) }
    fun skipTo(index: Int) = send { Command.SkipTo(it, index.coerceIn(0, Limits.MAX_INDEX)) }
    fun volume(level: Int) = send { Command.SetVolume(it, level.coerceIn(0, Limits.MAX_VOLUME)) }

    /**
     * Volumen de la TV desde las teclas del teléfono, la barra del sistema o el deslizador: se ajusta a su máximo y se
     * refleja al momento (la TV lo confirma con su siguiente `state`). Con volumen fijo no hace nada.
     */
    fun setTvVolume(level: Int) {
        val current = _remote.value?.state?.volume ?: return
        val target = RemoteDisplay.volumeTarget(current, level) ?: return
        if (!volume(target)) return
        _remote.update { it?.copy(state = it.state.copy(volume = current.copy(level = target))) }
        _shown.value = _remote.value
    }

    fun seek(positionMs: Long) {
        if (send { Command.Seek(it, positionMs.coerceIn(0, Limits.MAX_POSITION_MS)) }) {
            _remote.update { it?.copy(positionMs = positionMs, positionAtMs = now()) }
            _shown.value = _remote.value
        }
    }

    /** Posición de lo que ve la interfaz (extrapolada mientras la TV suena; quieta al reconectar). */
    fun shownPositionMs(): Long = _shown.value?.positionNow(now()) ?: 0

    /** Fila [queueIndex] de la cola que ve la interfaz (0 = la actual) → índice absoluto en la cola de la TV. */
    fun skipToShown(queueIndex: Int) {
        val index = _remote.value?.state?.index?.takeIf { it >= 0 } ?: return
        if (queueIndex >= 0) skipTo(index + queueIndex)
    }

    /**
     * «Escuchar en este teléfono» (decisión 173): la cola de la TV (la actual y lo que viene, solo ids públicos) pasa
     * al teléfono en la misma posición, sonando o en pausa como allí; la TV se pausa y la sesión se cierra.
     * Hilo principal (toca el reproductor).
     */
    fun takeBack() {
        val shown = _remote.value ?: _shown.value
        val plan = TakeBack.of(shown?.state, shown?.positionNow(now()) ?: 0)
        val tvName = _state.value.targetTv?.name
        pause()
        // Primero se cierra la sesión: si no, el reproductor mandaría la cola de vuelta a la TV.
        disconnect()
        when {
            plan != null -> {
                player.play(plan.songs, plan.startIndex)
                if (plan.positionMs > 0) player.seekTo(plan.positionMs)
                if (!plan.playing) player.pauseHere()
            }
            shown?.state?.track != null && tvName != null ->
                _notices.tryEmit("Lo que suena en $tvName es de un servidor propio: no se puede seguir en el teléfono.")
        }
    }

    /**
     * Vuelve a conectar con [tv] al abrir la app **sin transferir** (decisión 178): si allí suena algo y el teléfono
     * está callado, se adopta; si no, se suelta sin que la interfaz cambie. Nunca empareja: sin secreto no lo intenta.
     */
    suspend fun resume(tv: TvDevice): Resume {
        val start = _state.value
        if (start !is PhoneConnectState.Idle && start !is PhoneConnectState.Failed) return Resume.CANCELLED
        val key = pairedTvs.key(tv.id) ?: return Resume.UNREACHABLE
        val outcome = CompletableDeferred<Resume>()
        withContext(Dispatchers.Main) {
            disconnect(silent = true)
            probe = outcome
            job = scope.launch(Dispatchers.IO) { run(tv.copy(paired = true), key, pair = false) }
        }
        val result = try {
            withTimeoutOrNull(PROBE_TIMEOUT_MS) { outcome.await() }
        } catch (cancelled: CancellationException) {
            // La app pasó a segundo plano a mitad: no se deja una conexión invisible abierta.
            scope.launch(Dispatchers.Main) { if (probe === outcome) disconnect(silent = true) }
            throw cancelled
        }
        return result ?: run {
            if (probe === outcome) withContext(Dispatchers.Main) { disconnect(silent = true) }
            Resume.UNREACHABLE
        }
    }

    /** Órdenes del reproductor del teléfono desviadas al televisor ([ConnectRedirector]). */
    private fun sendRedirected(command: Command): Boolean {
        val sent = send { command.withRef(it) }
        if (!sent) return false
        // Botones optimistas (decisión 177): se ve al momento; el siguiente `state` de la TV manda.
        val optimistic: ((RemoteTv) -> RemoteTv)? = when (command) {
            is Command.Seek -> { tv -> tv.copy(positionMs = command.positionMs, positionAtMs = now()) }
            is Command.Play -> { tv -> tv.withPlaying(true, now()) }
            is Command.Pause -> { tv -> tv.withPlaying(false, now()) }
            else -> null
        }
        optimistic?.let { change ->
            _remote.update { it?.let(change) }
            _shown.value = _remote.value
        }
        return true
    }

    /** Escribe en Buscar del televisor. `false` si el texto no es válido o no hay conexión. */
    fun searchOnTv(text: String): Boolean {
        val clean = text.filterNot { it.isISOControl() }.trim().take(Limits.SEARCH_CHARS)
        if (clean.isEmpty()) return false
        return send { Command.SearchText(it, clean) }
    }

    /**
     * «Reproducir en el televisor»: manda la cola del teléfono (hasta 100 pistas alrededor de la actual) con la posición;
     * si la TV la acepta, el teléfono se pausa. Lo local o de servidores propios se queda fuera. Es lo mismo que pasa
     * solo al elegir el televisor; queda como reintento en el mando cuando en la TV no suena nada.
     */
    fun transferQueue(): Boolean {
        val playback = player.state.value
        val transfer = transferOf(playback.queue, playback.currentIndex, player.positionMs()) ?: run {
            _notices.tryEmit("Nada de esta cola se puede reproducir en el televisor: son canciones del teléfono o de tus servidores.")
            return false
        }
        return sendTransfer(transfer)
    }

    /** Transferencia que, confirmada (o rechazada), deja el teléfono en pausa: la música es del televisor. */
    private fun sendTransfer(transfer: Command.Transfer): Boolean {
        val ref = refs.incrementAndGet() and Int.MAX_VALUE
        synchronized(pendingTransfers) { pendingTransfers += ref }
        val sent = client?.send(transfer.copy(ref = ref)) == true
        if (!sent) synchronized(pendingTransfers) { pendingTransfers -= ref }
        return sent
    }

    /**
     * Al elegir el televisor (no al reconectar): si el teléfono tiene cola, pasa a la TV tal cual (pista, posición,
     * sonando o en pausa); si no tiene nada, se adopta lo de la TV. Hilo principal (lee el reproductor).
     */
    private fun startSession(tv: TvDevice) {
        val playback = player.state.value
        when (val start = ConnectStart.of(playback.queue, playback.currentIndex, player.positionMs(), playback.isPlayingOrBuffering)) {
            is ConnectStart.Transfer -> if (!sendTransfer(start.command)) {
                _notices.tryEmit("No se pudo pasar la música a ${tv.name}.")
                player.pauseHere()
            }
            is ConnectStart.AdoptLocalOnly -> {
                _notices.tryEmit(start.notice)
                player.pauseHere()
            }
            ConnectStart.Adopt -> player.pauseHere()
        }
    }

    private suspend fun run(tv: TvDevice, key: ByteArray?, pair: Boolean = true) {
        val listener = Listener(tv)
        val created = ConnectClient(identity.id, identity.name("Teléfono"), listener)
        listener.owner = created
        client = created
        created.connect(tv.host, tv.port, key, tv.id, pair = pair)
    }

    private inner class Listener(private val tv: TvDevice) : ConnectClient.Listener {
        /** Su cliente: si ya no es el actual (se eligió otro televisor), sus avisos se ignoran. */
        @Volatile var owner: ConnectClient? = null
        private val current get() = owner != null && client === owner

        override fun onPairingShown(tvId: String, tvName: String, expiresInMs: Long) {
            if (!current || probe != null) return
            _state.value = PhoneConnectState.AwaitingCode(tv.copy(name = tvName), now() + expiresInMs)
        }

        override fun onPaired(tvId: String, tvName: String, key: ByteArray) {
            scope.launch {
                runCatching { pairedTvs.save(tvId, tvName, key) }
                    .onFailure { _notices.tryEmit("No se pudo guardar el emparejamiento: habrá que repetirlo la próxima vez.") }
            }
        }

        override fun onAuthenticated(tvId: String, tvName: String) {
            if (!current || probe != null) return
            reconnecting = false
            val connected = tv.copy(name = tvName, paired = true)
            last.save(connected)
            _state.value = PhoneConnectState.Connected(connected)
            if (transferOnConnect.consume()) scope.launch(Dispatchers.Main) { startSession(connected) }
        }

        override fun onEvent(event: Event) {
            if (!current) return
            probe?.let { pending -> return decideProbe(pending, event) }
            when (event) {
                is Event.State -> _remote.value = RemoteTv(event, event.positionMs, now())
                is Event.Position -> _remote.update {
                    it?.copy(state = it.state.copy(playing = event.playing, durationMs = event.durationMs), positionMs = event.positionMs, positionAtMs = now())
                }
                is Event.Ack -> onAck(event)
                is Event.Error -> Unit
            }
            if (event is Event.State || event is Event.Position) _shown.value = _remote.value
        }

        /** Primer `state` tras [resume]: adoptar lo que suena en la TV o soltarla sin que se note. */
        private fun decideProbe(pending: CompletableDeferred<Resume>, event: Event) {
            if (event !is Event.State) return
            probe = null
            if (ResumePolicy.adopt(event, player.state.value.isPlayingOrBuffering)) {
                _remote.value = RemoteTv(event, event.positionMs, now())
                _shown.value = _remote.value
                last.save(tv)
                _state.value = PhoneConnectState.Connected(tv)
                pending.complete(Resume.ADOPTED)
            } else {
                pending.complete(Resume.NOT_PLAYING)
                scope.launch(Dispatchers.Main) {
                    if (client === owner) disconnect(silent = true)
                    // La TV responde pero no suena nada: el aviso del corte ya no vale, la música sigue aquí.
                    if ((_state.value as? PhoneConnectState.Failed)?.lost == true) _state.value = PhoneConnectState.Idle
                }
            }
        }

        private fun onAck(ack: Event.Ack) {
            val transfer = synchronized(pendingTransfers) { pendingTransfers.remove(ack.ref) }
            // Tras una transferencia el teléfono calla siempre: si la TV la rechazó, sigue con lo suyo y se avisa.
            if (transfer) scope.launch(Dispatchers.Main) { player.pauseHere() }
            when {
                transfer && ack.ok -> _notices.tryEmit("Sonando en ${tv.name}")
                !ack.ok -> _notices.tryEmit(ackMessage(ack.error))
            }
        }

        override fun onClosed(reason: ClientClose) {
            if (!current) return
            val wasConnected = _state.value is PhoneConnectState.Connected
            client = null
            val lastSeen = _remote.value
            _remote.value = null
            if (reason.code == ErrorCode.UNPAIRED || reason.code == ErrorCode.BAD_AUTH) {
                scope.launch { runCatching { pairedTvs.forget(tv.id) } }
            }
            // Una reconexión al abrir la app que no llegó a nada no cambia la interfaz.
            probe?.let { pending ->
                probe = null
                pending.complete(Resume.UNREACHABLE)
                return
            }
            // Un corte de red con la sesión abierta se reintenta una vez (cambio de Wi-Fi, TV que despierta).
            if (wasConnected && reason.code == ClientClose.NETWORK && !reconnecting) {
                reconnecting = true
                _shown.value = lastSeen?.frozen(now())
                _state.value = PhoneConnectState.Connecting(tv, reconnecting = true)
                job = scope.launch(Dispatchers.IO) {
                    delay(RECONNECT_DELAY_MS)
                    val key = pairedTvs.key(tv.id)
                    if (key == null) {
                        _shown.value = null
                        _state.value = PhoneConnectState.Failed(tv, closeMessage(reason, tv), canPair = true)
                    } else {
                        run(tv, key)
                    }
                }
                return
            }
            // Falló el reintento tras un corte: [ConnectAutoResume] seguirá probando mientras la app esté a la vista.
            val lost = reconnecting && reason.code == ClientClose.NETWORK
            reconnecting = false
            _shown.value = null
            _state.value = if (reason.code == ClientClose.CLOSED) {
                PhoneConnectState.Idle
            } else {
                PhoneConnectState.Failed(tv, closeMessage(reason, tv), canPair = reason.code in REPAIRABLE, lost = lost)
            }
        }
    }

    private fun ackMessage(error: String?) = when (error) {
        ErrorCode.UNSUPPORTED -> "El televisor no deja cambiar el volumen desde Ondara."
        ErrorCode.NOT_FOUND -> "El televisor no encontró ese contenido."
        ErrorCode.UNAVAILABLE -> "El televisor no pudo hacerlo ahora. Inténtalo de nuevo."
        ErrorCode.UNKNOWN_TYPE -> "Actualiza Ondara en el televisor para usar esta función."
        else -> "El televisor rechazó la orden."
    }

    private fun now(): Long = SystemClock.elapsedRealtime()

    companion object {
        private const val RECONNECT_DELAY_MS = 2_000L
        private const val PROBE_TIMEOUT_MS = 10_000L
        private val REPAIRABLE = setOf(ErrorCode.UNPAIRED, ErrorCode.BAD_AUTH, ErrorCode.BAD_CODE, ErrorCode.EXPIRED, ErrorCode.CANCELLED)

        /** Cola transferible: solo canciones con id público, centrada en la actual. `null` si no queda nada. */
        fun transferOf(queue: List<Song>, currentIndex: Int, positionMs: Long): Command.Transfer? {
            if (queue.isEmpty()) return null
            val current = currentIndex.coerceIn(0, queue.lastIndex)
            val start = (current - BEFORE_CURRENT).coerceAtLeast(0)
            val window = queue.subList(start, (start + Limits.TRANSFER_ITEMS).coerceAtMost(queue.size))
            val items = mutableListOf<Track>()
            var index = -1
            window.forEachIndexed { offset, song ->
                val track = song.publicTrack() ?: return@forEachIndexed
                if (start + offset == current) index = items.size
                if (index == -1 && start + offset > current) index = items.size
                items += track
            }
            if (items.isEmpty()) return null
            if (index == -1) index = items.lastIndex
            // La posición solo vale si la actual también viaja.
            val currentTravels = queue[current].publicTrack() != null
            return Command.Transfer(0, items, index, if (currentTravels) positionMs.coerceIn(0, Limits.MAX_POSITION_MS) else 0)
        }

        private const val BEFORE_CURRENT = 10

        fun closeMessage(reason: ClientClose, tv: TvDevice): String = when (reason.code) {
            ErrorCode.BAD_CODE -> "El código no coincide. Pide uno nuevo y escríbelo como aparece en ${tv.name}."
            ErrorCode.EXPIRED -> "El código caducó. Pide uno nuevo."
            ErrorCode.CANCELLED -> "Se canceló el emparejamiento en el televisor."
            ErrorCode.LOCKED -> "Demasiados intentos. Espera ${((reason.retryAfterMs ?: 0) / 1000).coerceAtLeast(1)} s y vuelve a intentarlo."
            ErrorCode.BUSY -> "${tv.name} está emparejando otro teléfono. Inténtalo en un momento."
            ErrorCode.UNPAIRED, ErrorCode.BAD_AUTH -> "${tv.name} ya no reconoce este teléfono. Vuelve a emparejarlo."
            ErrorCode.FULL -> "${tv.name} ya tiene el máximo de teléfonos conectados."
            ErrorCode.VERSION -> "Actualiza Ondara en el teléfono y en el televisor para conectarlos."
            ClientClose.WRONG_TV -> "En esa dirección ahora responde otro televisor. Vuelve a buscar."
            ClientClose.IMPOSTOR -> "El televisor no demostró ser ${tv.name}. Por seguridad se cortó la conexión."
            else -> "No se pudo conectar con ${tv.name}. Comprueba que esté encendido, con Ondara abierto y en la misma red Wi-Fi."
        }
    }
}
