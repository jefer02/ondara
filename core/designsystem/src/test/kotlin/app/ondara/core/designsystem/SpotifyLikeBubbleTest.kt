package app.ondara.core.designsystem

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.ondara.core.designsystem.component.SpotifyLikeBubble
import app.ondara.core.designsystem.component.SpotifyPlayButton
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** La bolita «+» del reproductor de Spotify: un toque da me gusta y el estado cambia a ✓. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class SpotifyLikeBubbleTest {
    @get:Rule val compose = createComposeRule()

    private val theme by lazy { ThemeJson.decode(File("src/main/assets/themes/spotify.json").readText()) }

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun unToqueAnadeYMantenerPulsadoAbreElMenu() {
        var toques = 0
        var menus = 0
        compose.setContent {
            OndaraTheme(theme, reduceMotion = true, animateColors = false) {
                SpotifyLikeBubble(liked = false, onClick = { toques++ }, onLongClick = { menus++ })
            }
        }
        val bolita = compose.onNodeWithContentDescription("Añadir a Tus me gusta")
        bolita.performClick()
        bolita.performTouchInput { longClick() }
        assertEquals(1, toques)
        assertEquals(1, menus)
    }

    @Test
    fun unaCancionQueYaGustaOfreceQuitarla() {
        compose.setContent {
            OndaraTheme(theme, reduceMotion = true, animateColors = false) {
                SpotifyLikeBubble(liked = true, onClick = {})
            }
        }
        compose.onNodeWithContentDescription("Quitar de Tus me gusta").assertExists()
    }

    @Test
    fun elBotonVerdeDeLaListaSeVuelvePausarMientrasSuena() {
        var toques = 0
        compose.setContent {
            OndaraTheme(theme, reduceMotion = true, animateColors = false) {
                SpotifyPlayButton(onClick = { toques++ }, playing = true)
            }
        }
        compose.onNodeWithContentDescription("Pausar").performClick()
        assertEquals(1, toques)
    }
}
