package app.ondara.core.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SoftBlurTest {
    @Test fun conservaUniformesInclusoEnBordesImpares() {
        for (color in listOf(0, -1, 0x81336699.toInt())) {
            for (width in listOf(1, 7, 64)) {
                val src = IntArray(width * 9) { color }
                assertTrue(dualKawase(src, width, 9).all { it == color })
            }
        }
    }

    @Test fun conservaLaEnergiaDelDameroSinMezclarCanales() {
        val src = IntArray(64 * 64) { if ((it / 64 + it % 64) % 2 == 0) 0xffff00ff.toInt() else 0xff000000.toInt() }
        val dst = dualKawase(src, 64, 64)
        assertTrue(dst.all { it == 0xff800080.toInt() })
        assertEquals(src.sumOf { it and 255 }.toDouble(), dst.sumOf { it and 255 }.toDouble(), dst.size * 0.5)
    }
}
