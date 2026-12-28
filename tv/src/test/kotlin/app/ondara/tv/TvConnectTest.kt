package app.ondara.tv

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.ondara.core.model.PerformanceTier
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.tv.connect.TvPairingDialog
import app.ondara.tv.connect.TvPairingUi
import app.ondara.tv.settings.LocalTvConnectSettings
import app.ondara.tv.settings.TvConnectSettingsModel
import app.ondara.tv.settings.TvPhoneRow
import app.ondara.tv.settings.connectedPhonesSection
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val pairing = TvPairingUi("Pixel de Ana", "482913", expiresAtMs = 1_000_000L + 102_000L)
private const val NOW = 1_000_000L

private val phones = listOf(
    TvPhoneRow("0123456789abcdef0123456789abcdef", "Pixel de Ana", 1_766_900_000_000L, connected = true),
    TvPhoneRow("fedcba9876543210fedcba9876543210", "Galaxy A54", 1_765_000_000_000L, connected = false),
)

/** Capturas de Ondara Connect en la TV (código de emparejamiento y Ajustes › Teléfonos conectados), tres niveles. */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvConnectScreenshotTest(private val tier: PerformanceTier) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val name = tier.name.lowercase()

    @Before fun preparar() {
        val warmup = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        warmup.copyPixelsToBuffer(ByteBuffer.allocate(16))
        warmup.recycle()
    }

    @Test fun codigoDeEmparejamiento() {
        compose.setContent {
            TvTheme(ondaraSpec, tier = tier, reduceMotion = false) {
                TvShell(isPlaying = { false }, onExit = {}, onNavigated = {}, dialogOpen = true) { route, ready, _ ->
                    if (route == TvRoutes.HOME) androidx.compose.runtime.LaunchedEffect(Unit) { ready() }
                }
                TvPairingDialog(pairing, onCancel = {}, now = { NOW })
            }
        }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/tv_connect_codigo_$name.png")
    }

    @Test fun telefonosConectados() {
        compose.setContent {
            TvTheme(ondaraSpec, tier = tier, reduceMotion = false) {
                CompositionLocalProvider(LocalTvConnectSettings provides TvConnectSettingsModel("Sala", phones) {}) {
                    TvBackdrop(null) {
                        val memory = rememberTvFocusMemory()
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 132.dp, top = 27.dp, end = 48.dp)) {
                            connectedPhonesSection(memory)
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/tv_connect_ajustes_$name.png")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun tiers() = PerformanceTier.entries.map { arrayOf<Any>(it) }
    }
}

/** El código con el mando: foco en Cancelar (Atrás lo cierra con onDismissRequest del diálogo), y el texto del teléfono abre Buscar antes de entregarse. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvConnectFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun elCodigoTieneElFocoYAtrasCancela() {
        var cancelled = 0
        compose.setContent {
            TvTheme(ondaraSpec, tier = PerformanceTier.LIGHT, reduceMotion = true) {
                TvShell(isPlaying = { false }, onExit = {}, onNavigated = {}, dialogOpen = true) { route, ready, _ ->
                    if (route == TvRoutes.HOME) androidx.compose.runtime.LaunchedEffect(Unit) { ready() }
                }
                TvPairingDialog(pairing, onCancel = { cancelled++ }, now = { NOW })
            }
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertTrue(compose.focusedLabel().contains("Cancelar"))
        // Las flechas no sacan el foco del diálogo.
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionUp) }
        compose.waitForIdle()
        assertTrue(compose.focusedLabel().contains("Cancelar"))
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertEquals(1, cancelled)
        // El código se lee entero, dígito a dígito, y nunca aparece como texto suelto de 6 cifras.
        assertTrue(compose.onAllNodesWithText("482913").fetchSemanticsNodes().isEmpty())
    }

    @Test fun elTextoDelTelefonoAbreBuscarYLlegaConLaPantallaYaVisible() {
        val openSearch = MutableSharedFlow<() -> Unit>(extraBufferCapacity = 1)
        val routes = mutableListOf<String>()
        var deliveredOn: String? = null
        var current = TvRoutes.HOME
        compose.setContent {
            TvTheme(ondaraSpec, tier = PerformanceTier.LIGHT, reduceMotion = true) {
                TvShell(isPlaying = { false }, onExit = {}, onNavigated = {}, openSearch = openSearch) { route, ready, _ ->
                    androidx.compose.runtime.LaunchedEffect(Unit) {
                        routes += route
                        current = route
                        ready()
                    }
                    app.ondara.core.designsystem.component.Text(route)
                }
            }
        }
        compose.waitForIdle()
        openSearch.tryEmit { deliveredOn = current }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertEquals(TvRoutes.SEARCH, deliveredOn)
        assertTrue(TvRoutes.SEARCH in routes)
    }
}
