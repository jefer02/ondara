package app.ondara.feature.player

import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.model.LyricLine
import app.ondara.core.model.LyricWord
import app.ondara.core.model.Lyrics
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.Song
import app.ondara.feature.lyrics.LyricsUiState
import app.ondara.feature.lyrics.LyricsView
import app.ondara.feature.lyrics.LyricsViewModel
import com.github.takahirom.roborazzi.captureRoboImage
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlayerLyricsScreenshotTest(private val tier: PerformanceTier) {
    @get:Rule val compose = createComposeRule()

    @Test
    fun capturaLetra() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
        val lines = listOf(
            LyricLine(0, 4_000, "Vuelve la luz del puerto", listOf(
                LyricWord(0, 500, "Vuelve "), LyricWord(500, 1_300, "la "), LyricWord(1_400, 2_600, "luz "),
                LyricWord(2_600, 3_000, "del "), LyricWord(3_000, 4_000, "puerto"),
            )),
            LyricLine(4_000, 8_000, "La noche se calma"),
            LyricLine(8_000, 12_000, "Bajo las ventanas"),
            LyricLine(12_000, 16_000, "Late el mar"),
            LyricLine(16_000, 20_000, "Y vuelve a empezar"),
            LyricLine(20_000, 24_000, "Nos queda el camino"),
        )
        val position = MutableStateFlow(1_460L)
        val viewModel = mockk<LyricsViewModel>()
        every { viewModel.state } returns MutableStateFlow(LyricsUiState(song = Song("id", "Luz del puerto"),
            lyrics = Lyrics(lines, synced = true, provider = "Letra de prueba")))
        every { viewModel.positionMs() } answers { position.value }
        every { viewModel.positions(any()) } returns position
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OndaraTheme(spec, tier = tier, reduceMotion = false, animateColors = false) {
                LyricsView(onClose = {}, viewModel = viewModel)
            }
        }
        compose.mainClock.advanceTimeBy(800)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/lyrics_${tier.name.lowercase()}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun tiers() = listOf(PerformanceTier.FULL, PerformanceTier.LIGHT)
    }
}
