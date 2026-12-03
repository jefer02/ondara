package app.ondara.playback.audio

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DsdContainerTest {
    private class ArraySource(private val bytes: ByteArray) : DsdSource {
        override var position = 0L
        override fun readFully(target: ByteArray, offset: Int, length: Int) {
            if (position + length > bytes.size) throw EOFException()
            System.arraycopy(bytes, position.toInt(), target, offset, length)
            position += length
        }
        override fun skip(bytes: Long) { position += bytes }
    }

    /** DSF estéreo DSD64 con bloques de [block] bytes; canal c, byte i = [byteAt]. */
    private fun dsf(block: Int, bytesPerChannel: Int, lsbFirst: Boolean, byteAt: (Int, Int) -> Int): ByteArray {
        val groups = (bytesPerChannel + block - 1) / block
        val data = ByteArray(groups * 2 * block)
        for (c in 0 until 2) for (i in 0 until bytesPerChannel) data[(i / block) * 2 * block + c * block + i % block] = byteAt(c, i).toByte()
        val header = ByteBuffer.allocate(28 + 52 + 12).order(ByteOrder.LITTLE_ENDIAN)
        header.put("DSD ".toByteArray()).putLong(28).putLong(92L + data.size).putLong(0)
        header.put("fmt ".toByteArray()).putLong(52).putInt(1).putInt(0).putInt(2).putInt(2).putInt(2_822_400)
            .putInt(if (lsbFirst) 1 else 8).putLong(bytesPerChannel * 8L).putInt(block).putInt(0)
        header.put("data".toByteArray()).putLong(12L + data.size)
        return header.array() + data
    }

    /** DFF estéreo DSD64 con un trozo de comentario que hay que saltar; bytes intercalados por canal. */
    private fun dff(bytesPerChannel: Int, compression: String = "DSD ", byteAt: (Int, Int) -> Int): ByteArray {
        val out = ByteArrayOutputStream()
        fun chunk(id: String, body: ByteArray) {
            out.write(id.toByteArray())
            out.write(ByteBuffer.allocate(8).putLong(body.size.toLong()).array())
            out.write(body)
            if (body.size % 2 == 1) out.write(0)
        }
        fun sub(id: String, body: ByteArray) = id.toByteArray() + ByteBuffer.allocate(8).putLong(body.size.toLong()).array() + body
        val prop = "SND ".toByteArray() +
            sub("FS  ", ByteBuffer.allocate(4).putInt(2_822_400).array()) +
            sub("CHNL", byteArrayOf(0, 2) + "SLFTSRGT".toByteArray()) +
            sub("CMPR", compression.toByteArray() + byteArrayOf(0))
        val data = ByteArray(bytesPerChannel * 2) { byteAt(it % 2, it / 2).toByte() }
        out.write("FRM8".toByteArray())
        out.write(ByteArray(8))
        out.write("DSD ".toByteArray())
        chunk("FVER", byteArrayOf(1, 5, 0, 0))
        chunk("PROP", prop)
        chunk("COMT", ByteArray(5))
        chunk(if (compression == "DSD ") "DSD " else "DST ", data)
        return out.toByteArray()
    }

    private fun frames(info: DsdInfo, file: ByteArray, frames: Int, first: Long = 0): ByteArray {
        val raw = file.copyOfRange(info.dataStart.toInt(), file.size)
        return ByteArray(frames * info.channels * 3).also { DsdContainer.pack(info, raw, frames, first, it) }
    }

    @Test
    fun `DSF MSB primero da DoP v1_1 con marcadores alternos y orden antiguo-nuevo`() {
        val file = dsf(block = 16, bytesPerChannel = 32, lsbFirst = false) { c, i -> c * 0x80 + i }
        assertTrue(DsdContainer.sniff(file.copyOf(16)))
        val info = DsdContainer.parse(ArraySource(file))
        assertEquals(2, info.channels)
        assertEquals(176_400, info.dopRate)
        assertEquals(16L, info.totalFrames)
        assertEquals(8, info.unitFrames)
        val dop = frames(info, file, 3)
        // Fotograma 0, canal 0: bytes 0 (antiguo) y 1 (nuevo); en LE: nuevo, antiguo, marcador.
        assertArrayEquals(byteArrayOf(1, 0, 0x05, 0x81.toByte(), 0x80.toByte(), 0x05), dop.copyOfRange(0, 6))
        assertArrayEquals(byteArrayOf(3, 2, 0xFA.toByte(), 0x83.toByte(), 0x82.toByte(), 0xFA.toByte()), dop.copyOfRange(6, 12))
        assertEquals(0x05.toByte(), dop[14])
    }

    @Test
    fun `DSF LSB primero invierte los bits de cada byte`() {
        val file = dsf(block = 16, bytesPerChannel = 16, lsbFirst = true) { _, i -> if (i == 0) 0x01 else 0x80 }
        val info = DsdContainer.parse(ArraySource(file))
        assertTrue(info.lsbFirst)
        val dop = frames(info, file, 1)
        assertEquals(0x01.toByte(), dop[0]) // byte nuevo 0x80 invertido
        assertEquals(0x80.toByte(), dop[1]) // byte antiguo 0x01 invertido
    }

    @Test
    fun `DFF salta trozos desconocidos y desentrelaza los canales`() {
        val file = dff(bytesPerChannel = 8) { c, i -> (c shl 4) or i }
        assertTrue(DsdContainer.sniff(file.copyOf(16)))
        val info = DsdContainer.parse(ArraySource(file))
        assertFalse(info.dsf)
        assertEquals(2, info.channels)
        assertEquals(4L, info.totalFrames)
        val dop = frames(info, file, 2, first = 1)
        assertArrayEquals(byteArrayOf(1, 0, 0xFA.toByte(), 0x11, 0x10, 0xFA.toByte()), dop.copyOfRange(0, 6))
        assertArrayEquals(byteArrayOf(3, 2, 0x05, 0x13, 0x12, 0x05), dop.copyOfRange(6, 12))
    }

    @Test
    fun `DFF con DST y archivos que no son DSD se rechazan`() {
        assertThrows(IOException::class.java) { DsdContainer.parse(ArraySource(dff(8, compression = "DST ") { _, _ -> 0 })) }
        assertFalse(DsdContainer.sniff("RIFF....WAVEfmt ".toByteArray()))
    }

    @Test
    fun `buscar cae en el principio de la unidad que contiene el instante`() {
        val info = DsdInfo(true, 2, 2_822_400, false, 92, 4096L * 2 * 10, 4096, 4096L * 8 * 10)
        assertEquals(2048, info.unitFrames)
        val (position, frame) = info.seekUnit(20_000) // 3528 fotogramas → unidad 1
        assertEquals(92L + 8192, position)
        assertEquals(2048L, frame)
        assertEquals(2048L, info.frameAt(position))
    }
}
