package app.ondara.feature.player

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.component.LocalPlaybackActive
import app.ondara.core.designsystem.component.motionBudget
import app.ondara.core.designsystem.theme.LocalAudioAmplitude
import app.ondara.core.designsystem.theme.MotionCharacter
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.ArtistRef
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
 * Reproductor de los siete temas con carácter de movimiento, en FULL y LIGHT y en apariencia clara y oscura, con
 * música sonando y amplitud media (onda del progreso, fondo vivo, halos de Neón). Comprueba que el presupuesto de
 * efectos de cada combinación es el esperado y deja `build/outputs/roborazzi/motion_<tema>_<nivel>_<apariencia>.png`
 * para revisarlas a ojo.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class ThemeMotionScreenshotTest(private val theme: String, private val tier: PerformanceTier, private val appearance: String) {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun capturaPorTemaNivelYApariencia() {
        val song = Song("frecuencia", "Otra frecuencia", listOf(ArtistRef("aurora", "Aurora")), durationSec = 214)
        val state = PlayerUiState(
            player = PlayerState(queue = listOf(song), currentIndex = 0, isPlaying = true, durationMs = 214_000),
            canvas = CanvasState.None(song.id),
            settings = UserSettings(ditherVideo = false),
        )
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/$theme.json").readText())
            .withAppearance(appearance)
        var budget: app.ondara.core.designsystem.theme.MotionBudget? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalPlaybackActive provides true, LocalAudioAmplitude provides { .45f }) {
                OndaraTheme(spec, reduceMotion = false, animateColors = false, lite = tier.isLite, tier = tier) {
                    budget = OndaraTheme.motionBudget
                    Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background)) {
                        SharedTransitionLayout {
                            val shared = this
                            AnimatedVisibility(visible = true) {
                                FullPlayer(state, {}, MutableStateFlow(82_000L), {}, {},
                                    LyricsSlots(full = { _, _ -> }, currentLine = {}, preview = {}), shared, this, Modifier, active = true)
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(1_600)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/motion_${theme}_${tier.name.lowercase()}_${appearance.lowercase()}.png")
        compose.runOnIdle {
            assertEquals(MotionCharacter.valueOf(theme.uppercase()), spec.motion.character)
            val b = checkNotNull(budget)
            assertEquals(true, b.decorative)
            assertEquals(tier == PerformanceTier.FULL, b.continuous)
            assertEquals(tier == PerformanceTier.FULL, b.audioReactive)
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}-{2}")
        fun casos(): List<Array<Any>> =
            listOf("ondara", "cupertino", "mono", "vinilo", "neon", "dinamico", "tinta").flatMap { theme ->
                listOf(PerformanceTier.FULL, PerformanceTier.LIGHT).flatMap { tier ->
                    listOf("LIGHT", "DARK").map { arrayOf<Any>(theme, tier, it) }
                }
            }
    }
}
