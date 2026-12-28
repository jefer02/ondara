package app.ondara.core.connect

import app.ondara.core.connect.ws.WsAssembler
import app.ondara.core.connect.ws.WsClose
import app.ondara.core.connect.ws.WsFrame
import app.ondara.core.connect.ws.WsFrames
import app.ondara.core.connect.ws.WsHandshake
import app.ondara.core.connect.ws.WsMessage
import app.ondara.core.connect.ws.WsOpcode
import app.ondara.core.connect.ws.WsProtocolException
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class WebSocketTest {
    private fun encode(opcode: Int, payload: ByteArray, mask: Boolean, fin: Boolean = true) =
        ByteArrayOutputStream().also { WsFrames.write(it, opcode, payload, mask, fin = fin) }.toByteArray()

    private fun read(bytes: ByteArray, max: Int = 1 shl 20, masked: Boolean = true) =
        WsFrames.read(ByteArrayInputStream(bytes), max, expectMasked = masked)

    private fun code(block: () -> Unit) = assertThrows<WsProtocolException> { block() }.closeCode

    @Test fun ejemploDelRfc6455() {
        // RFC 6455 §1.3 y §5.7: clave de ejemplo y «Hello» enmascarado.
        assertEquals("s3pPLMBiTxaQ9kYGzzhZRbK+xOo=", WsHandshake.accept("dGhlIHNhbXBsZSBub25jZQ=="))
        val masked = byteArrayOf(0x81.toByte(), 0x85.toByte(), 0x37, 0xfa.toByte(), 0x21, 0x3d, 0x7f, 0x9f.toByte(), 0x4d, 0x51, 0x58)
        val frame = read(masked)
        assertEquals(WsOpcode.TEXT, frame.opcode)
        assertEquals("Hello", String(frame.payload))
        val unmasked = byteArrayOf(0x81.toByte(), 0x05, 0x48, 0x65, 0x6c, 0x6c, 0x6f)
        assertEquals("Hello", String(read(unmasked, masked = false).payload))
        assertArrayEquals(unmasked, encode(WsOpcode.TEXT, "Hello".toByteArray(), mask = false))
    }

    @Test fun idaYVueltaConLosTresTamanos() {
        for (size in listOf(0, 125, 126, 65_535, 65_536, 200_000)) {
            val payload = ByteArray(size) { (it * 31).toByte() }
            val frame = read(encode(WsOpcode.BINARY, payload, mask = true))
            assertArrayEquals(payload, frame.payload, "tamaño $size")
        }
    }

    @Test fun rechazaLongitudesNoMinimas() {
        val sixteen = byteArrayOf(0x82.toByte(), (0x80 or 126).toByte(), 0, 5) + ByteArray(4) + ByteArray(5)
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(sixteen) })
        val sixtyFour = byteArrayOf(0x82.toByte(), (0x80 or 127).toByte()) + ByteArray(7) + byteArrayOf(5) + ByteArray(4) + ByteArray(5)
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(sixtyFour) })
        val negative = byteArrayOf(0x82.toByte(), (0x80 or 127).toByte(), 0x80.toByte()) + ByteArray(7)
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(negative) })
    }

    @Test fun elTamanoSeCompruebaAntesDeLeerElCuerpo() {
        // Anuncia 1 GiB pero no manda nada: debe fallar por tamaño, no quedarse esperando ni reservar memoria.
        val huge = byteArrayOf(0x82.toByte(), (0x80 or 127).toByte(), 0, 0, 0, 0, 0x40, 0, 0, 0)
        assertEquals(WsClose.TOO_BIG, code { read(huge, max = 4096) })
    }

    @Test fun mascarasYBitsReservados() {
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(encode(WsOpcode.TEXT, "a".toByteArray(), mask = false), masked = true) })
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(encode(WsOpcode.TEXT, "a".toByteArray(), mask = true), masked = false) })
        val rsv = encode(WsOpcode.TEXT, "a".toByteArray(), mask = true).also { it[0] = (it[0].toInt() or 0x40).toByte() }
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(rsv) })
        val unknown = encode(WsOpcode.TEXT, "a".toByteArray(), mask = true).also { it[0] = (0x80 or 0x3).toByte() }
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(unknown) })
    }

    @Test fun tramasDeControl() {
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(encode(WsOpcode.PING, ByteArray(126), mask = true)) })
        assertEquals(WsClose.PROTOCOL_ERROR, code { read(encode(WsOpcode.PING, ByteArray(3), mask = true, fin = false)) })
        assertEquals(125, read(encode(WsOpcode.PING, ByteArray(125), mask = true)).payload.size)
    }

    @Test fun tramaCortadaEsFinDeConexion() {
        val cut = encode(WsOpcode.BINARY, ByteArray(300), mask = true).copyOf(100)
        assertThrows<EOFException> { read(cut) }
    }

    @Test fun reensamblaFragmentosConControlesEnMedio() {
        val assembler = WsAssembler(100)
        assertNull(assembler.accept(WsFrame(false, WsOpcode.TEXT, "Hola, ".toByteArray())))
        assertNull(assembler.accept(WsFrame(false, WsOpcode.CONTINUATION, "mun".toByteArray())))
        val done = assembler.accept(WsFrame(true, WsOpcode.CONTINUATION, "do".toByteArray()))
        assertEquals("Hola, mundo", (done as WsMessage.Text).text)
        // Tras terminar se puede empezar otro.
        assertTrue(assembler.accept(WsFrame(true, WsOpcode.BINARY, byteArrayOf(1))) is WsMessage.Binary)
    }

    @Test fun secuenciasDeFragmentosInvalidas() {
        assertEquals(WsClose.PROTOCOL_ERROR, code { WsAssembler(100).accept(WsFrame(true, WsOpcode.CONTINUATION, ByteArray(1))) })
        val started = WsAssembler(100).apply { accept(WsFrame(false, WsOpcode.TEXT, ByteArray(1))) }
        assertEquals(WsClose.PROTOCOL_ERROR, code { started.accept(WsFrame(true, WsOpcode.TEXT, ByteArray(1))) })
        val big = WsAssembler(10).apply { accept(WsFrame(false, WsOpcode.BINARY, ByteArray(6))) }
        assertEquals(WsClose.TOO_BIG, code { big.accept(WsFrame(false, WsOpcode.CONTINUATION, ByteArray(6))) })
        assertEquals(WsClose.TOO_BIG, code { WsAssembler(10).accept(WsFrame(true, WsOpcode.BINARY, ByteArray(11))) })
    }

    @Test fun textoQueNoEsUtf8() {
        val bad = byteArrayOf(0xC3.toByte(), 0x28)
        assertEquals(WsClose.INVALID_DATA, code { WsAssembler(100).accept(WsFrame(true, WsOpcode.TEXT, bad)) })
        val split = WsAssembler(100)
        split.accept(WsFrame(false, WsOpcode.TEXT, byteArrayOf(0xC3.toByte())))
        assertEquals("é", (split.accept(WsFrame(true, WsOpcode.CONTINUATION, byteArrayOf(0xA9.toByte()))) as WsMessage.Text).text)
    }

    private fun request(vararg lines: String) = WsHandshake.parseRequest(lines.toList())

    @Test fun apretonDeManosValido() {
        val key = WsHandshake.validate(
            request(
                "GET /ondara HTTP/1.1", "Host: 192.168.1.5:47810", "Upgrade: WebSocket", "Connection: keep-alive, Upgrade",
                "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==", "Sec-WebSocket-Version: 13", "Origin: file://",
            ),
        )
        assertEquals("dGhlIHNhbXBsZSBub25jZQ==", key)
        val response = String(WsHandshake.response(key)).split("\r\n").filter { it.isNotEmpty() }
        WsHandshake.validateResponse(response, key)
    }

    @Test fun apretonDeManosInvalido() {
        val base = listOf(
            "GET /ondara HTTP/1.1", "Host: tv", "Upgrade: websocket", "Connection: Upgrade",
            "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==", "Sec-WebSocket-Version: 13",
        )
        fun without(prefix: String) = base.filterNot { it.startsWith(prefix) }
        val cases = listOf(
            listOf("POST /ondara HTTP/1.1") + base.drop(1),
            listOf("GET /otra HTTP/1.1") + base.drop(1),
            without("Host"), without("Upgrade"), without("Connection"), without("Sec-WebSocket-Key"),
            without("Sec-WebSocket-Version") + "Sec-WebSocket-Version: 8",
            without("Sec-WebSocket-Key") + "Sec-WebSocket-Key: corta",
            base + "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==",
        )
        cases.forEach { lines -> assertThrows<WsProtocolException>(lines.toString()) { WsHandshake.validate(WsHandshake.parseRequest(lines)) } }
        assertThrows<WsProtocolException> { WsHandshake.validateResponse(listOf("HTTP/1.1 200 OK"), "x") }
    }

    @Test fun cabecerasAcotadas() {
        val long = ("GET /ondara HTTP/1.1\r\nX: " + "a".repeat(WsHandshake.MAX_HEADER_BYTES) + "\r\n\r\n").toByteArray()
        assertEquals(WsClose.TOO_BIG, code { WsHandshake.readHead(ByteArrayInputStream(long)) })
        val many = ("GET /ondara HTTP/1.1\r\n" + (1..50).joinToString("") { "X$it: a\r\n" } + "\r\n").toByteArray()
        assertEquals(WsClose.TOO_BIG, code { WsHandshake.readHead(ByteArrayInputStream(many)) })
    }
}
