package app.ondara.feature.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.theme.DevicePerformance
import app.ondara.core.designsystem.theme.OndaraTheme
import androidx.test.core.app.ApplicationProvider
import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.CanvasState
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Reproductor Cine en los tres niveles de rendimiento (v6): la insignia Hi‑Res bajo la barra en todos, y el canvas
 * solo se pide en FULL y LIGHT (en MINIMAL, portada estática). Capturas en `build/outputs/roborazzi/tier_*.png`.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class PerformanceTierScreenshotTest(private val tier: PerformanceTier) {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun capturaPorNivel() {
        val song = Song("frecuencia", "Otra frecuencia", listOf(ArtistRef("aurora", "Aurora")), durationSec = 214)
        val state = PlayerUiState(
            player = PlayerState(queue = listOf(song), currentIndex = 0, isPlaying = true, durationMs = 214_000),
            canvas = CanvasState.None(song.id),
            settings = UserSettings(playerLayout = PlayerLayout.CINEMATIC.name, ditherVideo = false),
            streamInfo = AudioQualityInfo("FLAC", 0, sampleRateHz = 96_000, lossless = true, bitDepth = 24, channels = 2),
        )
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
        val events = mutableListOf<PlayerEvent>()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OndaraTheme(spec, reduceMotion = false, animateColors = false, lite = tier.isLite, tier = tier) {
                Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background)) {
                    SharedTransitionLayout {
                        val shared = this
                        AnimatedVisibility(visible = true) {
                            FullPlayer(state, events::add, MutableStateFlow(55_000L), {}, {},
                                LyricsSlots(full = { _, _ -> }, currentLine = {}, preview = {}), shared, this, Modifier, active = true)
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithText("Hi-Res 24/96").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tier_${tier.name.lowercase()}.png")
        compose.runOnIdle {
            val active = events.filterIsInstance<PlayerEvent.CanvasActive>().lastOrNull()?.active
            // LIGHT conserva el vídeo solo en equipos capaces; en gama baja es el modo ligero de v5 (portada fija).
            val lowEnd = DevicePerformance.isLowEnd(ApplicationProvider.getApplicationContext<android.content.Context>())
            val expected = tier == PerformanceTier.FULL || (tier == PerformanceTier.LIGHT && !lowEnd)
            assertEquals(expected, active)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun tiers(): List<Array<Any>> = PerformanceTier.entries.map { arrayOf<Any>(it) }
    }
}
