package app.ondara.feature.settings

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.domain.audio.engine.LossReason
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.domain.audio.engine.OutputMode
import app.ondara.core.domain.audio.engine.PcmFormat
import app.ondara.core.domain.audio.engine.RouteDecision
import app.ondara.core.domain.audio.engine.SampleEncoding
import app.ondara.core.domain.audio.engine.SignalPathReport
import app.ondara.core.domain.audio.engine.SignalStage
import app.ondara.core.domain.audio.engine.StageKind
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
class AudioEngineScreenshotTest(private val scenario: String, private val appearance: String) {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun captura() {
        val kind = if (scenario == "bluetooth") OutputKind.BLUETOOTH else OutputKind.USB_DAC
        val output = EngineOutput(OutputKey(kind, "ejemplo"), kind.title(), connected = kind == OutputKind.USB_DAC, active = true)
        val source = SignalStage(StageKind.SOURCE, "FLAC 24 bits / 44,1 kHz")
        val format = PcmFormat(48_000, 2, SampleEncoding.INT24_PACKED)
        val signal = when (scenario) {
            "usb" -> signalPathUi(
                SignalPathReport(listOf(source, SignalStage(StageKind.DRIVER, "Controlador USB de Ondara"),
                    SignalStage(StageKind.DEVICE, "DAC 24/44,1")), OutputMode.BIT_PERFECT),
                null, UsbDirectState(claimed = true, sampleRateHz = 44_100, verification = BitPerfectVerification.VERIFIED,
                    verifiedFrames = 5_292_000, flacMd5 = BitPerfectVerification.VERIFIED, bufferFill = .7f,
                    clockDriftPpm = 3.0, audioThreadLoad = .04f),
            )
            "bluetooth" -> signalPathUi(
                SignalPathReport(listOf(source, SignalStage(StageKind.BLUETOOTH_CODEC, "Códec gestionado por el sistema",
                    altersSamples = true)), OutputMode.PROCESSED),
                RouteDecision(OutputMode.PROCESSED, format, loss = LossReason.BLUETOOTH), UsbDirectState(),
            )
            else -> signalPathUi(
                SignalPathReport(listOf(source, SignalStage(StageKind.RESAMPLER, "Re-muestreo 44,1 → 48 kHz",
                    "libsoxr VHQ", altersSamples = true), SignalStage(StageKind.DEVICE, "DAC 24/48")), OutputMode.PROCESSED),
                RouteDecision(OutputMode.PROCESSED, format, resampleToHz = 48_000, loss = LossReason.FIXED_RATE), UsbDirectState(),
            )
        }
        val state = AudioEngineUiState(signal, listOf(output, EngineOutput(OutputKey(OutputKind.SPEAKER), "Altavoz"),
            EngineOutput(OutputKey(OutputKind.WIRED), "Cable")), output, OutputConfig.defaultFor(kind))
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/cupertino.json").readText())
            .withAppearance(appearance)
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background)) {
                    AudioEngineContent(state, {}, {}, {})
                }
            }
        }
        compose.onNodeWithText(signal.headline).assertIsDisplayed()
        if (scenario == "src") compose.onNodeWithText("Se pierde aquí", substring = true).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/motor_${scenario}_${appearance.lowercase()}.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}-{1}")
        fun scenarios(): List<Array<Any>> = listOf("usb", "bluetooth", "src").flatMap { scenario ->
            listOf("LIGHT", "DARK").map { appearance -> arrayOf<Any>(scenario, appearance) }
        }
    }
}
