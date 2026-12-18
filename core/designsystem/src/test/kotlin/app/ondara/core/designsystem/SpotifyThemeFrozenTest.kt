package app.ondara.core.designsystem

import app.ondara.core.designsystem.theme.BackgroundStyle
import app.ondara.core.designsystem.theme.ColorMode
import app.ondara.core.designsystem.theme.ColorTokens
import app.ondara.core.designsystem.theme.FontToken
import app.ondara.core.designsystem.theme.ListStyle
import app.ondara.core.designsystem.theme.MaterialTokens
import app.ondara.core.designsystem.theme.MotionTokens
import app.ondara.core.designsystem.theme.NavStyle
import app.ondara.core.designsystem.theme.Palette
import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.designsystem.theme.ShapeTokens
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.ThemeSpec
import app.ondara.core.designsystem.theme.TypographyTokens
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Congela el aspecto del tema Spotify (ver `docs/TEMA-SPOTIFY.md`): la funcionalidad puede crecer,
 * pero colores, tipografía, formas, materiales, movimiento y layout no cambian por accidente.
 *
 * Si un cambio de diseño es intencionado, actualiza `esperado` en el mismo PR y explícalo.
 */
class SpotifyThemeFrozenTest {
    private val themes: List<ThemeSpec> =
        File("src/main/assets/themes").listFiles { f -> f.extension == "json" }!!.map { ThemeJson.decode(it.readText()) }

    private val esperado = ThemeSpec(
        id = "spotify",
        name = "Spotify",
        description = "Negro, verde y esquinas rectas. El verde de las listas de reproducción.",
        colors = ColorTokens(
            mode = ColorMode.DARK,
            dynamic = false,
            dark = Palette(
                background = "#121212",
                surface = "#181818",
                surfaceHigh = "#242424",
                onBackground = "#FFFFFF",
                onMuted = "#A7A7A7",
                accent = "#1ED760",
                onAccent = "#000000",
                outline = "#333333",
                error = "#F15E6C",
            ),
        ),
        typography = TypographyTokens(
            display = FontToken.INTER,
            body = FontToken.INTER,
            mono = FontToken.MONO,
            displayWeight = 700,
            titleWeight = 700,
            bodyWeight = 400,
            scale = 0.98f,
            displayTracking = -0.02f,
            uppercaseLabels = false,
        ),
        shapes = ShapeTokens(small = 4, medium = 6, large = 10, artwork = 4, squircle = false, pillControls = true),
        materials = MaterialTokens(blur = 0, surfaceOpacity = 1f, saturation = 1f, hairline = false, noise = 0f),
        motion = MotionTokens(
            stiffness = 420f,
            dampingRatio = 0.9f,
            fastMs = 120,
            mediumMs = 250,
            slowMs = 400,
            pressScale = 0.97f,
            staggerMs = 20,
        ),
        playerLayout = PlayerLayout.IMMERSIVE,
        navigation = NavStyle.BOTTOM_BAR,
        background = BackgroundStyle.SOLID,
        list = ListStyle.PLAIN,
        spotifyChrome = true,
    )

    @Test
    fun `el tema Spotify conserva exactamente su aspecto`() {
        assertEquals(esperado, themes.single { it.id == "spotify" })
    }

    @Test
    fun `solo el tema Spotify usa el chrome de Spotify`() {
        assertEquals(setOf("spotify"), themes.filter { it.spotifyChrome }.map { it.id }.toSet())
    }

    @Test
    fun `el tema Spotify sigue siendo oscuro y sin paleta clara`() {
        val spotify = themes.single { it.id == "spotify" }
        assertEquals(ColorMode.DARK, spotify.colors.mode)
        assertEquals(false, spotify.colors.dynamic)
        assertNull(spotify.colors.light)
    }
}
