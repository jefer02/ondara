package app.ondara.feature.player

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.performClick
import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.SemanticsMatcher
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.ByteBuffer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** El tutorial sobre el reproductor real: la página 1 se completa manteniendo pulsada la portada de verdad. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
@OptIn(ExperimentalTestApi::class)
class PlayerTutorialScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun mantenerLaPortadaCompletaLaPrimeraPagina() {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
        val autoMix = mutableStateOf(false)
        var finished = false
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) { PlayerTutorial(onDone = { finished = true }, autoMix = autoMix.value, onAutoMix = { autoMix.value = it }) }
        }
        val mix = compose.onNodeWithContentDescription("Auto Mix")
        mix.assertIsOff().performClick()
        mix.assertIsOn().performClick()
        mix.assertIsOff()
        val longClickable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)
        // Las canciones de demostración se generan en segundo plano; luego aparece la nota y se retira a los 2 s.
        compose.waitUntilAtLeastOneExists(hasText("Mantén pulsada la portada", substring = true), timeoutMillis = 10_000)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tutorial_1_nota.png")
        compose.onNodeWithContentDescription("Siguiente paso").assertIsNotEnabled()
        compose.mainClock.advanceTimeBy(2_500)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tutorial_1_reproductor.png")
        compose.onNode(longClickable and SemanticsMatcher("portada") { node ->
            SemanticsActions.OnLongClick in node.config && node.config[SemanticsActions.OnLongClick].label == "Ajustes del reproductor"
        }).performSemanticsAction(SemanticsActions.OnLongClick)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Siguiente paso").assertIsEnabled()
        compose.mainClock.advanceTimeBy(1_500)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tutorial_1_hecho.png")
        check(!finished)
    }
}
