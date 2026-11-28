package app.ondara.core.designsystem.theme

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class AppearanceTest {
    private fun theme(id: String) = ThemeJson.decode(File("src/main/assets/themes/$id.json").readText())

    @Test
    fun `Ondara tiene version clara y la apariencia la elige`() {
        val ondara = theme("ondara")
        assertNotNull(ondara.colors.light)
        assertEquals(ColorMode.DARK, ondara.colors.mode)
        assertEquals(ColorMode.LIGHT, ondara.withAppearance("LIGHT").colors.mode)
        assertEquals(ColorMode.SYSTEM, ondara.withAppearance("SYSTEM").colors.mode)
        assertSame(ondara, ondara.withAppearance("THEME"))
        assertSame(ondara, ondara.withAppearance("DARK"))
    }

    @Test
    fun `los temas sin paleta clara no cambian`() {
        val neon = theme("neon")
        if (neon.colors.light == null) assertSame(neon, neon.withAppearance("LIGHT"))
    }

    @Test
    fun `la paleta clara de Ondara cumple contraste AA`() {
        val light = theme("ondara").colors.light!!
        fun ratio(a: String, b: String) = ColorMath.contrast(ColorMath.parseHex(a), ColorMath.parseHex(b))
        assertTrue(ratio(light.onBackground, light.background) >= 7.0)
        assertTrue(ratio(light.onMuted, light.background) >= 4.5)
        assertTrue(ratio(light.accent, light.background) >= 4.5, "acento ${ratio(light.accent, light.background)}")
        assertTrue(ratio(light.onAccent, light.accent) >= 4.5)
    }
}
