package app.ondara.core.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SoftBlurTest {
    @Test
    fun `un color liso no cambia`() {
        val src = IntArray(16 * 8) { 0xFF336699.toInt() }
        val dst = IntArray(src.size)
        boxBlur(src, dst, 16, 8, 3, horizontal = true)
        assertTrue(dst.all { it == 0xFF336699.toInt() })
        boxBlur(dst, src, 16, 8, 3, horizontal = false)
        assertTrue(src.all { it == 0xFF336699.toInt() })
    }

    @Test
    fun `un punto blanco se reparte en la ventana`() {
        val w = 11
        val src = IntArray(w) { if (it == 5) 0xFFFFFFFF.toInt() else 0xFF000000.toInt() }
        val dst = IntArray(w)
        boxBlur(src, dst, w, 1, 2, horizontal = true)
        // 255 / 5 = 51 en las 5 posiciones centrales, negro fuera.
        assertEquals(0xFF333333.toInt(), dst[3])
        assertEquals(0xFF333333.toInt(), dst[7])
        assertEquals(0xFF000000.toInt(), dst[2])
    }
}
