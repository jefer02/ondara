package app.ondara.feature.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.ondara.core.designsystem.theme.ArtworkPalette
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class CupertinoPlayerScreenshotTest(private val cover: String, private val start: Int, private val end: Int) {
    @get:Rule val compose = createComposeRule()

    @get:Rule val files = TemporaryFolder()

    @Test
    fun capturaConPortadaLocal() {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsToBuffer(ByteBuffer.allocate(bitmap.byteCount))
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, 256f, 256f, start, end, Shader.TileMode.CLAMP)
        }
        Canvas(bitmap).drawPaint(paint)
        val file = files.newFile("portada.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val song = Song(
            "frecuencia", "Otra frecuencia", listOf(ArtistRef("aurora", "Aurora")),
            durationSec = 214, thumbnailUrl = Uri.fromFile(file).toString(),
        )
        val settings = UserSettings(
            themeId = "cupertino", playerLayoutByTheme = mapOf("cupertino" to UserSettings.PLAYER_LAYOUT_THEME),
        )
        val state = PlayerUiState(
            player = PlayerState(queue = listOf(song), currentIndex = 0, isPlaying = true, durationMs = 214_000),
            settings = settings,
        )
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/cupertino.json").readText())
            .withAppearance("LIGHT")
        val events = mutableListOf<PlayerEvent>()
        val position = MutableStateFlow(55_000L)
        // El verde de respaldo permite esperar la imagen decodificada sin temporizadores ni red.
        val fallback = ArtworkPalette(Color.Green, Color.Green, Color.Green, Color.Green)
        compose.setContent {
            OndaraTheme(spec, artwork = fallback, reduceMotion = true, animateColors = false) {
                SharedTransitionLayout {
                    val shared = this
                    AnimatedVisibility(visible = true) {
                        FullPlayer(state, events::add, position, {}, {},
                            LyricsSlots(full = { _, _ -> }, currentLine = {}, preview = {}),
                            shared, this, Modifier, active = true)
                    }
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            val image = compose.onRoot().captureToImage().toPixelMap()
            val backdrop = image[image.width / 35, image.height / 3]
            val artwork = image[image.width / 2, image.height / 3]
            backdrop.green - backdrop.red < 0.06f && when (cover) {
                "clara" -> artwork.red > 0.9f && artwork.green > 0.9f
                "oscura" -> artwork.red < 0.15f && artwork.blue > artwork.red
                else -> artwork.red > artwork.green + 0.2f
            }
        }
        compose.onNodeWithText("0:55").assertIsDisplayed()
        compose.onNodeWithContentDescription("Abrir letra").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/player_cupertino_$cover.png")
        compose.onNodeWithContentDescription("Pausar").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, events.count { it == PlayerEvent.TogglePlay }) }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun covers(): List<Array<Any>> = listOf(
            arrayOf("clara", 0xFFFFFFFF.toInt(), 0xFFEEEEFF.toInt()),
            arrayOf("oscura", 0xFF060B1A.toInt(), 0xFF15203B.toInt()),
            arrayOf("colorida", 0xFFF32B48.toInt(), 0xFFA71BF0.toInt()),
        )
    }
}
