package app.ondara.core.dsp

import java.nio.ByteBuffer

/**
 * DSD → PCM float a [OUTPUT_RATE] Hz (ver `dsd_to_pcm.h`): para las rutas que no pueden llevar DSD. La entrada son
 * fotogramas DoP v1.1 en PCM de 24 bits empaquetado LE; el marcador se ignora. Confinado a un hilo. O(n·t).
 */
class NativeDsdToPcm private constructor(private var handle: Long, private val channels: Int) : AutoCloseable {
    /** Convierte todos los fotogramas DoP de [input] y escribe float en [output]; avanza ambos. */
    fun process(input: ByteBuffer, output: ByteBuffer): Int {
        check(handle != 0L)
        require(input.isDirect && output.isDirect && !output.isReadOnly)
        val frames = input.remaining() / (channels * DOP_BYTES)
        val capacity = output.remaining() / (channels * Float.SIZE_BYTES)
        require(nativeMaxOutput(handle, frames) <= capacity) { "Búfer de salida insuficiente" }
        val n = nativeProcess(handle, input, input.position(), frames, output, output.position(), capacity)
        check(n >= 0)
        input.position(input.position() + frames * channels * DOP_BYTES)
        output.position(output.position() + n * channels * Float.SIZE_BYTES)
        return n
    }

    fun reset() { if (handle != 0L) nativeReset(handle) }

    override fun close() {
        if (handle != 0L) nativeDelete(handle)
        handle = 0L
    }

    private external fun nativeProcess(h: Long, i: ByteBuffer, pos: Int, n: Int, o: ByteBuffer, offset: Int, cap: Int): Int
    private external fun nativeMaxOutput(h: Long, frames: Int): Int
    private external fun nativeReset(h: Long)
    private external fun nativeDelete(h: Long)

    companion object {
        const val OUTPUT_RATE = 88_200
        private const val DOP_BYTES = 3

        /** `null` si la biblioteca no está o la frecuencia DSD no es 2 822 400 · 2^k. */
        fun create(channels: Int, dsdRate: Int): NativeDsdToPcm? {
            if (!NativeDspChain.isAvailable) return null
            val handle = nativeCreate(channels, dsdRate)
            return if (handle == 0L) null else NativeDsdToPcm(handle, channels)
        }

        @JvmStatic private external fun nativeCreate(channels: Int, dsdRate: Int): Long
    }
}
