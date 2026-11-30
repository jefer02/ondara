package app.ondara.playback.audio

import app.ondara.core.usbaudio.CanonicalPcmHash
import app.ondara.core.usbaudio.IsoStream
import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.IsoStreamStats
import java.nio.ByteBuffer
import kotlin.experimental.xor

/**
 * Endpoint USB simulado: guarda lo que escribe el sink y, en [send], hace lo que el hilo USB nativo con cada URB
 * (`iso_stream.cpp`): hashea con la forma canónica, cumple los puntos de control y solo después suma la posición.
 * Permite simular una URB con error (se cuenta, no se hashea) o un bit cambiado en el camino.
 */
internal class HashingIsoStream(private val defaultHashBits: Int = 0) : IsoStream {
    var config: IsoStreamConfig? = null
    private var hash: CanonicalPcmHash? = null
    private val ring = ArrayDeque<Byte>()
    private var played = 0L
    private var target = NO_CHECKPOINT
    private var checkpointFrames = 0L
    private var checkpointHash = 0L
    var closed = false

    override fun start(config: IsoStreamConfig): Boolean {
        val bits = config.hashValidBits.takeIf { it != 0 } ?: defaultHashBits
        this.config = config
        hash = bits.takeIf { it != 0 }?.let { CanonicalPcmHash(config.containerBytes, it, config.frameBytes / config.containerBytes) }
        checkpointHash = hash?.hashValue() ?: 0
        return true
    }

    override fun write(data: ByteBuffer): Int {
        val bytes = data.remaining()
        repeat(bytes) { ring.addLast(data.get()) }
        return bytes
    }

    override fun requestCheckpoint(frames: Long) {
        target = frames
    }

    /**
     * Envía [frames] fotogramas del anillo. [urbError]: la URB vuelve con error (no se hashea). [flipBit]: cambia el
     * bit más alto de la primera muestra en el camino (lo que haría un SRC o un volumen ocultos).
     */
    fun send(frames: Int = Int.MAX_VALUE, urbError: Boolean = false, flipBit: Boolean = false) {
        val frameBytes = checkNotNull(config).frameBytes
        val count = minOf(frames, ring.size / frameBytes)
        var flip = flipBit
        repeat(count) {
            val frame = ByteArray(frameBytes) { ring.removeFirst() }
            if (flip) {
                val top = checkNotNull(config).containerBytes - 1
                frame[top] = frame[top] xor TOP_BIT
                flip = false
            }
            hash?.takeUnless { urbError }?.let { h ->
                h.update(frame)
                publishIfReached(h)
            }
        }
        hash?.let(::publishIfReached)
        played += count
    }

    private fun publishIfReached(h: CanonicalPcmHash) {
        if (target != h.hashedFrames()) return
        checkpointFrames = target
        checkpointHash = h.hashValue()
        target = NO_CHECKPOINT
    }

    override fun bufferedBytes() = ring.size
    override fun playedFrames() = played
    override fun pause() = Unit
    override fun resume() = Unit
    override fun flush() {
        ring.clear()
        played = 0
    }

    override fun stats() = IsoStreamStats(
        hashValue = hash?.hashValue() ?: 0,
        hashedFrames = hash?.hashedFrames() ?: 0,
        checkpointFrames = checkpointFrames,
        checkpointHash = checkpointHash,
    )

    override fun close() {
        closed = true
    }

    private companion object {
        const val NO_CHECKPOINT = -1L
        const val TOP_BIT: Byte = 0x40
    }
}
