package app.ondara.feature.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.CupertinoPlayerTokens
import app.ondara.core.designsystem.theme.ThemeJson
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CupertinoPlayerContrastTest {
    @Test
    fun `tiempos y controles alcanzan AA sobre una portada blanca`() {
        val tokens = CupertinoPlayerTokens
        // Portada blanca: el velo adaptativo sube lo justo para AA.
        val white = tokens.foreground
        val alpha = tokens.scrimAlpha(white, white)
        val backdrop = ColorMath.composite(tokens.backdropBase.copy(alpha = alpha).toArgb(), white.toArgb())
        val theme = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/cupertino.json").readText())
        val accents = listOfNotNull(theme.colors.dark.accent, theme.colors.light?.accent).map {
            ColorMath.ensureContrast(ColorMath.parseHex(it), tokens.lightestBackground.toArgb())
        }
        val foregrounds = listOf(tokens.foreground.toArgb(), tokens.muted.toArgb(), tokens.progress.toArgb())
        (foregrounds + accents).forEach { color ->
            val contrast = ColorMath.contrast(ColorMath.composite(color, backdrop), backdrop)
            assertTrue(contrast >= ColorMath.AA_TEXT, "${color.toUInt().toString(16)} sobre ${ColorMath.toHex(backdrop)}: $contrast")
        }
    }

    @Test
    fun `una portada oscura o colorida conserva el velo suave`() {
        val tokens = CupertinoPlayerTokens
        assertEquals(tokens.minScrim, tokens.scrimAlpha(Color(0xFF1B2A4A), Color(0xFF3A1F5C)))
        assertEquals(tokens.minScrim, tokens.scrimAlpha(Color(0xFFB0302A), Color(0xFF7A1A40)))
        assertTrue(tokens.scrimAlpha(Color.White, Color.White) > 0.5f)
    }
}
