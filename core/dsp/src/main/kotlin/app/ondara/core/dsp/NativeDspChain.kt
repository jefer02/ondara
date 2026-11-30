package app.ondara.core.dsp

import java.nio.ByteBuffer

/** Instancia confinada al hilo de audio. Búferes directos LE de entrada y salida disjuntos. */
class NativeDspChain : AutoCloseable {
    companion object {
        val isAvailable: Boolean by lazy { runCatching { System.loadLibrary("ondara_dsp") }.isSuccess }
    }

    private var handle = 0L
    private var inputStride = 0
    private var outputStride = 0
    private var channels = 0

    fun configure(config: DspChainConfig): Boolean {
        val i = config.input
        val o = config.output
        if (!isAvailable || i.channels != o.channels || i.isDsd || o.isDsd) return false
        val next = nativeCreate(i.sampleRateHz, o.sampleRateHz, i.channels, i.encoding.nativeCode, i.validBits,
            o.encoding.nativeCode, o.validBits, config.preGainDb, config.volumeDb, config.limiterEnabled,
            config.ceilingDbtp, config.releaseMs, config.dither.nativeCode, config.srcQuality.nativeCode)
        if (next == 0L) return false
        release()
        handle = next
        inputStride = i.frameBytes
        outputStride = o.frameBytes
        channels = i.channels
        return true
    }

    /** O(n·c·t). Avanza ambas posiciones al aceptar el bloque completo. */
    fun process(input: ByteBuffer, output: ByteBuffer): Int {
        check(handle != 0L)
        require(input.remaining() % inputStride == 0)
        return transfer(input, input.remaining() / inputStride, output, false)
    }

    fun processDouble(input: ByteBuffer, frames: Int, output: ByteBuffer): Int =
        transfer(input, frames, output, true)

    private fun transfer(input: ByteBuffer, frames: Int, output: ByteBuffer, doubles: Boolean): Int {
        check(handle != 0L)
        require(input.isDirect && output.isDirect && !output.isReadOnly)
        val stride = if (doubles) channels * Double.SIZE_BYTES else inputStride
        require(frames >= 0 && frames <= input.remaining() / stride)
        val n = nativeProcess(handle, input, input.position(), frames, output, output.position(),
            output.remaining() / outputStride, doubles)
        require(n >= 0) { "Capacidad insuficiente, búferes solapados o cadena en drenaje" }
        input.position(input.position() + frames * stride)
        output.position(output.position() + n * outputStride)
        return n
    }

    fun drain(output: ByteBuffer): Int {
        check(handle != 0L)
        require(output.isDirect && !output.isReadOnly)
        val n = nativeDrain(handle, output, output.position(), output.remaining() / outputStride)
        check(n >= 0)
        output.position(output.position() + n * outputStride)
        return n
    }

    fun setVolumeDb(db: Double) {
        check(handle != 0L)
        require(db.isFinite() && db <= 0)
        nativeVolume(handle, db)
    }

    fun reset() { if (handle != 0L) nativeReset(handle) }
    fun release() {
        if (handle != 0L) nativeDelete(handle)
        handle = 0L
    }
    override fun close() = release()
    val latencyFrames get() = if (handle == 0L) 0 else nativeLatency(handle)
    val alteredSamples get() = handle != 0L && nativeAltered(handle)
    val limiterGainReductionDb get() = if (handle == 0L) 0.0 else nativeReduction(handle)

    @Suppress("LongParameterList") // frontera JNI: un solo cruce al configurar, sin arrays que fijar
    private external fun nativeCreate(ir: Int, or: Int, ch: Int, ie: Int, ib: Int, oe: Int, ob: Int,
        gain: Double, vol: Double, limit: Boolean, ceiling: Double, release: Double, noise: Int, quality: Int): Long
    private external fun nativeProcess(h: Long, i: ByteBuffer, pos: Int, n: Int, o: ByteBuffer, offset: Int,
        cap: Int, doubles: Boolean): Int
    private external fun nativeDrain(h: Long, o: ByteBuffer, offset: Int, cap: Int): Int
    private external fun nativeVolume(h: Long, db: Double)
    private external fun nativeReset(h: Long)
    private external fun nativeDelete(h: Long)
    private external fun nativeLatency(h: Long): Int
    private external fun nativeAltered(h: Long): Boolean
    private external fun nativeReduction(h: Long): Double
}
