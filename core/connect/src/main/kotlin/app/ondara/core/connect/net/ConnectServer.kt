package app.ondara.core.connect.net

import app.ondara.core.connect.crypto.ConnectAuth
import app.ondara.core.connect.crypto.Kdf
import app.ondara.core.connect.crypto.SessionCipher
import app.ondara.core.connect.crypto.Spake2
import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.ConnectJson
import app.ondara.core.connect.protocol.Decoded
import app.ondara.core.connect.protocol.ErrorCode
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Handshake
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.connect.protocol.PairingGuard
import app.ondara.core.connect.protocol.Protocol
import app.ondara.core.connect.protocol.b64
import app.ondara.core.connect.protocol.cleanDeviceName
import app.ondara.core.connect.protocol.unb64
import app.ondara.core.connect.ws.WsAssembler
import app.ondara.core.connect.ws.WsClose
import app.ondara.core.connect.ws.WsConnection
import app.ondara.core.connect.ws.WsHandshake
import app.ondara.core.connect.ws.WsMessage
import app.ondara.core.connect.ws.WsProtocolException
import java.io.BufferedInputStream
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Código en pantalla. [code] solo se dibuja: nunca se registra ni se guarda. */
class PairingPrompt(val id: Long, val deviceName: String, val code: String, val expiresAtMs: Long)

/** Lo que el servidor necesita del televisor. Se llama desde los hilos de las conexiones. */
interface ConnectServerHost {
    val tvId: String
    fun tvName(): String

    /** Secreto del teléfono emparejado [phoneId], o `null`. */
    fun pairingKey(phoneId: String): ByteArray?

    /** `false` si no se pudo guardar (entonces no se confirma el emparejamiento). */
    fun savePairing(phoneId: String, name: String, key: ByteArray): Boolean

    fun showPairing(prompt: PairingPrompt)

    /** Se quita el código [id] de la pantalla; [paired] si terminó bien. */
    fun hidePairing(id: Long, paired: Boolean)

    fun onAuthenticated(session: ConnectSession)

    /** Orden ya validada. El host responde con [ConnectSession.ack] cuando la haya aplicado. */
    fun onCommand(session: ConnectSession, command: Command)

    fun onClosed(session: ConnectSession) = Unit
}

/** Un teléfono autenticado. Enviar es seguro desde cualquier hilo. */
class ConnectSession internal constructor(
    val phoneId: String,
    val name: String,
    private val ws: WsConnection,
    private val cipher: SessionCipher,
) {
    val isOpen: Boolean get() = ws.isOpen

    fun send(event: Event): Boolean = ws.sendBinary { cipher.seal(ConnectJson.encode(event).toByteArray(Charsets.UTF_8)) }

    fun ack(ref: Int, error: String? = null) = send(Event.Ack(ref, error == null, error))

    fun close() = ws.close(WsClose.NORMAL)
}

/**
 * Servidor de Ondara Connect en el televisor: WebSocket sobre TCP en la red local.
 *
 * - Solo acepta direcciones de red local (privadas, enlace local o bucle); el resto se cierra sin responder.
 * - Como mucho [MAX_CONNECTIONS] conexiones y [MAX_SESSIONS] teléfonos autenticados a la vez.
 * - Antes de autenticar: tramas de ≤ 4 KiB, [PRE_AUTH_MS] para autenticar (más el tiempo del código en pantalla) y
 *   cualquier error cierra la conexión. Sin emparejar solo se puede pedir el emparejamiento.
 * - Un solo emparejamiento a la vez; cada intento que no termina bien cuenta en [PairingGuard].
 */
class ConnectServer(
    private val host: ConnectServerHost,
    private val preferredPort: Int = Protocol.DEFAULT_PORT,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pingIntervalMs: Int = DEFAULT_PING_MS,
    private val pairingWindowMs: Long = PAIRING_WINDOW_MS,
    private val bindAddress: InetAddress? = null,
    private val allowRemote: (InetAddress) -> Boolean = ::isLocalNetwork,
) {
    private val random = SecureRandom()
    private val guard = PairingGuard(clock)
    private val connections = AtomicInteger(0)
    private val sessions = CopyOnWriteArrayList<ConnectSession>()
    private val promptIds = AtomicInteger(0)
    private var timers: ScheduledExecutorService? = null
    private var socket: ServerSocket? = null
    private val pairingLock = Any()
    private var activePairing: Connection? = null

    val port: Int get() = socket?.localPort ?: -1
    val authenticated: List<ConnectSession> get() = sessions.filter { it.isOpen }

    /** Abre el puerto preferido (o uno libre si está ocupado) y empieza a aceptar. Devuelve el puerto. */
    @Synchronized
    fun start(): Int {
        socket?.let { return it.localPort }
        val server = try {
            ServerSocket(preferredPort, BACKLOG, bindAddress)
        } catch (_: BindException) {
            ServerSocket(0, BACKLOG, bindAddress)
        }
        socket = server
        timers = Executors.newSingleThreadScheduledExecutor { Thread(it, "ondara-connect-timers").apply { isDaemon = true } }
        Thread({ acceptLoop(server) }, "ondara-connect-accept").apply { isDaemon = true }.start()
        return server.localPort
    }

    @Synchronized
    fun stop() {
        runCatching { socket?.close() }
        socket = null
        cancelPairing()
        sessions.forEach { it.close() }
        sessions.clear()
        timers?.shutdownNow()
        timers = null
    }

    fun broadcast(event: Event) {
        sessions.forEach { if (it.isOpen) it.send(event) }
    }

    /** Desde la TV (Atrás en el código): cuenta como intento fallido. */
    fun cancelPairing() {
        val connection = synchronized(pairingLock) { activePairing } ?: return
        connection.failPairing(ErrorCode.CANCELLED)
    }

    /** Al olvidar un teléfono en Ajustes: se corta su sesión al momento. */
    fun disconnect(phoneId: String) {
        sessions.filter { it.phoneId == phoneId }.forEach { it.close() }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: IOException) {
                break
            }
            if (!allowRemote(client.inetAddress)) {
                runCatching { client.close() }
                continue
            }
            if (connections.incrementAndGet() > MAX_CONNECTIONS) {
                connections.decrementAndGet()
                runCatching { client.close() }
                continue
            }
            Thread({
                try {
                    Connection(client).serve()
                } finally {
                    connections.decrementAndGet()
                }
            }, "ondara-connect-conn").apply { isDaemon = true }.start()
        }
    }

    private inner class Connection(private val socket: Socket) {
        private lateinit var ws: WsConnection
        private val tvNonce = Kdf.random(Limits.NONCE_BYTES, random)
        private var phoneId: String? = null
        private var phoneName = ""

        @Volatile private var stage = Stage.AWAIT_AUTH

        @Volatile private var prompt: PairingPrompt? = null
        private var spake: Spake2.Result? = null
        private var session: ConnectSession? = null
        private var cipher: SessionCipher? = null
        private var rejected = 0

        fun serve() {
            val input = BufferedInputStream(socket.getInputStream())
            try {
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                socket.tcpNoDelay = true
                val request = WsHandshake.parseRequest(WsHandshake.readHead(input))
                val key = WsHandshake.validate(request)
                socket.getOutputStream().apply {
                    write(WsHandshake.response(key))
                    flush()
                }
            } catch (_: IOException) {
                runCatching {
                    socket.getOutputStream().write(WsHandshake.rejection("400 Bad Request"))
                    socket.close()
                }
                return
            }
            ws = WsConnection(socket, isServer = true, pingIntervalMs = pingIntervalMs, input = input)
            ws.maxFrame = Limits.HANDSHAKE_BYTES
            ws.maxMessage = Limits.HANDSHAKE_BYTES
            ws.sendText(ConnectJson.encode(Handshake.Hello(Protocol.VERSION, Protocol.MIN_VERSION, host.tvId, cleanDeviceName(host.tvName(), DEFAULT_TV), tvNonce.b64())))
            scheduleAuthDeadline()
            try {
                ws.run(::onMessage)
            } finally {
                if (prompt != null) failPairing(null)
                session?.let {
                    sessions.remove(it)
                    host.onClosed(it)
                }
            }
        }

        /** Sin autenticar (ni código en pantalla) en [PRE_AUTH_MS] → se cierra. */
        private fun scheduleAuthDeadline() {
            timers?.schedule({ if (stage != Stage.AUTHENTICATED && prompt == null) ws.close(WsClose.POLICY) }, PRE_AUTH_MS, TimeUnit.MILLISECONDS)
        }

        @Synchronized
        private fun onMessage(message: WsMessage) {
            when {
                stage == Stage.AUTHENTICATED && message is WsMessage.Binary -> onCommand(message.bytes)
                stage != Stage.AUTHENTICATED && message is WsMessage.Text -> onHandshake(message.text)
                else -> refuse(ErrorCode.BAD_MESSAGE)
            }
        }

        private fun onHandshake(text: String) {
            val message = when (val decoded = ConnectJson.decodeHandshake(text)) {
                is Decoded.Rejected -> return refuse(decoded.code)
                is Decoded.Ok -> decoded.value
            }
            when {
                message is Handshake.Auth && stage == Stage.AWAIT_AUTH -> authenticate(message)
                message is Handshake.PairRequest && stage == Stage.AWAIT_AUTH && prompt == null -> startPairing(message)
                message is Handshake.PairSpake && stage == Stage.PAIR_SHOWN -> spake(message)
                message is Handshake.PairConfirm && stage == Stage.PAIR_REPLIED -> confirm(message)
                message is Handshake.PairCancel && prompt != null -> failPairing(ErrorCode.CANCELLED)
                prompt != null -> failPairing(ErrorCode.BAD_MESSAGE)
                else -> refuse(ErrorCode.BAD_MESSAGE)
            }
        }

        private fun authenticate(message: Handshake.Auth) {
            if (message.v < Protocol.MIN_VERSION) return refuse(ErrorCode.VERSION)
            val key = host.pairingKey(message.id) ?: return refuse(ErrorCode.UNPAIRED)
            val phoneNonce = message.nonce.unb64()
            val expected = ConnectAuth.phoneProof(key, host.tvId, message.id, tvNonce, phoneNonce)
            if (!Kdf.equal(expected, message.proof.unb64())) return refuse(ErrorCode.BAD_AUTH)
            if (sessions.count { it.isOpen } >= MAX_SESSIONS) return refuse(ErrorCode.FULL)
            // Una sesión por teléfono: la anterior (p. ej. tras un cambio de red) se cierra.
            sessions.filter { it.phoneId == message.id }.forEach { it.close() }
            ws.sendText(ConnectJson.encode(Handshake.AuthOk(ConnectAuth.tvProof(key, host.tvId, message.id, tvNonce, phoneNonce).b64())))
            val channel = ConnectAuth.sessionKeys(key, tvNonce, phoneNonce).forTv()
            cipher = channel
            stage = Stage.AUTHENTICATED
            ws.maxFrame = Limits.SESSION_BYTES + SessionCipher.OVERHEAD
            ws.maxMessage = Limits.SESSION_BYTES + SessionCipher.OVERHEAD
            val created = ConnectSession(message.id, cleanDeviceName(message.name, DEFAULT_PHONE), ws, channel)
            session = created
            sessions += created
            host.onAuthenticated(created)
        }

        private fun startPairing(message: Handshake.PairRequest) {
            if (message.v < Protocol.MIN_VERSION) return refuse(ErrorCode.VERSION)
            val wait = guard.retryAfterMs()
            if (wait > 0) return refuse(ErrorCode.LOCKED, wait)
            val code = (random.nextInt(CODE_SPACE)).toString().padStart(Spake2.CODE_LENGTH, '0')
            val created = PairingPrompt(promptIds.incrementAndGet().toLong(), cleanDeviceName(message.name, DEFAULT_PHONE), code, clock() + pairingWindowMs)
            synchronized(pairingLock) {
                if (activePairing != null) return refuse(ErrorCode.BUSY)
                activePairing = this
            }
            phoneId = message.id
            phoneName = created.deviceName
            prompt = created
            stage = Stage.PAIR_SHOWN
            host.showPairing(created)
            ws.sendText(ConnectJson.encode(Handshake.PairShown(pairingWindowMs)))
            timers?.schedule({ if (prompt === created) failPairing(ErrorCode.EXPIRED) }, pairingWindowMs, TimeUnit.MILLISECONDS)
        }

        private fun spake(message: Handshake.PairSpake) {
            val shown = prompt ?: return
            val exchange = Spake2.tv(shown.code, phoneId!!, host.tvId, random)
            val result = exchange.finish(message.msg.unb64()) ?: return failPairing(ErrorCode.INVALID)
            spake = result
            stage = Stage.PAIR_REPLIED
            ws.sendText(ConnectJson.encode(Handshake.PairSpakeReply(exchange.message.b64(), result.ownConfirmation.b64())))
        }

        private fun confirm(message: Handshake.PairConfirm) {
            val result = spake ?: return
            if (!result.verifyPeer(message.confirm.unb64())) return failPairing(ErrorCode.BAD_CODE)
            if (!host.savePairing(phoneId!!, phoneName, result.pairingKey)) return failPairing(ErrorCode.UNAVAILABLE)
            guard.success()
            endPairing(paired = true)
            stage = Stage.AWAIT_AUTH
            scheduleAuthDeadline()
            ws.sendText(ConnectJson.encode(Handshake.PairOk))
        }

        /** Intento fallido: cuenta, quita el código, avisa (si [code]) y cierra. */
        @Synchronized
        fun failPairing(code: String?) {
            if (prompt == null) return
            guard.failure()
            endPairing(paired = false)
            if (code != null) refuse(code) else ws.closeAfterSending(WsClose.NORMAL)
        }

        private fun endPairing(paired: Boolean) {
            val shown = prompt ?: return
            prompt = null
            spake = null
            synchronized(pairingLock) { if (activePairing === this) activePairing = null }
            host.hidePairing(shown.id, paired)
        }

        private fun onCommand(bytes: ByteArray) {
            val plain = cipher?.open(bytes) ?: throw WsProtocolException(WsClose.POLICY, "Mensaje alterado o repetido")
            val text = WsAssembler.strictUtf8(plain)
            when (val decoded = ConnectJson.decodeCommand(text)) {
                is Decoded.Ok -> host.onCommand(session!!, decoded.value)
                is Decoded.Rejected -> {
                    session?.send(Event.Error(decoded.code))
                    if (++rejected > MAX_REJECTED) ws.close(WsClose.POLICY)
                }
            }
        }

        /** Antes de autenticar, cualquier rechazo cierra la conexión. */
        private fun refuse(code: String, retryAfterMs: Long? = null) {
            if (stage == Stage.AUTHENTICATED) {
                session?.send(Event.Error(code))
                if (++rejected > MAX_REJECTED) ws.close(WsClose.POLICY)
                return
            }
            ws.sendText(ConnectJson.encode(Handshake.Error(code, retryAfterMs)))
            ws.closeAfterSending(WsClose.POLICY)
        }
    }

    private enum class Stage { AWAIT_AUTH, PAIR_SHOWN, PAIR_REPLIED, AUTHENTICATED }

    companion object {
        const val MAX_CONNECTIONS = 8
        const val MAX_SESSIONS = 4
        const val HANDSHAKE_TIMEOUT_MS = 10_000
        const val PRE_AUTH_MS = 30_000L
        const val PAIRING_WINDOW_MS = 120_000L
        const val DEFAULT_PING_MS = 15_000
        private const val MAX_REJECTED = 20
        private const val BACKLOG = 8
        private const val CODE_SPACE = 1_000_000
        private const val DEFAULT_PHONE = "Teléfono"
        private const val DEFAULT_TV = "Televisor"

        /** Privadas IPv4, enlace local, bucle y ULA de IPv6 (fc00::/7). */
        fun isLocalNetwork(address: InetAddress): Boolean =
            address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress ||
                (address.address.size == 16 && (address.address[0].toInt() and 0xFE) == 0xFC) ||
                isIpv4MappedLocal(address)

        private fun isIpv4MappedLocal(address: InetAddress): Boolean {
            val bytes = address.address
            if (bytes.size != 16 || (0 until 10).any { bytes[it].toInt() != 0 } || bytes[10] != 0xFF.toByte() || bytes[11] != 0xFF.toByte()) return false
            return runCatching { isLocalNetwork(InetAddress.getByAddress(bytes.copyOfRange(12, 16))) }.getOrDefault(false)
        }
    }
}
