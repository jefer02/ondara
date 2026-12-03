package app.ondara.core.usbaudio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CanonicalPcmHashTest {
    @Test fun `vector de libxxhash compartido con C++ incluso entre bytes de muestra`() {
        val samples = listOf(-32768, -1, 0, 1, 32767, -12345, 12345, 89, -90, 61, -61)
        for (bits in listOf(16, 24)) for (container in listOf(3, 4)) {
            val hash = CanonicalPcmHash(container, bits, 2)
            for (sample in samples) {
                val packed = sample shl (8 * container - bits)
                repeat(container) { hash.update(byteArrayOf((packed shr (8 * it)).toByte())) }
            }
            assertEquals(0xc40a0c0bd43cba01uL.toLong(), hash.hashValue())
            assertEquals(5L, hash.hashedFrames())
            hash.reset()
            assertEquals(0xef46db3751d8e999uL.toLong(), hash.hashValue())
        }
    }
}
