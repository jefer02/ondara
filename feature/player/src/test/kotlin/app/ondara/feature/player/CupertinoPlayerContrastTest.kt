package app.ondara.feature.player

import androidx.compose.ui.graphics.toArgb
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.CupertinoPlayerTokens
import app.ondara.core.designsystem.theme.ThemeJson
import java.io.File
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CupertinoPlayerContrastTest {
    @Test
    fun `tiempos y controles alcanzan AA sobre una portada blanca`() {
        val tokens = CupertinoPlayerTokens
        // Una portada blanca saturada sigue siendo blanca antes de componer ambas capas.
        val artwork = ColorMath.composite(
            tokens.foreground.copy(alpha = tokens.artworkOpacity).toArgb(),
            tokens.backdropBase.toArgb(),
        )
        val backdrop = ColorMath.composite(tokens.scrim.toArgb(), artwork)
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
}
