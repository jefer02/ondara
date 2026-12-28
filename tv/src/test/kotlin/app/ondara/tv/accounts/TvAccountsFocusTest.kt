package app.ondara.tv.accounts

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.ondara.core.model.AccountsState
import app.ondara.core.model.PerformanceTier
import app.ondara.tv.TestCovers
import app.ondara.tv.focusedLabel
import coil3.ImageLoader
import coil3.SingletonImageLoader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Ajustes › Cuentas solo con cruceta, OK y Atrás: siempre hay foco y cada fila hace lo que dice. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvAccountsFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var loader: ImageLoader? = null
    private val calls = mutableListOf<String>()
    private val actions = TvAccountActions(
        login = { calls += "login ${it.name}" },
        switchYouTube = { calls += "cambiar $it" },
        signOutYouTube = { calls += "salir youtube" },
        signOutSpotify = { calls += "salir spotify" },
        syncNow = { calls += "sincronizar" },
    )

    @Before fun portadas() {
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

    private fun settle() {
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
    }

    private fun assertFocused(fragment: String) {
        val label = compose.focusedLabel()
        assertTrue("Se esperaba foco en «$fragment» y está en «$label»", label.contains(fragment))
    }

    @Test fun sinSesionElFocoEntraEnIniciarSesionYBajaHastaCalidadVisual() {
        compose.setContent { TestAccountsApp(PerformanceTier.LIGHT, signedOut(), actions) }
        settle()
        assertFocused("Iniciar sesión en YouTube Music")
        press(Key.DirectionCenter)
        // El estado (fila de solo lectura) no se enfoca: Abajo pasa directo a Spotify y luego a Calidad visual.
        press(Key.DirectionDown)
        assertFocused("Iniciar sesión en Spotify")
        press(Key.DirectionCenter)
        press(Key.DirectionDown)
        assertFocused("Automático")
        press(Key.DirectionUp, 2)
        assertFocused("Iniciar sesión en YouTube Music")
        assertEquals(listOf("login YOUTUBE", "login SPOTIFY"), calls)
    }

    @Test fun cambiarDeCuentaAbreUnDialogoConLaCuentaEnUsoEnfocada() {
        compose.setContent { TestAccountsApp(PerformanceTier.LIGHT, signedIn(), actions) }
        settle()
        assertFocused("Cambiar de cuenta")
        press(Key.DirectionCenter)
        settle()
        assertFocused("Beto Salas (en uso)")
        press(Key.DirectionRight)
        assertFocused("Ana Ruiz")
        press(Key.DirectionCenter)
        settle()
        assertEquals(listOf("cambiar @ana"), calls)
        // El diálogo se cerró y el foco vuelve a la fila.
        assertFocused("Cambiar de cuenta")
    }

    @Test fun cerrarSesionPideConfirmacionYCancelarEsLoPrimero() {
        compose.setContent { TestAccountsApp(PerformanceTier.LIGHT, signedIn(), actions) }
        settle()
        press(Key.DirectionDown, 2)
        assertFocused("Cerrar sesión de YouTube Music")
        press(Key.DirectionCenter)
        settle()
        assertFocused("Cancelar")
        press(Key.DirectionCenter)
        settle()
        assertTrue(calls.isEmpty())
        assertFocused("Cerrar sesión de YouTube Music")
        press(Key.DirectionCenter)
        settle()
        press(Key.DirectionRight)
        assertFocused("Cerrar sesión")
        press(Key.DirectionCenter)
        settle()
        assertEquals(listOf("salir youtube"), calls)
    }

    @Test fun sincronizarAhoraYCerrarSpotify() {
        compose.setContent { TestAccountsApp(PerformanceTier.LIGHT, signedIn(), actions) }
        settle()
        press(Key.DirectionDown, 4)
        assertFocused("Sincronizar ahora")
        assertFocused("hace 5 min")
        press(Key.DirectionCenter)
        press(Key.DirectionUp)
        assertFocused("Cerrar sesión de Spotify")
        press(Key.DirectionCenter)
        settle()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        settle()
        assertEquals(listOf("sincronizar", "salir spotify"), calls)
    }

    @Test fun alConectarseLaFilaDesapareceYElFocoNoSePierde() {
        var accounts by mutableStateOf(signedOut())
        compose.setContent { TestAccountsApp(PerformanceTier.LIGHT, accounts, actions) }
        settle()
        assertFocused("Iniciar sesión en YouTube Music")
        // Volvió del inicio de sesión con la cuenta guardada: «Iniciar sesión» ya no existe.
        accounts = signedIn().copy(accounts = AccountsState(listOf(signedIn().accounts.youtube.first()), "@ana"))
        settle()
        compose.onNode(isFocused()).assertExists()
        assertFocused("Añadir otra cuenta de YouTube Music")
    }

    @Test fun elErrorDelInicioDeSesionTieneReintentarYVolver() {
        var retried = 0
        var closed = 0
        compose.setContent {
            TestLoginFrame(
                PerformanceTier.LIGHT,
                TvLoginState(TvLoginService.YOUTUBE, TvLoginStep.Failed("La página no terminó de abrir.")),
                onRetry = { retried++ },
                onClose = { closed++ },
            )
        }
        settle()
        assertFocused("Reintentar")
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        assertFocused("Volver")
        press(Key.DirectionCenter)
        assertEquals(1, retried)
        assertEquals(1, closed)
    }
}
