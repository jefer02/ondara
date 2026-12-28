package app.ondara.core.connect.ws

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * WebSocket mínimo (RFC 6455), escrito a mano para no añadir dependencias y para poder fijar límites estrictos:
 * - sin extensiones (los bits RSV deben ir a cero) ni subprotocolos obligatorios;
 * - el cliente enmascara siempre y el servidor nunca (lo contrario se rechaza con 1002);
 * - tamaño máximo por trama y por mensaje reensamblado, comprobado ANTES de reservar memoria;
 * - tramas de control (cierre, ping, pong) de ≤ 125 bytes y nunca fragmentadas; pueden ir entre fragmentos;
 * - longitudes con la codificación mínima y texto UTF-8 estricto (si no, 1007).
 */
object WsOpcode {
    const val CONTINUATION = 0x0
    const val TEXT = 0x1
    const val BINARY = 0x2
    const val CLOSE = 0x8
    const val PING = 0x9
    const val PONG = 0xA

    fun isControl(opcode: Int) = opcode and 0x8 != 0
    fun isKnown(opcode: Int) = opcode in setOf(CONTINUATION, TEXT, BINARY, CLOSE, PING, PONG)
}

object WsClose {
    const val NORMAL = 1000
    const val GOING_AWAY = 1001
    const val PROTOCOL_ERROR = 1002
    const val UNSUPPORTED = 1003
    const val INVALID_DATA = 1007
    const val POLICY = 1008
    const val TOO_BIG = 1009
    const val INTERNAL = 1011
}

/** Fallo del protocolo con el código de cierre que corresponde. */
class WsProtocolException(val closeCode: Int, message: String) : IOException(message)

class WsFrame(val fin: Boolean, val opcode: Int, val payload: ByteArray)

/** Mensaje completo: texto o binario. */
sealed interface WsMessage {
    class Text(val text: String) : WsMessage
    class Binary(val bytes: ByteArray) : WsMessage
}

object WsFrames {
    const val MAX_CONTROL_PAYLOAD = 125

    /**
     * Lee una trama. [maxPayload] se comprueba con la cabecera, antes de leer el cuerpo. [expectMasked]: el servidor
     * exige máscara (tramas del cliente); el cliente exige que no la haya.
     */
    fun read(input: InputStream, maxPayload: Int, expectMasked: Boolean, firstByte: Int = readByte(input)): WsFrame {
        val b0 = firstByte
        val b1 = readByte(input)
        val fin = b0 and 0x80 != 0
        val opcode = b0 and 0x0F
        val masked = b1 and 0x80 != 0
        protocol(b0 and 0x70 == 0, "Bits RSV sin extensión")
        protocol(WsOpcode.isKnown(opcode), "Opcode desconocido")
        protocol(masked == expectMasked, "Máscara incorrecta")
        val length = readLength(input, b1 and 0x7F)
        if (WsOpcode.isControl(opcode)) {
            protocol(fin, "Control fragmentado")
            protocol(length <= MAX_CONTROL_PAYLOAD, "Control demasiado grande")
        }
        if (length > maxPayload) throw WsProtocolException(WsClose.TOO_BIG, "Trama demasiado grande")
        val mask = if (masked) readFully(input, 4) else null
        val payload = readFully(input, length.toInt())
        if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i and 3].toInt()).toByte()
        return WsFrame(fin, opcode, payload)
    }

    /** Escribe una trama completa en una sola llamada a [output] (el llamador serializa los envíos). */
    fun write(output: OutputStream, opcode: Int, payload: ByteArray, mask: Boolean, random: SecureRandom? = null, fin: Boolean = true) {
        val header = ByteArrayOutputStream(14)
        header.write((if (fin) 0x80 else 0) or opcode)
        val maskBit = if (mask) 0x80 else 0
        when {
            payload.size < 126 -> header.write(maskBit or payload.size)
            payload.size <= 0xFFFF -> {
                header.write(maskBit or 126)
                header.write(payload.size ushr 8)
                header.write(payload.size and 0xFF)
            }
            else -> {
                header.write(maskBit or 127)
                for (shift in 56 downTo 0 step 8) header.write((payload.size.toLong() ushr shift).toInt() and 0xFF)
            }
        }
        val body = if (mask) {
            val key = ByteArray(4).also { (random ?: SecureRandom()).nextBytes(it) }
            header.write(key)
            ByteArray(payload.size) { (payload[it].toInt() xor key[it and 3].toInt()).toByte() }
        } else {
            payload
        }
        output.write(header.toByteArray() + body)
        output.flush()
    }

    /** Longitud extendida; se exige la codificación mínima (RFC 6455 §5.2). */
    private fun readLength(input: InputStream, short: Int): Long = when (short) {
        126 -> (readByte(input) shl 8 or readByte(input)).toLong().also { protocol(it >= 126, "Longitud no mínima") }
        127 -> {
            var value = 0L
            repeat(8) { value = value shl 8 or readByte(input).toLong() }
            protocol(value >= 0, "Longitud negativa")
            protocol(value > 0xFFFF, "Longitud no mínima")
            value
        }
        else -> short.toLong()
    }

    private fun protocol(ok: Boolean, reason: String) {
        if (!ok) throw WsProtocolException(WsClose.PROTOCOL_ERROR, reason)
    }

    private fun readByte(input: InputStream): Int {
        val value = input.read()
        if (value < 0) throw EOFException("Conexión cerrada")
        return value
    }

    private fun readFully(input: InputStream, size: Int): ByteArray {
        val buffer = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val read = input.read(buffer, offset, size - offset)
            if (read < 0) throw EOFException("Conexión cerrada")
            offset += read
        }
        return buffer
    }
}

/**
 * Reensambla mensajes fragmentados. Las tramas de control se devuelven tal cual (pueden llegar entre fragmentos).
 * [maxMessage] limita la suma de fragmentos.
 */
class WsAssembler(private val maxMessage: () -> Int) {
    constructor(maxMessage: Int) : this({ maxMessage })

    private var opcode = -1
    private val buffer = ByteArrayOutputStream()

    /** Mensaje completo, o `null` si faltan fragmentos. Lanza [WsProtocolException] ante una secuencia inválida. */
    fun accept(frame: WsFrame): WsMessage? {
        when (frame.opcode) {
            WsOpcode.TEXT, WsOpcode.BINARY -> {
                if (opcode != -1) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Mensaje nuevo sin terminar el anterior")
                if (frame.fin) return message(frame.opcode, frame.payload)
                append(frame.payload)
                opcode = frame.opcode
            }
            WsOpcode.CONTINUATION -> {
                if (opcode == -1) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Continuación sin mensaje")
                append(frame.payload)
                if (frame.fin) {
                    val done = message(opcode, buffer.toByteArray())
                    buffer.reset()
                    opcode = -1
                    return done
                }
            }
            else -> throw IllegalArgumentException("Las tramas de control no se reensamblan")
        }
        return null
    }

    private fun append(bytes: ByteArray) {
        if (buffer.size() + bytes.size > maxMessage()) throw WsProtocolException(WsClose.TOO_BIG, "Mensaje demasiado grande")
        buffer.write(bytes)
    }

    private fun message(opcode: Int, bytes: ByteArray): WsMessage {
        if (bytes.size > maxMessage()) throw WsProtocolException(WsClose.TOO_BIG, "Mensaje demasiado grande")
        return if (opcode == WsOpcode.TEXT) WsMessage.Text(strictUtf8(bytes)) else WsMessage.Binary(bytes)
    }

    companion object {
        fun strictUtf8(bytes: ByteArray): String = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            throw WsProtocolException(WsClose.INVALID_DATA, "Texto que no es UTF-8")
        }
    }
}

/** Apretón de manos HTTP/1.1 → WebSocket (RFC 6455 §4). */
object WsHandshake {
    private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
    const val MAX_HEADER_BYTES = 8 * 1024
    private const val MAX_HEADERS = 40
    const val PATH = "/ondara"

    fun accept(key: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray(Charsets.US_ASCII)))

    class Request(val method: String, val path: String, val headers: Map<String, String>)

    /** Lee cabeceras hasta la línea vacía, sin pasar de [MAX_HEADER_BYTES] ni de [MAX_HEADERS] líneas. */
    fun readHead(input: InputStream): List<String> {
        val lines = mutableListOf<String>()
        val line = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("Cabeceras incompletas")
            if (++total > MAX_HEADER_BYTES) throw WsProtocolException(WsClose.TOO_BIG, "Cabeceras demasiado grandes")
            if (b == '\n'.code) {
                val text = line.toString(Charsets.ISO_8859_1.name()).removeSuffix("\r")
                line.reset()
                if (text.isEmpty()) return lines
                lines += text
                if (lines.size > MAX_HEADERS) throw WsProtocolException(WsClose.TOO_BIG, "Demasiadas cabeceras")
            } else {
                line.write(b)
            }
        }
    }

    fun parseRequest(lines: List<String>): Request {
        val parts = lines.firstOrNull()?.split(' ') ?: throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Petición vacía")
        if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Línea de petición inválida")
        return Request(parts[0], parts[1], headers(lines.drop(1)))
    }

    fun headers(lines: List<String>): Map<String, String> = buildMap {
        for (line in lines) {
            val colon = line.indexOf(':')
            if (colon <= 0) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Cabecera inválida")
            val name = line.substring(0, colon).trim().lowercase()
            val value = line.substring(colon + 1).trim()
            // Cabeceras repetidas: se unen como dice HTTP (y una clave duplicada deja de ser válida abajo).
            put(name, get(name)?.let { "$it, $value" } ?: value)
        }
    }

    /** Clave del cliente si la petición es un WebSocket válido para [PATH]; si no, lanza con el motivo. */
    fun validate(request: Request): String {
        val h = request.headers
        fun fail(reason: String): Nothing = throw WsProtocolException(WsClose.PROTOCOL_ERROR, reason)
        if (request.method != "GET") fail("Método no permitido")
        if (request.path.substringBefore('?') != PATH) fail("Ruta desconocida")
        if (h["host"].isNullOrBlank()) fail("Falta Host")
        if (h["upgrade"]?.equals("websocket", ignoreCase = true) != true) fail("Falta Upgrade: websocket")
        if (h["connection"]?.split(',')?.any { it.trim().equals("upgrade", ignoreCase = true) } != true) fail("Falta Connection: Upgrade")
        if (h["sec-websocket-version"] != "13") fail("Versión de WebSocket no soportada")
        val key = h["sec-websocket-key"] ?: fail("Falta Sec-WebSocket-Key")
        val decoded = runCatching { Base64.getDecoder().decode(key) }.getOrNull()
        if (decoded?.size != 16) fail("Sec-WebSocket-Key inválida")
        return key
    }

    fun response(key: String): ByteArray = (
        "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: ${accept(key)}\r\n\r\n"
        ).toByteArray(Charsets.US_ASCII)

    fun rejection(status: String): ByteArray =
        "HTTP/1.1 $status\r\nConnection: close\r\nContent-Length: 0\r\nSec-WebSocket-Version: 13\r\n\r\n".toByteArray(Charsets.US_ASCII)

    fun clientRequest(host: String, port: Int, key: String): ByteArray = (
        "GET $PATH HTTP/1.1\r\n" +
            "Host: $host:$port\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Key: $key\r\n" +
            "Sec-WebSocket-Version: 13\r\n\r\n"
        ).toByteArray(Charsets.US_ASCII)

    /** Comprueba la respuesta del servidor (101 y Sec-WebSocket-Accept correcto). */
    fun validateResponse(lines: List<String>, key: String) {
        val status = lines.firstOrNull()?.split(' ')
        if (status == null || status.size < 2 || status[1] != "101") throw WsProtocolException(WsClose.PROTOCOL_ERROR, "El servidor no aceptó el WebSocket")
        val h = headers(lines.drop(1))
        if (h["sec-websocket-accept"] != accept(key)) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Sec-WebSocket-Accept incorrecto")
        if (h["upgrade"]?.equals("websocket", ignoreCase = true) != true) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Respuesta sin Upgrade")
        if (h["sec-websocket-extensions"] != null) throw WsProtocolException(WsClose.PROTOCOL_ERROR, "Extensiones no pedidas")
    }
}
