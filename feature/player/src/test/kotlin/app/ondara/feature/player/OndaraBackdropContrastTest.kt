package app.ondara.feature.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import app.ondara.core.designsystem.theme.ColorMath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OndaraBackdropContrastTest {
    private val tone = Color(0xFF1B2A4A)
    private val base = Color(ColorMath.darkenedForWhite(tone.toArgb(), BACKDROP_TEXT_ALPHA))

    @Test
    fun `el texto blanco atenuado alcanza AA sobre una portada blanca`() {
        val alpha = ondaraBackdropScrim(base, listOf(Color.White, Color(0xFFF2EEE8)))
        val backdrop = base.copy(alpha = alpha).compositeOver(Color.White)
        val text = Color.White.copy(alpha = BACKDROP_TEXT_ALPHA).compositeOver(backdrop)
        assertTrue(ColorMath.contrast(text.toArgb(), backdrop.toArgb()) >= ColorMath.AA_TEXT)
    }

    @Test
    fun `una portada oscura deja ver sus colores con el velo mínimo`() {
        assertEquals(BACKDROP_MIN_SCRIM, ondaraBackdropScrim(base, listOf(Color(0xFF1B2A4A), Color(0xFF3A1F5C))))
        assertTrue(ondaraBackdropScrim(base, listOf(Color.White)) > BACKDROP_MIN_SCRIM)
    }
}
