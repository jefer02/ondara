package app.ondara.core.usbdriver

import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.IsoStreamStats
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer

class NativeIsoStreamTest {
    private val config = IsoStreamConfig(
        fd = 1,
        endpoint = 1,
        maxPacketBytes = 196,
        highSpeed = false,
        interval = 1,
        sampleRateHz = 48_000,
        frameBytes = 4,
    )

    @Test
    fun `la carga es perezosa y el fallo se conserva aunque se reintente`() {
        var attempts = 0
        val stream = NativeIsoStream(8, 2) {
            attempts++
            throw UnsatisfiedLinkError("Biblioteca ausente")
        }

        assertEquals(0, attempts)
        assertFalse(stream.isFailed())
        assertFalse(stream.start(config))
        assertTrue(stream.isFailed())
        assertEquals("Biblioteca ausente", stream.lastError())
        assertFalse(stream.start(config))
        assertEquals(1, attempts)
    }

    @Test
    fun `sin biblioteca las operaciones son seguras y no consumen PCM`() {
        val stream = NativeIsoStream(8, 2) { throw UnsatisfiedLinkError() }
        assertFalse(stream.start(config))

        val direct = ByteBuffer.allocateDirect(16).apply { position(4) }
        val heap = ByteBuffer.allocate(16).apply { position(4) }
        assertEquals(0, stream.write(direct))
        assertEquals(0, stream.write(heap))
        assertEquals(4, direct.position())
        assertEquals(4, heap.position())
        assertEquals(0, stream.bufferedBytes())
        assertEquals(0L, stream.playedFrames())
        assertEquals(IsoStreamStats(), stream.stats())

        stream.pause()
        stream.flush()
        stream.resume()
        stream.close()
        stream.close()
    }
}
