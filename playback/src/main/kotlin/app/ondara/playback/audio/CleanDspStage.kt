package app.ondara.playback.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min

/**
 * Ruta PROCESSED HQ de las salidas internas (altavoz, cable, Bluetooth): Ondara re-muestrea **una vez** (libsoxr
 * VHQ) hacia la frecuencia del mezclador o del enlace, aplica la ganancia digital y el limitador true-peak, y entrega
 * float32 al sink float de Media3, así que el SRC de Android no interviene.
 *
 * Va delante del `DefaultAudioSink` y no como `AudioProcessor`: en Media3 1.11, con salida float y entrada de alta
 * resolución, `DefaultAudioSink` no aplica procesadores propios, y en la ruta entera todo pasa antes por 16 bits
 * (`ToInt16PcmAudioProcessor`; comprobado en el bytecode). Como el sink de destino recibe un formato nuevo, el recorte
 * gapless ([trim]) se hace aquí con la misma semántica que `TrimmingAudioProcessor`.
 *
 * Marcas de tiempo hacia el destino: las de la salida contadas desde el primer búfer (`ancla + producido / outRate`),
 * más el salto de una discontinuidad real de la entrada (> 200 ms, la tolerancia de `DefaultAudioSink`). La latencia
 * del SRC y del limitador (unos ms) solo desplaza esa referencia, sin acumularse.
 *
 * Confinado al hilo de Media3. Sin asignaciones tras construirse salvo en [flush]. O(n·t) por bloque.
 */
internal class CleanDspStage(
    private val chain: DspPort,
    private val inFrameBytes: Int,
    private val outFrameBytes: Int,
    private val inRate: Int,
    private val outRate: Int,
    private val encoderDelay: Int = 0,
    encoderPadding: Int = 0,
) : AutoCloseable {
    private val staging = ByteBuffer.allocateDirect(BLOCK_FRAMES * inFrameBytes).order(ByteOrder.LITTLE_ENDIAN)
    private val pending = ByteBuffer.allocateDirect(outputFrames(BLOCK_FRAMES) * outFrameBytes)
        .order(ByteOrder.nativeOrder()).apply { limit(0) }
    private var padding = encoderPadding
    private var trim = newTrim(encoderDelay)
    private var anchorUs = UNSET
    private var consumed = 0L
    private var produced = 0L
    private var pendingUs = 0L
    private var drained = false
    private var tailDiscarded = false

    /** El último [handle] devolvió `false`: Media3 reintenta con el mismo búfer, ya consumido en parte. */
    private var retrying = false

    private fun outputFrames(input: Int) = ((input.toLong() * outRate + inRate - 1) / inRate).toInt() + 1

    private fun newTrim(start: Int) =
        if (start > 0 || padding > 0) GaplessTrim(inFrameBytes, start, padding) else null

    /**
     * Procesa [input] y lo escribe con [write] (`DefaultAudioSink.handleBuffer`: devuelve si consumió el búfer
     * entero; si no, se reintenta con el **mismo** búfer). `true` si [input] se consumió entero.
     */
    fun handle(input: ByteBuffer, presentationUs: Long, write: (ByteBuffer, Long) -> Boolean): Boolean {
        if (tailDiscarded && drained) flush() // audio nuevo tras el fin de pista sin seek: la cadena vuelve a empezar
        if (anchorUs == UNSET) anchorUs = presentationUs
        if (!retrying) {
            val expectedUs = anchorUs + consumed * MICROS / inRate
            if (abs(presentationUs - expectedUs) > DISCONTINUITY_US) anchorUs += presentationUs - expectedUs
        }
        val send: (ByteBuffer) -> Boolean = { slice -> feed(slice, write) }
        val done = deliver(write) && (trim?.process(input, send) ?: send(input))
        retrying = !done
        return done
    }

    /** Conserva el filtro y su cola. Solo desplaza la referencia de las muestras posteriores al solapamiento. */
    fun reanchor(presentationUs: Long) {
        if (anchorUs != UNSET) anchorUs = presentationUs - consumed * MICROS / inRate
    }

    /** Bloques de hasta [BLOCK_FRAMES] fotogramas mientras el destino acepte lo anterior. */
    private fun feed(slice: ByteBuffer, write: (ByteBuffer, Long) -> Boolean): Boolean {
        while (slice.remaining() >= inFrameBytes) {
            if (!deliver(write)) return false
            val frames = min(slice.remaining() / inFrameBytes, BLOCK_FRAMES)
            val source = slice.duplicate()
            source.limit(source.position() + frames * inFrameBytes)
            staging.clear()
            staging.put(source)
            staging.flip()
            stage { chain.process(staging, it) }
            slice.position(slice.position() + frames * inFrameBytes)
            consumed += frames
        }
        deliver(write)
        return true
    }

    private inline fun stage(fill: (ByteBuffer) -> Int) {
        pending.clear()
        pendingUs = anchorUs + produced * MICROS / outRate
        produced += fill(pending)
        pending.flip()
    }

    private fun deliver(write: (ByteBuffer, Long) -> Boolean): Boolean =
        !pending.hasRemaining() || write(pending, pendingUs)

    /**
     * Fin de pista: descarta el relleno del codificador y saca las colas del SRC y del limitador. Se llama en cada
     * vuelta del renderer; `true` cuando todo llegó al destino.
     */
    fun drain(write: (ByteBuffer, Long) -> Boolean): Boolean {
        if (!tailDiscarded) {
            trim?.discardTail()
            tailDiscarded = true
            if (anchorUs == UNSET) drained = true
        }
        while (deliver(write)) {
            if (drained) return true
            var frames = 0
            stage { out -> chain.drain(out).also { frames = it } }
            if (frames == 0) drained = true
        }
        return false
    }

    val hasPending: Boolean get() = pending.hasRemaining() || (tailDiscarded && !drained)
    val canContinue: Boolean get() = !tailDiscarded

    /** Descarta solo el relleno de la pista anterior y conserva el reloj y la cola del SRC. */
    fun continueWith(encoderDelay: Int, encoderPadding: Int) {
        trim?.discardTail()
        padding = encoderPadding
        trim = newTrim(encoderDelay)
    }

    /** Seek: sin colas ni retardo inicial (como `TrimmingAudioProcessor` tras un `flush`). */
    fun flush() {
        chain.reset()
        pending.clear().limit(0)
        trim = newTrim(0)
        anchorUs = UNSET
        consumed = 0
        produced = 0
        drained = false
        tailDiscarded = false
        retrying = false
    }

    override fun close() = chain.close()

    private companion object {
        const val BLOCK_FRAMES = 1024
        const val MICROS = 1_000_000L
        const val DISCONTINUITY_US = 200_000L
        const val UNSET = Long.MIN_VALUE
    }
}
