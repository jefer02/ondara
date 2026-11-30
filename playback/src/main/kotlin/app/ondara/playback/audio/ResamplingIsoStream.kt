package app.ondara.playback.audio

import app.ondara.core.dsp.DspChainConfig
import app.ondara.core.dsp.NativeDspChain
import app.ondara.core.usbaudio.IsoStream
import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.IsoStreamStats
import java.nio.ByteBuffer
import kotlin.math.min

/** Lo que el re-muestreador necesita de la cadena DSP (en producción, [NativeDspChain]; en tests, un doble). */
internal interface DspPort : AutoCloseable {
    /** Consume toda la entrada y escribe la salida; avanza ambas posiciones. Devuelve fotogramas escritos. */
    fun process(input: ByteBuffer, output: ByteBuffer): Int

    /** Saca las colas al terminar; 0 cuando no queda nada. */
    fun drain(output: ByteBuffer): Int

    fun reset()

    companion object {
        /** La cadena nativa configurada, o `null` si la biblioteca no está o rechaza la configuración. */
        fun native(config: DspChainConfig): DspPort? {
            if (!NativeDspChain.isAvailable) return null
            val chain = NativeDspChain()
            if (!chain.configure(config)) {
                chain.close()
                return null
            }
            return object : DspPort {
                override fun process(input: ByteBuffer, output: ByteBuffer) = chain.process(input, output)
                override fun drain(output: ByteBuffer) = chain.drain(output)
                override fun reset() = chain.reset()
                override fun close() = chain.close()
            }
        }
    }
}

/**
 * Ruta PROCESSED del controlador propio (principio 3: una sola conversión, la de Ondara). Recibe PCM de la fuente,
 * lo pasa por [chain] (libsoxr VHQ, limitador true-peak, dither TPDF) hasta el formato exacto del DAC y lo escribe en
 * [inner], el flujo isócrono real.
 *
 * Para que el sink no cambie, la posición ([playedFrames]) se informa en fotogramas **de la fuente**: la del DAC
 * escalada por `inRate / outRate`, y exactamente lo consumido cuando [drain] terminó y sonó todo. La latencia del SRC
 * (unos ms) solo desplaza esa estimación.
 *
 * Confinado al hilo de Media3 (la cadena es de un solo hilo); el hilo USB solo ve [inner]. Sin asignaciones tras
 * construirse. O(n·t) por bloque.
 */
internal class ResamplingIsoStream(
    private val inner: IsoStream,
    private val chain: DspPort,
    private val inFrameBytes: Int,
    private val outFrameBytes: Int,
    private val inRate: Int,
    private val outRate: Int,
) : IsoStream {
    private val staging = ByteBuffer.allocateDirect(BLOCK_FRAMES * inFrameBytes)
    private val pending = ByteBuffer.allocateDirect(outputFrames(BLOCK_FRAMES) * outFrameBytes).apply { limit(0) }
    private var consumed = 0L
    private var produced = 0L
    private var drained = false

    /** Punto de anclaje de la estimación de posición (tras un drenaje la cadena vuelve a empezar). */
    private var baseConsumed = 0L
    private var baseProduced = 0L

    private fun outputFrames(input: Int) = ((input.toLong() * outRate + inRate - 1) / inRate).toInt() + 1

    /** El flujo interno ya está arrancado por la sesión. */
    override fun start(config: IsoStreamConfig): Boolean = true

    /** Acepta bloques enteros de la fuente mientras el anillo USB admita su salida. Avanza [data]. */
    override fun write(data: ByteBuffer): Int {
        var accepted = 0
        while (flushPending()) {
            if (drained) restartAfterDrain()
            val frames = min(data.remaining() / inFrameBytes, BLOCK_FRAMES)
            if (frames == 0) break
            val bytes = frames * inFrameBytes
            staging.clear()
            val source = data.duplicate()
            source.limit(source.position() + bytes)
            staging.put(source)
            staging.flip()
            pending.clear()
            chain.process(staging, pending)
            pending.flip()
            data.position(data.position() + bytes)
            consumed += frames
            accepted += bytes
        }
        return accepted
    }

    /** Entrega al DAC lo procesado que quedó pendiente. `true` si ya no queda nada. */
    private fun flushPending(): Boolean {
        if (!pending.hasRemaining()) return true
        val bytes = inner.write(pending.duplicate())
        pending.position(pending.position() + bytes)
        produced += bytes / outFrameBytes
        return !pending.hasRemaining()
    }

    /**
     * Fin de pista: saca las colas del SRC y del limitador. Se llama repetidamente (el anillo puede estar lleno);
     * `true` cuando todo llegó al anillo USB.
     */
    fun drain(): Boolean {
        while (flushPending()) {
            if (drained) return true
            pending.clear()
            val frames = chain.drain(pending)
            pending.flip()
            if (frames == 0) drained = true
        }
        return false
    }

    /** Tras un drenaje completo (discontinuidad sin `flush`), la cadena admite audio nuevo. */
    private fun restartAfterDrain() {
        chain.reset()
        drained = false
        baseConsumed = consumed
        baseProduced = produced
    }

    /**
     * Fotogramas de la fuente que ya sonaron. Todo lo consumido solo cuando la cola drenada sonó entera; antes, la
     * estimación por el cociente de frecuencias se queda por debajo para que el sink no dé la pista por terminada.
     */
    override fun playedFrames(): Long {
        val dac = inner.playedFrames()
        if (drained && !pending.hasRemaining() && dac >= produced) return consumed
        val estimate = baseConsumed + (dac - baseProduced).coerceAtLeast(0) * inRate / outRate
        return min(consumed - 1, estimate).coerceAtLeast(baseConsumed)
    }

    override fun bufferedBytes(): Int = inner.bufferedBytes()
    override fun pause() = inner.pause()
    override fun resume() = inner.resume()
    override fun isFailed(): Boolean = inner.isFailed()
    override fun stats(): IsoStreamStats = inner.stats()

    override fun flush() {
        inner.flush()
        chain.reset()
        pending.clear().limit(0)
        consumed = 0
        produced = 0
        drained = false
        baseConsumed = 0
        baseProduced = 0
    }

    override fun close() {
        try {
            inner.close()
        } finally {
            chain.close()
        }
    }

    private companion object {
        const val BLOCK_FRAMES = 1024
    }
}
