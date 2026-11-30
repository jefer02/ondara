package app.ondara.playback.audio

import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

/**
 * Recorte gapless exacto para el controlador propio (MP3/AAC con `encoderDelay`/`encoderPadding`), con la misma
 * semántica que `TrimmingAudioProcessor` de Media3 1.11 (revisado en el bytecode):
 * - el retardo inicial se descarta solo tras configurar la pista ([startFrames]), **no** tras un seek;
 * - el relleno final ([endFrames]) se retiene siempre en [tail] y se descarta en [discardTail] al terminar la pista.
 *
 * [process] entrega a `send` primero la parte de la cola que ya no puede ser relleno y después la entrada sin sus
 * últimos [endFrames] fotogramas. `send` puede aceptar solo una parte (anillo USB lleno): avanza la posición del
 * búfer que recibe y devuelve si lo consumió entero; entonces [process] devuelve `false` y se reintenta con el mismo
 * búfer sin perder ni duplicar fotogramas. Los búferes que recibe `send` son siempre el mismo objeto (la cola o la
 * entrada con el límite ajustado), así que la caché de conversión del sink sigue valiendo.
 *
 * O(n) en bytes, sin asignaciones tras construirse (la cola mide [endFrames] fotogramas).
 */
internal class GaplessTrim(private val frameBytes: Int, startFrames: Int, endFrames: Int) {
    private var skipBytes = startFrames.toLong() * frameBytes
    private val keepBytes = endFrames * frameBytes

    /** Fotogramas retenidos: el contenido está en `[0, limit)` con la posición en lo pendiente de enviar. */
    private val tail = ByteBuffer.allocateDirect(keepBytes).apply { limit(0) }
    private var plannedFor: ByteBuffer? = null
    private var tailOutBytes = 0

    /** Fotogramas retenidos que serán relleno si la pista termina ahora. */
    val heldFrames: Int get() = tail.remaining() / frameBytes

    fun process(input: ByteBuffer, send: (ByteBuffer) -> Boolean): Boolean {
        if (skipBytes > 0) {
            val skipped = min(skipBytes, input.remaining().toLong()).toInt()
            input.position(input.position() + skipped)
            skipBytes -= skipped
        }
        if (!input.hasRemaining()) return true
        if (keepBytes == 0) return send(input)
        if (plannedFor !== input) {
            plannedFor = input
            tailOutBytes = max(0, min(tail.remaining(), tail.remaining() + input.remaining() - keepBytes))
        }
        if (tailOutBytes > 0 && !sendTailHead(send)) return false
        val sendable = tail.remaining() + input.remaining() - keepBytes
        if (sendable > 0 && !sendLimited(input, sendable, send)) return false
        // Lo que queda de la entrada cabe en la cola (tail + entrada ≤ relleno).
        tail.position(tail.limit()).limit(tail.capacity())
        tail.put(input)
        tail.flip()
        plannedFor = null
        return true
    }

    private fun sendTailHead(send: (ByteBuffer) -> Boolean): Boolean {
        val before = tail.position()
        sendLimited(tail, tailOutBytes, send)
        tailOutBytes -= tail.position() - before
        if (tailOutBytes > 0) return false
        tail.compact()
        tail.flip()
        return true
    }

    private fun sendLimited(buffer: ByteBuffer, bytes: Int, send: (ByteBuffer) -> Boolean): Boolean {
        val limit = buffer.limit()
        buffer.limit(buffer.position() + bytes)
        try {
            return send(buffer)
        } finally {
            buffer.limit(limit)
        }
    }

    /** Fin de pista: lo retenido es el relleno del codificador. */
    fun discardTail() {
        tail.limit(0)
        plannedFor = null
        tailOutBytes = 0
    }
}
