package app.ondara.feature.player

import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.model.UserSettings
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PlayerGeometryTest {
    @Test fun `por defecto se usa el layout del tema activo`() {
        assertEquals(PlayerLayout.CINEMATIC, resolvePlayerLayout(UserSettings(), theme("ondara")))
        assertEquals(PlayerLayout.IMMERSIVE, resolvePlayerLayout(UserSettings(), theme("cupertino")))
        assertEquals(PlayerLayout.VINYL, resolvePlayerLayout(UserSettings(), theme("vinilo")))
    }

    @Test fun `tema y valores desconocidos conservan el tema`() {
        val cupertino = theme("cupertino")
        listOf(UserSettings.PLAYER_LAYOUT_THEME, "futuro").forEach { value ->
            val settings = UserSettings(playerLayoutByTheme = mapOf("cupertino" to value))
            assertEquals(PlayerLayout.IMMERSIVE, resolvePlayerLayout(settings, cupertino))
        }
    }

    @Test fun `elegir Cine para Cupertino conserva el layout de Vinilo`() {
        val settings = UserSettings(themeId = "cupertino", playerLayoutByTheme = mapOf("cupertino" to "CINEMATIC"))
        assertEquals(PlayerLayout.CINEMATIC, resolvePlayerLayout(settings, theme("cupertino")))
        assertEquals(PlayerLayout.VINYL, resolvePlayerLayout(settings, theme("vinilo")))
    }

    private fun theme(id: String) = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/$id.json").readText())

    @Test fun `crop conserva proporcion en ambas orientaciones`() {
        assertEquals(4f to 1f, centerCropScale(200, 100, 100, 200))
        assertEquals(1f to 4f, centerCropScale(100, 200, 200, 100))
        assertEquals(1f to 1f, centerCropScale(0, 0, 100, 200))
        assertEquals(1f to 1f, centerCropScale(100, 100, 100, 100))
    }

    @Test fun `doble toque salta diez segundos segun la mitad`() {
        assertEquals(-10_000L, doubleTapDelta(49f, 100f))
        assertEquals(10_000L, doubleTapDelta(50f, 100f))
    }
}
