package app.ondara.tv.accounts

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.SyncProgress
import app.ondara.tv.TestCovers
import app.ondara.tv.TvRoutes
import coil3.ImageLoader
import coil3.SingletonImageLoader
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.nio.ByteBuffer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Capturas de Ajustes › Cuentas, del marco del inicio de sesión y del Inicio con cuenta, en los tres niveles. */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvAccountsScreenshotTest(private val tier: PerformanceTier) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var loader: ImageLoader? = null
    private val name = tier.name.lowercase()

    @Before fun preparar() {
        val warmup = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        warmup.copyPixelsToBuffer(ByteBuffer.allocate(16))
        warmup.recycle()
        loader = TestCovers.install()
    }

    @After fun coil() {
        SingletonImageLoader.reset()
        loader?.shutdown()
    }

    private fun press(key: Key, times: Int = 1) = repeat(times) {
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun shot(file: String) {
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tv_${file}_$name.png")
    }

    @Test fun cuentasSinSesion() {
        compose.setContent { TestAccountsApp(tier, signedOut()) }
        shot("cuentas_sin_sesion")
    }

    @Test fun cuentasConectadas() {
        compose.setContent { TestAccountsApp(tier, signedIn()) }
        shot("cuentas_conectadas")
    }

    @Test fun cuentasSincronizando() {
        val running = SyncProgress(running = true, message = "Importando playlist de YouTube Music…", done = 3, total = 12)
        compose.setContent { TestAccountsApp(tier, signedIn(running)) }
        compose.waitForIdle()
        press(Key.DirectionDown, 4)
        shot("cuentas_sincronizando")
    }

    @Test fun cambiarDeCuenta() {
        compose.setContent { TestAccountsApp(tier, signedIn()) }
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/tv_cuentas_cambiar_$name.png")
    }

    @Test fun inicioDeSesionComprobando() {
        compose.setContent { TestLoginFrame(tier, TvLoginState(TvLoginService.YOUTUBE, TvLoginStep.Checking)) }
        shot("login_comprobando")
    }

    @Test fun inicioDeSesionSinWebView() {
        val failed = TvLoginStep.Failed(
            "Este televisor no tiene el componente para abrir páginas web (Android System WebView), o está desactivado, así " +
                "que aquí no se puede iniciar sesión.",
            canRetry = false,
        )
        compose.setContent { TestLoginFrame(tier, TvLoginState(TvLoginService.SPOTIFY, failed), webView = null) }
        shot("login_sin_webview")
    }

    @Test fun inicioDeSesionConError() {
        val failed = TvLoginStep.Failed("YouTube no reconoció la sesión; vuelve a iniciar sesión")
        compose.setContent { TestLoginFrame(tier, TvLoginState(TvLoginService.YOUTUBE, failed)) }
        shot("login_error")
    }

    @Test fun inicioConCuenta() {
        compose.setContent { TestAccountsApp(tier, signedIn(), home = signedInHome(), initial = TvRoutes.HOME) }
        compose.waitForIdle()
        press(Key.DirectionDown, 3)
        shot("inicio_con_cuenta")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun tiers() = PerformanceTier.entries.map { arrayOf<Any>(it) }
    }
}
