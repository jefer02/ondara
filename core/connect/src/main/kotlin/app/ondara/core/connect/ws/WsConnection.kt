package app.ondara.core.connect.ws

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

/**
 * Una conexión WebSocket ya negociada. El hilo que llama a [run] lee; un hilo propio escribe desde una cola acotada:
 * si el otro lado deja de leer y la cola se llena, la conexión se cierra en vez de bloquear a quien envía.
 *
 * Latido: si no llega nada en [pingIntervalMs] se manda un ping; si tampoco llega nada en el siguiente intervalo, se
 * cierra. Una trama empezada debe terminar dentro del mismo plazo (nada de conexiones lentas a propósito).
 * Ritmo: como mucho [RATE_BURST] mensajes seguidos y [RATE_PER_SECOND] por segundo sostenidos; si no, cierre 1008.
 */
class WsConnection(
    private val socket: Socket,
    private val isServer: Boolean,
    private val pingIntervalMs: Int,
    input: InputStream? = null,
) {
    private val input = input ?: BufferedInputStream(socket.getInputStream())
    private val output = BufferedOutputStream(socket.getOutputStream())
    private val random = SecureRandom()
    private val queue = LinkedBlockingQueue<Outgoing>(MAX_QUEUE)
    private val closed = AtomicBoolean(false)
    private val sendLock = Any()
    private val outLock = ReentrantLock()
    private val draining = AtomicBoolean(false)

    @Volatile var maxFrame: Int = DEFAULT_MAX

    @Volatile var maxMessage: Int = DEFAULT_MAX

    /** Motivo del cierre (código WebSocket), para registro sin datos. */
    @Volatile var closeCode: Int = WsClose.NORMAL
        private set

    private class Outgoing(val opcode: Int, val payload: ByteArray)

    private val writer = Thread({ writeLoop() }, "ondara-connect-ws-writer").apply { isDaemon = true }

    val isOpen: Boolean get() = !closed.get()

    val remoteAddress: String get() = socket.inetAddress?.hostAddress.orEmpty()

    /** Encola un texto. `false` si la conexión está cerrada o el otro lado no lee (entonces se cierra). */
    fun sendText(text: String): Boolean = enqueue(WsOpcode.TEXT, text.toByteArray(Charsets.UTF_8))

    fun sendBinary(bytes: ByteArray): Boolean = enqueue(WsOpcode.BINARY, bytes)

    /**
     * Prepara y encola de forma atómica (p. ej. cifrar con número de secuencia y encolar): el orden de la cola es el
     * del número de secuencia.
     */
    fun sendBinary(prepare: () -> ByteArray): Boolean = synchronized(sendLock) { enqueueLocked(WsOpcode.BINARY, prepare()) }

    private fun enqueue(opcode: Int, payload: ByteArray): Boolean = synchronized(sendLock) { enqueueLocked(opcode, payload) }

    private fun enqueueLocked(opcode: Int, payload: ByteArray): Boolean {
        if (closed.get()) return false
        if (!queue.offer(Outgoing(opcode, payload))) {
            close(WsClose.POLICY)
            return false
        }
        return true
    }

    /** Cierre ordenado: manda la trama de cierre (si se puede) y suelta el socket. Idempotente. */
    fun close(code: Int = WsClose.NORMAL) {
        if (!closed.compareAndSet(false, true)) return
        closeCode = code
        // La trama de cierre se intenta escribir directamente: la cola puede estar llena justo por eso.
        // Si el escritor está bloqueado (el otro lado no lee), no se espera: se suelta el socket y ya.
        if (outLock.tryLock(CLOSE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            try {
                runCatching {
                    WsFrames.write(output, WsOpcode.CLOSE, ByteBuffer.allocate(2).putShort(code.toShort()).array(), mask = !isServer, random = random)
                }
            } finally {
                outLock.unlock()
            }
        }
        queue.clear()
        queue.offer(POISON)
        runCatching { socket.close() }
    }

    /**
     * Cierre tras mandar lo ya encolado (p. ej. un `error` justo antes de cortar): la trama de cierre va al final de
     * la cola y el escritor suelta el socket después. Si la cola está llena o el escritor no avanza en
     * [DRAIN_TIMEOUT_MS], se corta sin más. Idempotente.
     */
    fun closeAfterSending(code: Int = WsClose.NORMAL) {
        synchronized(sendLock) {
            if (closed.get()) return
            val frame = Outgoing(WsOpcode.CLOSE, ByteBuffer.allocate(2).putShort(code.toShort()).array())
            if (!writer.isAlive || !queue.offer(frame)) return close(code)
            closeCode = code
            draining.set(true)
            closed.set(true)
        }
        Thread({
            writer.join(DRAIN_TIMEOUT_MS)
            queue.clear()
            queue.offer(POISON)
            runCatching { socket.close() }
        }, "ondara-connect-ws-drain").apply { isDaemon = true }.start()
    }

    /**
     * Lee hasta que se cierra. [onMessage] recibe cada mensaje completo en este hilo; si lanza
     * [WsProtocolException], se cierra con su código. Devuelve cuando la conexión ya está cerrada.
     */
    fun run(onMessage: (WsMessage) -> Unit) {
        writer.start()
        try {
            socket.soTimeout = pingIntervalMs
            readLoop(onMessage)
        } catch (e: WsProtocolException) {
            close(e.closeCode)
        } catch (_: IOException) {
            close(WsClose.GOING_AWAY)
        } catch (_: RuntimeException) {
            close(WsClose.INTERNAL)
        } finally {
            close(closeCode)
        }
    }

    private fun readLoop(onMessage: (WsMessage) -> Unit) {
        val assembler = WsAssembler { maxMessage }
        val rate = RateLimit()
        var awaitingPong = false
        while (!closed.get()) {
            val first = try {
                input.read()
            } catch (_: SocketTimeoutException) {
                if (awaitingPong) return close(WsClose.GOING_AWAY)
                awaitingPong = true
                enqueue(WsOpcode.PING, ByteArray(0))
                continue
            }
            if (first < 0) return
            awaitingPong = false
            val frame = WsFrames.read(input, maxFrame, expectMasked = isServer, firstByte = first)
            when (frame.opcode) {
                WsOpcode.PING -> enqueue(WsOpcode.PONG, frame.payload)
                WsOpcode.PONG -> Unit
                WsOpcode.CLOSE -> return close(WsClose.NORMAL)
                else -> {
                    // Cuenta cada mensaje nuevo (los fragmentos de continuación no).
                    if (frame.opcode != WsOpcode.CONTINUATION && !rate.take()) throw WsProtocolException(WsClose.POLICY, "Demasiados mensajes")
                    assembler.accept(frame)?.let(onMessage)
                }
            }
        }
    }

    /** Cubo de fichas: [RATE_BURST] seguidos, [RATE_PER_SECOND] por segundo sostenidos. */
    private class RateLimit {
        private var tokens = RATE_BURST.toDouble()
        private var lastRefill = System.nanoTime()

        fun take(): Boolean {
            val now = System.nanoTime()
            tokens = minOf(RATE_BURST.toDouble(), tokens + (now - lastRefill) / NANOS * RATE_PER_SECOND)
            lastRefill = now
            if (tokens < 1) return false
            tokens -= 1
            return true
        }
    }

    private fun writeLoop() {
        try {
            while (true) {
                val next = queue.poll(WRITER_IDLE_S, TimeUnit.SECONDS) ?: if (closed.get()) return else continue
                if (next === POISON) return
                outLock.lock()
                try {
                    if (closed.get() && !draining.get()) return
                    WsFrames.write(output, next.opcode, next.payload, mask = !isServer, random = random)
                } finally {
                    outLock.unlock()
                }
                if (next.opcode == WsOpcode.CLOSE) {
                    runCatching { socket.close() }
                    return
                }
            }
        } catch (_: IOException) {
            close(WsClose.GOING_AWAY)
        } catch (_: InterruptedException) {
            close(WsClose.GOING_AWAY)
        }
    }

    companion object {
        const val DEFAULT_MAX = 4 * 1024
        private const val MAX_QUEUE = 64
        private const val CLOSE_TIMEOUT_MS = 300L
        private const val DRAIN_TIMEOUT_MS = 2_000L
        private const val WRITER_IDLE_S = 30L
        const val RATE_BURST = 40
        const val RATE_PER_SECOND = 20
        private const val NANOS = 1e9
        private val POISON = Outgoing(-1, ByteArray(0))
    }
}
