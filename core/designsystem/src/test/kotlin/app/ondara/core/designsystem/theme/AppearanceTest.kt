package app.ondara.core.designsystem.theme

import androidx.compose.animation.core.SnapSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import app.ondara.core.designsystem.component.BRAND_DARK_NAV_HIGHLIGHT_ALPHA
import app.ondara.core.designsystem.component.BrandDarkBackgroundBottom
import app.ondara.core.designsystem.component.BrandDarkBackgroundTop
import app.ondara.core.designsystem.component.BrandDarkCardSurface
import app.ondara.core.designsystem.component.BrandDarkFloatingSurface
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class AppearanceTest {
    private fun theme(id: String) = ThemeJson.decode(File("src/main/assets/themes/$id.json").readText())

    @Test
    fun `los tokens limitan el movimiento segun el nivel visual`() {
        val motion = theme("ondara").motion.resolve(reduced = false)
        val reduced = motion.copy(reduced = true)
        assertEquals(950, (motion.lyricRecenter<Float>() as TweenSpec).durationMillis)
        assertEquals(1150, (motion.heroSlide<Float>() as TweenSpec).durationMillis)
        assertEquals(.82f, (motion.lyricsPage(open = true) as SpringSpec).dampingRatio)
        assertEquals(280f, (motion.lyricsPage(open = false) as SpringSpec).stiffness)
        assertEquals(700f, (motion.tabSelection<Float>() as SpringSpec).stiffness)
        assertEquals(320f, (motion.tabSelection<Float>(leading = false) as SpringSpec).stiffness)
        assertEquals(80f, (motion.playerSettle<Float>(lite = false) as SpringSpec).stiffness)
        assertEquals(480, (motion.playerSettle<Float>(lite = true) as TweenSpec).durationMillis)
        assertEquals(360, motion.staggerDelay(20, lite = false))
        assertEquals(0, motion.staggerDelay(20, lite = true))
        assertEquals(0, reduced.staggerDelay(20, lite = false))
        assertTrue(reduced.lyricsPage(open = true) is SnapSpec)
        assertTrue(reduced.heroSlide<Float>() is SnapSpec)
        assertTrue(reduced.sheet(lite = false) is SnapSpec)
        assertTrue(reduced.tabPressOut<Float>() is SnapSpec)
    }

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

    @Test
    fun `el fondo y las superficies elevadas de Ondara oscuro cumplen contraste AA`() {
        val dark = theme("ondara").colors.dark
        val accent = Color(ColorMath.parseHex(dark.accent))
        val selected = accent.copy(alpha = BRAND_DARK_NAV_HIGHLIGHT_ALPHA).compositeOver(BrandDarkFloatingSurface)
        val surfaces = listOf(BrandDarkBackgroundTop, BrandDarkBackgroundBottom, BrandDarkCardSurface, BrandDarkFloatingSurface, selected)
        for (surface in surfaces) {
            for (text in listOf(dark.onBackground, dark.onMuted, dark.accent)) {
                val base = surface.toArgb()
                val ratio = ColorMath.contrast(ColorMath.parseHex(text), base)
                assertTrue(ratio >= ColorMath.AA_TEXT, "$text sobre ${ColorMath.toHex(base)}: $ratio")
            }
        }
    }

    @Test
    fun `una portada oscura y apagada produce un tinte casi blanco con el mismo tono`() {
        val light = theme("ondara").colors.light!!
        val tint = ColorMath.lightArtworkTint(ColorMath.parseHex("#35433C"), ColorMath.parseHex(light.background))
        val red = tint shr 16 and 0xFF
        val green = tint shr 8 and 0xFF
        val blue = tint and 0xFF
        // La semisuma del mayor y menor canal da L en HSL. El azul queda a mitad entre ambos.
        assertEquals(0.97, (red + green) / 510.0, 0.002)
        assertTrue(red < blue && blue < green)
        assertEquals((red + green) / 2.0, blue.toDouble(), 1.0)
    }

    @Test
    fun `las portadas casi neutras conservan el neutro de cada superficie`() {
        val light = theme("ondara").colors.light!!
        for (surface in listOf(light.background, light.surface)) {
            val neutral = ColorMath.parseHex(surface)
            for (artwork in listOf("#202020", "#2A302C")) {
                assertEquals(neutral, ColorMath.lightArtworkTint(ColorMath.parseHex(artwork), neutral))
            }
        }
    }

    @Test
    fun `los tintes claros mantienen AA para el texto de Ondara`() {
        val light = theme("ondara").colors.light!!
        val neutral = ColorMath.parseHex(light.background)
        for (artwork in listOf("#FF0000", "#00FF00", "#0000FF", "#FFFF00", "#00FFFF", "#FF00FF", "#35433C", "#000000")) {
            val tint = ColorMath.lightArtworkTint(ColorMath.parseHex(artwork), neutral)
            for (text in listOf(light.onBackground, light.onMuted, light.accent)) {
                val contrast = ColorMath.contrast(ColorMath.parseHex(text), tint)
                assertTrue(contrast >= ColorMath.AA_TEXT, "$artwork con $text: $contrast")
            }
        }
    }
}
