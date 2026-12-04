package app.ondara.feature.account

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.ui.ProfileBadge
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

/** Capturas del onboarding v8 (perfil vacío y con nombre, aviso de rendimiento, todo listo). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class OnboardingScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    private fun show(content: @Composable () -> Unit) {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                Box(Modifier.fillMaxSize().background(Onb.Page)) { content() }
            }
        }
        compose.mainClock.advanceTimeBy(1_200)
    }

    private val card = CardInfo("", null, "12890763516000", "unido el 2 dic 2026")

    @Test fun perfilVacio() {
        show { ProfilePage(card, effects = false, badge = ProfileBadge(), onUsernameChange = {}, onPhotoClick = {}, onNext = {}) }
        compose.onNodeWithText("¡Creemos tu perfil!").assertIsDisplayed()
        compose.onNodeWithText("Tu perfil").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/onboarding_perfil_vacio.png")
    }

    @Test fun perfilConNombre() {
        show { ProfilePage(card.copy(username = "jefer"), effects = false, badge = ProfileBadge(), onUsernameChange = {}, onPhotoClick = {}, onNext = {}) }
        compose.onNodeWithText("PERFIL · #${card.cardNumber}").assertIsDisplayed()
        compose.onAllNodesWithText("jefer").onLast().assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/onboarding_perfil.png")
    }

    @Test fun aviso() {
        show {
            BlurWarningPage(false, {}, "Medido: Mediatek MT6769 · 47% fotogramas lentos a 120 Hz", onContinue = {})
        }
        compose.onNodeWithText("no, continuar").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/onboarding_aviso.png")
    }

    @Test fun todoListo() {
        show { DoneStep(card.copy(username = "jefer"), effects = false, onFinished = {}) }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onNodeWithText("Todo listo para comenzar").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/onboarding_listo.png")
    }
}
