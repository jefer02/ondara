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
import app.ondara.core.connect.protocol.Protocol
import app.ondara.core.connect.protocol.b64
import app.ondara.core.connect.protocol.unb64
import app.ondara.core.connect.ws.WsAssembler
import app.ondara.core.connect.ws.WsClose
import app.ondara.core.connect.ws.WsConnection
import app.ondara.core.connect.ws.WsHandshake
import app.ondara.core.connect.ws.WsMessage
import app.ondara.core.connect.ws.WsProtocolException
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.Base64

/** Por qué terminó una conexión del teléfono. [code] es un [ErrorCode] o uno de los locales de [ClientClose]. */
data class ClientClose(val code: String, val retryAfterMs: Long? = null) {
    companion object {
        const val NETWORK = "network"
        const val CLOSED = "closed"
        const val WRONG_TV = "wrong_tv"
        const val IMPOSTOR = "impostor"
    }
}

/**
 * Cliente de Ondara Connect (teléfono). [connect] bloquea el hilo que llama hasta que la conexión termina; los avisos
 * llegan a [Listener] desde ese hilo. [submitCode], [send] y [close] se pueden llamar desde cualquier otro.
 */
class ConnectClient(
    private val phoneId: String,
    private val phoneName: String,
    private val listener: Listener,
    private val pingIntervalMs: Int = ConnectServer.DEFAULT_PING_MS,
    private val connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
) {
    interface Listener {
        /** La TV enseña el código: hay que pedírselo al usuario y llamar a [submitCode]. */
        fun onPairingShown(tvId: String, tvName: String, expiresInMs: Long) = Unit

        /** Guardar el secreto. Llega antes de [onAuthenticated]. */
        fun onPaired(tvId: String, tvName: String, key: ByteArray)

        fun onAuthenticated(tvId: String, tvName: String)
        fun onEvent(event: Event)
        fun onClosed(reason: ClientClose)
    }

    private val random = SecureRandom()
    private val phoneNonce = Kdf.random(Limits.NONCE_BYTES, random)

    @Volatile private var ws: WsConnection? = null

    @Volatile private var cipher: SessionCipher? = null

    @Volatile private var hello: Handshake.Hello? = null
    private var key: ByteArray? = null
    private var exchange: Spake2? = null
    private var failure: ClientClose? = null

    @Volatile private var closedByUser = false

    val isAuthenticated: Boolean get() = cipher != null && ws?.isOpen == true

    /** Versión del protocolo que habla la TV (de su saludo), o 0 si aún no saludó. */
    val tvVersion: Int get() = hello?.v ?: 0

    /**
     * Conecta con la TV en [host]:[port]. Con [pairingKey] se autentica; sin él, pide emparejar si [pair].
     * [expectedTvId]: si la TV que responde es otra, se corta (p. ej. otra TV con la misma IP tras un DHCP).
     */
    fun connect(host: String, port: Int, pairingKey: ByteArray?, expectedTvId: String?, pair: Boolean) {
        key = pairingKey
        val socket = Socket()
        try {
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            socket.soTimeout = ConnectServer.HANDSHAKE_TIMEOUT_MS
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val wsKey = Base64.getEncoder().encodeToString(Kdf.random(16, random))
            socket.getOutputStream().apply {
                write(WsHandshake.clientRequest(host.let { if (':' in it) "[$it]" else it }, port, wsKey))
                flush()
            }
            WsHandshake.validateResponse(WsHandshake.readHead(input), wsKey)
            val connection = WsConnection(socket, isServer = false, pingIntervalMs = pingIntervalMs, input = input)
            connection.maxFrame = Limits.HANDSHAKE_BYTES
            connection.maxMessage = Limits.HANDSHAKE_BYTES
            ws = connection
            if (closedByUser) connection.close()
            connection.run { onMessage(it, expectedTvId, pair) }
        } catch (_: IOException) {
            runCatching { socket.close() }
            if (failure == null) failure = ClientClose(ClientClose.NETWORK)
        } finally {
            cipher = null
            listener.onClosed(if (closedByUser) ClientClose(ClientClose.CLOSED) else failure ?: ClientClose(ClientClose.NETWORK))
        }
    }

    /** Código que el usuario leyó en la TV. `false` si no hay emparejamiento en curso o el formato no vale. */
    fun submitCode(code: String): Boolean {
        val tv = hello ?: return false
        if (!Spake2.isValidCode(code) || exchange != null) return false
        val created = Spake2.phone(code, phoneId, tv.id, random)
        exchange = created
        return ws?.sendText(ConnectJson.encode(Handshake.PairSpake(created.message.b64()))) == true
    }

    fun cancelPairing() {
        ws?.sendText(ConnectJson.encode(Handshake.PairCancel))
    }

    /** Manda una orden cifrada. `false` si aún no hay sesión. */
    fun send(command: Command): Boolean {
        val channel = cipher ?: return false
        val connection = ws ?: return false
        return connection.sendBinary { channel.seal(ConnectJson.encode(command).toByteArray(Charsets.UTF_8)) }
    }

    fun close() {
        closedByUser = true
        ws?.closeAfterSending(WsClose.NORMAL)
    }

    private fun onMessage(message: WsMessage, expectedTvId: String?, pair: Boolean) {
        val channel = cipher
        if (channel != null) {
            if (message !is WsMessage.Binary) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Texto tras autenticar")
            val plain = channel.open(message.bytes) ?: throw WsProtocolException(WsClose.POLICY, "Mensaje alterado o repetido")
            when (val decoded = ConnectJson.decodeEvent(WsAssembler.strictUtf8(plain))) {
                is Decoded.Ok -> listener.onEvent(decoded.value)
                // Un evento que este teléfono no entiende (versión más nueva) se ignora.
                is Decoded.Rejected -> Unit
            }
            return
        }
        if (message !is WsMessage.Text) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Binario sin autenticar")
        val handshake = when (val decoded = ConnectJson.decodeHandshake(message.text)) {
            is Decoded.Ok -> decoded.value
            is Decoded.Rejected -> return fail(ClientClose(decoded.code))
        }
        when (handshake) {
            is Handshake.Hello -> onHello(handshake, expectedTvId, pair)
            is Handshake.PairShown -> hello?.let { listener.onPairingShown(it.id, it.name, handshake.expiresInMs) }
            is Handshake.PairSpakeReply -> onSpakeReply(handshake)
            Handshake.PairOk -> onPairOk()
            is Handshake.AuthOk -> onAuthOk(handshake)
            is Handshake.Error -> fail(ClientClose(handshake.code, handshake.retryAfterMs))
            else -> fail(ClientClose(ErrorCode.BAD_MESSAGE))
        }
    }

    private fun onHello(message: Handshake.Hello, expectedTvId: String?, pair: Boolean) {
        if (hello != null) return fail(ClientClose(ErrorCode.BAD_MESSAGE))
        if (message.min > Protocol.VERSION || message.v < Protocol.MIN_VERSION) return fail(ClientClose(ErrorCode.VERSION))
        if (expectedTvId != null && message.id != expectedTvId) return fail(ClientClose(ClientClose.WRONG_TV))
        hello = message
        val connection = ws ?: return
        when {
            key != null -> sendAuth()
            pair -> connection.sendText(ConnectJson.encode(Handshake.PairRequest(Protocol.VERSION, phoneId, phoneName)))
            else -> fail(ClientClose(ErrorCode.UNPAIRED))
        }
    }

    private fun sendAuth() {
        val tv = hello ?: return
        val secret = key ?: return
        val proof = ConnectAuth.phoneProof(secret, tv.id, phoneId, tv.nonce.unb64(), phoneNonce)
        ws?.sendText(ConnectJson.encode(Handshake.Auth(Protocol.VERSION, phoneId, phoneName, phoneNonce.b64(), proof.b64())))
    }

    private fun onSpakeReply(message: Handshake.PairSpakeReply) {
        val created = exchange ?: return fail(ClientClose(ErrorCode.BAD_MESSAGE))
        val result = created.finish(message.msg.unb64())
        if (result == null || !result.verifyPeer(message.confirm.unb64())) {
            // Código equivocado (o alguien en medio): no se manda la confirmación propia.
            ws?.sendText(ConnectJson.encode(Handshake.PairCancel))
            return fail(ClientClose(ErrorCode.BAD_CODE))
        }
        key = result.pairingKey
        ws?.sendText(ConnectJson.encode(Handshake.PairConfirm(result.ownConfirmation.b64())))
    }

    private fun onPairOk() {
        val tv = hello ?: return
        val secret = key ?: return fail(ClientClose(ErrorCode.BAD_MESSAGE))
        exchange = null
        listener.onPaired(tv.id, tv.name, secret)
        sendAuth()
    }

    private fun onAuthOk(message: Handshake.AuthOk) {
        val tv = hello ?: return
        val secret = key ?: return
        val expected = ConnectAuth.tvProof(secret, tv.id, phoneId, tv.nonce.unb64(), phoneNonce)
        if (!Kdf.equal(expected, message.proof.unb64())) return fail(ClientClose(ClientClose.IMPOSTOR))
        val connection = ws ?: return
        connection.maxFrame = Limits.SESSION_BYTES + SessionCipher.OVERHEAD
        connection.maxMessage = Limits.SESSION_BYTES + SessionCipher.OVERHEAD
        cipher = ConnectAuth.sessionKeys(secret, tv.nonce.unb64(), phoneNonce).forPhone()
        listener.onAuthenticated(tv.id, tv.name)
    }

    private fun fail(reason: ClientClose) {
        if (failure == null) failure = reason
        ws?.closeAfterSending(WsClose.NORMAL)
    }

    companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
    }
}
