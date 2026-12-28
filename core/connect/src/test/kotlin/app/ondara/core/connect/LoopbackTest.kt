package app.ondara.core.connect

import app.ondara.core.connect.net.ClientClose
import app.ondara.core.connect.net.ConnectClient
import app.ondara.core.connect.net.ConnectServer
import app.ondara.core.connect.net.ConnectServerHost
import app.ondara.core.connect.net.ConnectSession
import app.ondara.core.connect.net.PairingPrompt
import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.ErrorCode
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Protocol
import app.ondara.core.connect.protocol.Track
import app.ondara.core.connect.ws.WsFrames
import app.ondara.core.connect.ws.WsHandshake
import app.ondara.core.connect.ws.WsOpcode
import java.io.BufferedInputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.fail

/** Servidor y cliente reales por la interfaz de bucle: emparejar, autenticar, órdenes, estado y rechazos. */
@Timeout(60)
class LoopbackTest {
    private val loopback = InetAddress.getLoopbackAddress()
    private val phoneId = "0123456789abcdef0123456789abcdef"

    private class FakeTv : ConnectServerHost {
        override val tvId = "fedcba9876543210fedcba9876543210"
        val keys = ConcurrentHashMap<String, ByteArray>()
        val prompts = LinkedBlockingQueue<PairingPrompt>()
        val hidden = LinkedBlockingQueue<Pair<Long, Boolean>>()
        val commands = LinkedBlockingQueue<Command>()
        override fun tvName() = "Sala"
        override fun pairingKey(phoneId: String) = keys[phoneId]
        override fun savePairing(phoneId: String, name: String, key: ByteArray): Boolean {
            keys[phoneId] = key
            return true
        }
        override fun showPairing(prompt: PairingPrompt) {
            prompts += prompt
        }
        override fun hidePairing(id: Long, paired: Boolean) {
            hidden += id to paired
        }
        override fun onAuthenticated(session: ConnectSession) {
            session.send(Event.State(rev = 1, track = Track("dQw4w9WgXcQ", "Canción"), index = 0, queueSize = 1, playing = true))
        }
        override fun onCommand(session: ConnectSession, command: Command) {
            commands += command
            session.ack(command.ref, if (command is Command.SetVolume) ErrorCode.UNSUPPORTED else null)
        }
    }

    private class Phone : ConnectClient.Listener {
        val shown = LinkedBlockingQueue<Long>()
        val events = LinkedBlockingQueue<Event>()
        val closed = LinkedBlockingQueue<ClientClose>()
        val authenticated = LinkedBlockingQueue<String>()

        @Volatile var key: ByteArray? = null
        override fun onPairingShown(tvId: String, tvName: String, expiresInMs: Long) {
            shown += expiresInMs
        }
        override fun onPaired(tvId: String, tvName: String, key: ByteArray) {
            this.key = key
        }
        override fun onAuthenticated(tvId: String, tvName: String) {
            authenticated += tvName
        }
        override fun onEvent(event: Event) {
            events += event
        }
        override fun onClosed(reason: ClientClose) {
            closed += reason
        }
    }

    private lateinit var tv: FakeTv
    private lateinit var server: ConnectServer

    @BeforeEach fun abrir() {
        tv = FakeTv()
        server = ConnectServer(tv, preferredPort = 0, pingIntervalMs = 2_000, bindAddress = loopback)
        server.start()
    }

    @AfterEach fun cerrar() = server.stop()

    private fun <T> LinkedBlockingQueue<T>.next(): T = poll(10, TimeUnit.SECONDS) ?: fail("sin respuesta")

    private fun connect(phone: Phone, key: ByteArray?, pair: Boolean, id: String = phoneId): ConnectClient {
        val client = ConnectClient(id, "Teléfono de prueba", phone, pingIntervalMs = 2_000)
        Thread { client.connect(loopback.hostAddress, server.port, key, tv.tvId, pair) }.apply { isDaemon = true }.start()
        return client
    }

    private fun pair(id: String = phoneId): Pair<Phone, ConnectClient> {
        val phone = Phone()
        val client = connect(phone, null, pair = true, id = id)
        val prompt = tv.prompts.next()
        phone.shown.next()
        assertTrue(client.submitCode(prompt.code))
        assertEquals("Sala", phone.authenticated.next())
        assertEquals(prompt.id to true, tv.hidden.next())
        return phone to client
    }

    @Test fun emparejaControlaYReconecta() {
        val (phone, client) = pair()
        assertTrue(tv.keys[phoneId]!!.contentEquals(phone.key))
        val state = phone.events.next() as Event.State
        assertEquals("Canción", state.track?.title)

        assertTrue(client.send(Command.Pause(7)))
        assertEquals(Command.Pause(7), tv.commands.next())
        assertEquals(Event.Ack(7, ok = true), phone.events.next())
        client.send(Command.SetVolume(8, 50))
        assertEquals(Command.SetVolume(8, 50), tv.commands.next())
        assertEquals(Event.Ack(8, ok = false, error = ErrorCode.UNSUPPORTED), phone.events.next())
        client.send(Command.Transfer(9, List(100) { Track("dQw4w9WgXcQ", "t".repeat(300), "a".repeat(300)) }, 50, 1_000))
        assertTrue(tv.commands.next() is Command.Transfer)
        // v2: el teléfono sabe por el saludo que la TV entiende las órdenes de cola.
        assertEquals(Protocol.VERSION, client.tvVersion)
        val track = Track("dQw4w9WgXcQ", "Canción")
        assertTrue(client.send(Command.QueueAdd(10, listOf(track))))
        assertEquals(Command.QueueAdd(10, listOf(track)), tv.commands.next())
        assertTrue(client.send(Command.QueueNext(11, listOf(track, track))))
        assertEquals(Command.QueueNext(11, listOf(track, track)), tv.commands.next())

        // La TV publica a todos los teléfonos autenticados.
        server.broadcast(Event.Position(5_000, 200_000, playing = true))
        assertEquals(Event.Position(5_000, 200_000, playing = true), generateSequence { phone.events.next() }.first { it is Event.Position })
        client.close()
        assertEquals(ClientClose.CLOSED, phone.closed.next().code)

        // Con el secreto guardado ya no hace falta código.
        val again = Phone()
        val second = connect(again, phone.key, pair = false)
        assertEquals("Sala", again.authenticated.next())
        assertNull(tv.prompts.poll())
        second.send(Command.Next(1))
        assertEquals(Command.Next(1), tv.commands.next())
        second.close()
    }

    @Test fun codigoEquivocadoCuentaYBloquea() {
        repeat(5) { attempt ->
            val phone = Phone()
            val client = connect(phone, null, pair = true)
            val prompt = tv.prompts.next()
            phone.shown.next()
            val wrong = ((prompt.code.toInt() + 1) % 1_000_000).toString().padStart(6, '0')
            assertTrue(client.submitCode(wrong))
            assertEquals(ErrorCode.BAD_CODE, phone.closed.next().code, "intento $attempt")
            assertEquals(prompt.id to false, tv.hidden.next())
        }
        assertTrue(tv.keys.isEmpty())
        // Sexto intento: bloqueado, sin código en pantalla.
        val phone = Phone()
        connect(phone, null, pair = true)
        val reason = phone.closed.next()
        assertEquals(ErrorCode.LOCKED, reason.code)
        assertTrue((reason.retryAfterMs ?: 0) > 25_000)
        assertNull(tv.prompts.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test fun sinEmparejarSeRechaza() {
        val stranger = Phone()
        connect(stranger, ByteArray(32) { 1 }, pair = false)
        assertEquals(ErrorCode.UNPAIRED, stranger.closed.next().code)
        val (paired, client) = pair()
        client.close()
        // Mismo id, secreto equivocado.
        val impostor = Phone()
        connect(impostor, ByteArray(32) { 2 }, pair = false)
        assertEquals(ErrorCode.BAD_AUTH, impostor.closed.next().code)
        // Olvidado en la TV: vuelve a pedir emparejar.
        tv.keys.clear()
        val forgotten = Phone()
        connect(forgotten, paired.key, pair = false)
        assertEquals(ErrorCode.UNPAIRED, forgotten.closed.next().code)
    }

    @Test fun cancelarEnLaTvYUnoALaVez() {
        val first = Phone()
        connect(first, null, pair = true)
        val prompt = tv.prompts.next()
        val second = Phone()
        connect(second, null, pair = true, id = "11111111111111111111111111111111")
        assertEquals(ErrorCode.BUSY, second.closed.next().code)
        server.cancelPairing()
        assertEquals(ErrorCode.CANCELLED, first.closed.next().code)
        assertEquals(prompt.id to false, tv.hidden.next())
    }

    @Test fun laTvComprobadaEsLaEsperada() {
        val phone = Phone()
        val client = ConnectClient(phoneId, "x", phone)
        Thread { client.connect(loopback.hostAddress, server.port, null, "00000000000000000000000000000000", pair = true) }.start()
        assertEquals(ClientClose.WRONG_TV, phone.closed.next().code)
        assertNull(tv.prompts.poll(300, TimeUnit.MILLISECONDS))
    }

    /** Cliente a mano: lo que un dispositivo malicioso podría mandar. */
    private fun raw(): Pair<Socket, BufferedInputStream> {
        val socket = Socket(loopback, server.port).apply { soTimeout = 10_000 }
        val input = BufferedInputStream(socket.getInputStream())
        val key = "dGhlIHNhbXBsZSBub25jZQ=="
        socket.getOutputStream().write(WsHandshake.clientRequest("127.0.0.1", server.port, key))
        WsHandshake.validateResponse(WsHandshake.readHead(input), key)
        val hello = WsFrames.read(input, 4096, expectMasked = false)
        assertTrue(String(hello.payload).contains("\"t\":\"hello\""))
        return socket to input
    }

    /** Lee hasta el cierre y devuelve el texto del último mensaje antes de él. */
    private fun untilClosed(input: BufferedInputStream): String? {
        var last: String? = null
        while (true) {
            val frame = try {
                WsFrames.read(input, 1 shl 20, expectMasked = false)
            } catch (_: EOFException) {
                return last
            }
            if (frame.opcode == WsOpcode.CLOSE) return last
            if (frame.opcode == WsOpcode.TEXT) last = String(frame.payload)
        }
    }

    @Test fun ordenesSinAutenticarCierran() {
        val (socket, input) = raw()
        WsFrames.write(socket.getOutputStream(), WsOpcode.TEXT, """{"t":"play","ref":1}""".toByteArray(), mask = true)
        assertTrue(untilClosed(input)!!.contains("unknown_type"))
        assertTrue(tv.commands.isEmpty())
    }

    @Test fun tramaSinMascaraYTramaGrandeCierran() {
        val (socket, input) = raw()
        WsFrames.write(socket.getOutputStream(), WsOpcode.TEXT, """{"t":"pair_cancel"}""".toByteArray(), mask = false)
        untilClosed(input)
        val (big, bigInput) = raw()
        WsFrames.write(big.getOutputStream(), WsOpcode.TEXT, ByteArray(5_000) { 'a'.code.toByte() }, mask = true)
        untilClosed(bigInput)
        // Binario antes de autenticar.
        val (binary, binaryInput) = raw()
        WsFrames.write(binary.getOutputStream(), WsOpcode.BINARY, ByteArray(40), mask = true)
        assertTrue(untilClosed(binaryInput)!!.contains("bad_message"))
    }

    @Test fun peticionHttpNormalSeRechaza() {
        val socket = Socket(loopback, server.port).apply { soTimeout = 5_000 }
        socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray())
        val status = String(socket.getInputStream().readNBytes(12))
        assertEquals("HTTP/1.1 400", status)
    }

    @Test fun silencioCierraPorLatido() {
        val (socket, input) = raw()
        // No contesta a los pings: la TV corta tras dos intervalos (2 s en esta prueba) más el plazo sin autenticar.
        val started = System.nanoTime()
        assertThrows<Exception> {
            while (true) {
                val frame = WsFrames.read(input, 4096, expectMasked = false)
                if (frame.opcode == WsOpcode.CLOSE) throw EOFException()
            }
        }
        assertTrue(TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started) < 10)
        socket.close()
    }

    @Test fun soloRedLocal() {
        assertTrue(ConnectServer.isLocalNetwork(InetAddress.getByName("192.168.1.20")))
        assertTrue(ConnectServer.isLocalNetwork(InetAddress.getByName("10.0.0.3")))
        assertTrue(ConnectServer.isLocalNetwork(InetAddress.getByName("172.16.5.4")))
        assertTrue(ConnectServer.isLocalNetwork(InetAddress.getByName("fe80::1")))
        assertTrue(ConnectServer.isLocalNetwork(InetAddress.getByName("fd12:3456::1")))
        assertTrue(ConnectServer.isLocalNetwork(InetAddress.getByName("::ffff:192.168.0.2")))
        assertFalse(ConnectServer.isLocalNetwork(InetAddress.getByName("8.8.8.8")))
        assertFalse(ConnectServer.isLocalNetwork(InetAddress.getByName("2001:4860:4860::8888")))
        assertFalse(ConnectServer.isLocalNetwork(InetAddress.getByName("172.32.0.1")))
    }
}
