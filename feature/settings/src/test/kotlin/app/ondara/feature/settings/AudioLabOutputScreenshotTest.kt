package app.ondara.feature.settings

import app.ondara.feature.settings.stage.StageContent
import app.ondara.feature.settings.mixer.MixerContent
import app.ondara.core.model.UserSettings
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.ByteBuffer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class AudioLabOutputScreenshotTest(private val scenario: String, private val appearance: String) {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun captura() {
        val state = AudioEffectsUiState()
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
            .withAppearance(appearance)
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background)) {
                    when (scenario) {
                        "salida" -> AudioPassContent(AudioEngineUiState(), null, false, {}, {})
                        "espacial" -> SpatialDeviceContent(true, setOf("audio/eac3-joc"), {})
                        "autoeq" -> AutoEqContent(state, {}, {})
                        "fuentes" -> ProviderOrderContent(UserSettings(), emptyList(), {}, {})
                        "escenario" -> StageContent(state.effects, {}, {})
                        "mezclador" -> MixerContent(state.effects, { floatArrayOf(.65f, .24f, .71f) }, {}, {})
                        "transiciones" -> CrossmixContent(UserSettings(crossfadeSeconds = 12, transitionStyle = "crossmix"), {}, {})
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/laboratorio_salida_${scenario}_${appearance.lowercase()}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun scenarios(): List<Array<Any>> = listOf("salida", "espacial", "autoeq", "fuentes", "escenario", "mezclador", "transiciones").flatMap { scenario ->
            listOf("LIGHT", "DARK").map { appearance -> arrayOf<Any>(scenario, appearance) }
        }
    }
}
