package app.ondara.core.designsystem

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.ondara.core.designsystem.component.SpotifyAutoDownloadCard
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import java.io.File
import java.nio.ByteBuffer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Tarjeta «Descargar automáticamente» de Spotify: muestra el texto y el conmutador alterna. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class SpotifyAutoDownloadCardTest {
    @get:Rule val compose = createComposeRule()

    private val theme by lazy { ThemeJson.decode(File("src/main/assets/themes/spotify.json").readText()) }

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun elConmutadorEnciendeYApagaLaDescargaAutomatica() {
        compose.setContent {
            OndaraTheme(theme, reduceMotion = true, animateColors = false) {
                var enabled by remember { mutableStateOf(false) }
                SpotifyAutoDownloadCard(enabled = enabled, onCheckedChange = { enabled = it })
            }
        }
        compose.onNodeWithText("Descargar automáticamente").assertExists()
        val conmutador = compose.onNodeWithContentDescription("Descargar automáticamente")
        conmutador.assertIsOff()
        conmutador.performClick()
        conmutador.assertIsOn()
        conmutador.performClick()
        conmutador.assertIsOff()
    }
}
