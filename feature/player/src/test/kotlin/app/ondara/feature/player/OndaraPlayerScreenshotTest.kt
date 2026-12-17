package app.ondara.feature.player

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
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
class OndaraPlayerScreenshotTest(private val appearance: String, private val cover: String, private val color: Int) {
    @get:Rule val compose = createComposeRule()

    @get:Rule val files = TemporaryFolder()

    @Test
    fun capturaConPortadaLocal() {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsToBuffer(ByteBuffer.allocate(bitmap.byteCount))
        Canvas(bitmap).drawColor(color)
        val file = files.newFile("portada.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val song = Song(
            "frecuencia", "Otra frecuencia", listOf(ArtistRef("aurora", "Aurora")),
            durationSec = 214, thumbnailUrl = Uri.fromFile(file).toString(),
        )
        val settings = UserSettings(
            themeId = "ondara",
        )
        val next = song.copy(id = "otra", title = "Mar abierto")
        val state = PlayerUiState(
            player = PlayerState(queue = listOf(song, next), currentIndex = 0, isPlaying = true, durationMs = 214_000),
            settings = settings, streamInfo = app.ondara.core.model.AudioQualityInfo("Opus", 128000),
        )
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
            .withAppearance(appearance)
        val events = mutableListOf<PlayerEvent>()
        var collapsed = false
        val position = MutableStateFlow(55_000L)
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                SharedTransitionLayout {
                    val shared = this
                    AnimatedVisibility(visible = true) {
                        FullPlayer(state, events::add, position, { collapsed = true }, {},
                            LyricsSlots(full = { _, _ -> }, currentLine = {}, preview = {}, syncedLine = { "Y volvemos a cantar" }),
                            shared, this, Modifier, active = true)
                    }
                }
            }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            val image = compose.onRoot().captureToImage().toPixelMap()
            val artwork = image[image.width / 2, image.height / 4]
            if (cover == "clara") artwork.red > .85f && artwork.green > .75f
            else artwork.blue > artwork.red + .15f && artwork.green < .25f
        }
        compose.onNodeWithText("OPUS", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("0:55").assertIsDisplayed()
        compose.onNodeWithContentDescription("Abrir letra").assertIsDisplayed()
        val nextSong = compose.onNodeWithContentDescription("Siguiente canción: Mar abierto", substring = true)
        nextSong.assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/player_ondara_${appearance}_$cover.png")
        compose.onNodeWithContentDescription("Pausar").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, events.count { it == PlayerEvent.TogglePlay }) }
        nextSong.performClick()
        compose.onNodeWithContentDescription("Cerrar cola").assertIsDisplayed().performClick()
        compose.onRoot().performTouchInput {
            swipe(Offset(center.x, height * .22f), Offset(center.x, height * .5f))
        }
        compose.runOnIdle { org.junit.Assert.assertTrue(collapsed) }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun covers(): List<Array<Any>> = listOf("LIGHT", "DARK").flatMap { appearance ->
            listOf(arrayOf<Any>(appearance, "clara", 0xFFFFE7AE.toInt()), arrayOf<Any>(appearance, "oscura", 0xFF102B55.toInt()))
        }
    }
}
