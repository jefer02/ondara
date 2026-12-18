package app.ondara

import android.graphics.Bitmap
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.performSemanticsAction
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.rules.ExternalResource
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.nio.ByteBuffer
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Prueba de humo de la app real sobre Robolectric: arranca `MainActivity` con el grafo Hilt de
 * producción (Room, DataStore, navegación, temas) y recorre las pantallas principales en cada tema.
 * No sustituye a un dispositivo, pero detecta fallos de arranque, de inyección y de composición.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class AppSmokeTest {
    /**
     * Sin red: todo el tráfico va a un proxy inexistente. Así la prueba es determinista (también en CI)
     * y evita decodificar imágenes en hilos de fondo, algo que el runtime nativo de Robolectric no soporta bien.
     */
    @get:Rule(order = 0)
    val offline = object : ExternalResource() {
        private var previous: ProxySelector? = null

        override fun before() {
            // El runtime nativo de Robolectric inicializa su caché JNI de clases java.nio con el primer uso;
            // si ese primer uso ocurre en un hilo de fondo (p. ej. medición de texto) aborta el proceso.
            // Se fuerza aquí, en el hilo del test, antes de lanzar la Activity.
            Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
            previous = ProxySelector.getDefault()
            ProxySelector.setDefault(object : ProxySelector() {
                override fun select(uri: URI?) = listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 9)))

                override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
            })
        }

        override fun after() = ProxySelector.setDefault(previous)
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    /** Avanza el reloj de Compose y deja trabajar a los hilos de fondo (DataStore, Room). */
    private fun settle(ms: Long = 1_200) {
        repeat((ms / 100).toInt()) {
            compose.mainClock.advanceTimeBy(100)
            Thread.sleep(15)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    private fun assertHomeDisplayed() {
        compose.onNodeWithContentDescription("Abrir perfil").assertIsDisplayed()
        // El carrusel de reproducción aleatoria precede al contenido del catálogo en Inicio.
        compose.onNode(hasText("Reproducciones aleatorias")).assertIsDisplayed()
    }

    /**
     * Desplaza la lista vertical de la pantalla hasta que [matcher] esté compuesto: primero hacia abajo y luego
     * hacia arriba. No usa `performScrollToNode`, que necesita fotogramas y se bloquea con el reloj en pausa.
     */
    private fun scrollUntilComposed(matcher: SemanticsMatcher) {
        val list = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()
        for (direction in listOf(1f, -1f)) {
            repeat(SCROLL_STEPS) {
                if (compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()) return
                list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, direction * SCROLL_PX) }
                settle(400)
            }
        }
    }

    @Test
    fun appStartsNavigatesAndSwitchesEveryTheme() {
        compose.mainClock.autoAdvance = false
        settle(2_500)
        // Primer arranque: onboarding a pantalla completa, sin barra de pestañas.
        compose.onNodeWithText("Omitir").assertIsDisplayed()
        shot("onboarding")
        compose.onNode(hasSetTextAction()).performTextInput("Luna")
        compose.onNodeWithText("Siguiente").performClick()
        settle(4_600)
        compose.onNodeWithText("¿Traes tu música?").assertIsDisplayed()
        compose.onNodeWithContentDescription("Omitir configuración").performClick()
        settle(2_000)
        assertHomeDisplayed()
        shot("home_ondara")

        compose.onNodeWithContentDescription("Abrir perfil").performClick()
        settle()
        compose.onNodeWithText("Hola, Luna").assertIsDisplayed()
        shot("profile_ondara")
        scrollUntilComposed(hasText("Audio y ajustes rápidos"))
        compose.onNodeWithText("Audio y ajustes rápidos").performClick()
        settle()
        compose.onNodeWithText("Ecualizador y efectos").assertIsDisplayed()
        shot("hub_ondara")

        compose.onNodeWithContentDescription("Buscar").performClick()
        settle()
        compose.onNodeWithText("Artistas, canciones, letras y más").assertIsDisplayed()
        shot("search_ondara")

        compose.onNodeWithContentDescription("Biblioteca").performClick()
        settle()
        compose.onNodeWithText("Historial").assertIsDisplayed()
        shot("library_ondara")

        // Biblioteca conserva el acceso al perfil.
        compose.onNodeWithContentDescription("Cuenta, sin cuentas conectadas").performClick()
        settle()
        settle(1_800)
        compose.onNodeWithText("Hola, Luna").assertIsDisplayed()
        compose.onAllNodesWithContentDescription("Atrás").onFirst().performClick()
        settle()

        compose.onNodeWithContentDescription("Cuenta, sin cuentas conectadas").performClick()
        settle()
        scrollUntilComposed(hasText("Ajustes"))
        compose.onNodeWithText("Ajustes").performClick()
        settle()
        // Ajustes empieza por el buscador; la calidad y los temas quedan más abajo en sus grupos.
        compose.onNodeWithText("Buscar en Ajustes").assertIsDisplayed()
        shot("settings_ondara")
        scrollUntilComposed(hasText("Calidad de streaming"))
        compose.onNodeWithText("Calidad de streaming").assertExists()

        scrollUntilComposed(hasText("Temas"))
        compose.onNodeWithText("Temas").performClick()
        settle()
        shot("themes_gallery")
        for (theme in listOf("Cupertino", "Mono", "Vinilo", "Neón", "Dinámico", "Tinta", "Spotify", "Ondara")) {
            // Con ocho temas la galería no cabe en pantalla: se desplaza hasta la tarjeta antes de pulsarla.
            val card = hasContentDescription("Tema $theme", substring = true)
            scrollUntilComposed(card)
            compose.onNode(card).performSemanticsAction(SemanticsActions.OnClick)
            settle(1_500)
            shot("themes_" + theme.lowercase())
        }

        // Vuelve a la Biblioteca con el último tema aplicado: la navegación sigue viva tras ocho cambios.
        compose.onAllNodesWithContentDescription("Atrás").onFirst().performClick()
        settle()
        compose.onAllNodesWithContentDescription("Atrás").onFirst().performClick()
        settle()
        compose.onAllNodesWithContentDescription("Atrás").onFirst().performClick()
        settle()
        compose.onNodeWithText("Historial").assertIsDisplayed()
        compose.onAllNodesWithText("Biblioteca").onFirst().assertIsDisplayed()
    }

    @Test
    fun pestanasRespondenDespuesDeAjustesYTemas() {
        compose.mainClock.autoAdvance = false
        settle(2_500)
        compose.onNodeWithText("Omitir").performClick()
        settle(2_000)
        val tabs = listOf(
            "Inicio" to null,
            "Perfil" to "Tu perfil",
            "Biblioteca" to "Historial",
            "Buscar" to "Artistas, canciones, letras y más",
        )
        tabs.forEach { (tab, marker) ->
            compose.onNodeWithContentDescription(tab).performClick()
            settle()
            if (marker == null) assertHomeDisplayed()
            else compose.onAllNodesWithText(marker, substring = true).onFirst().assertIsDisplayed()
            for (screen in listOf("Ajustes", "Apariencia")) {
                if (tab != "Perfil") {
                    val action = if (tab == "Inicio") "Abrir perfil" else "Cuenta, sin cuentas conectadas"
                    compose.onNodeWithContentDescription(action).performClick()
                    settle()
                }
                scrollUntilComposed(hasText(screen))
                compose.onNodeWithText(screen).performSemanticsAction(SemanticsActions.OnClick)
                settle()
                compose.onAllNodesWithContentDescription(tab).assertCountEquals(0)
                compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                settle()
                if (tab != "Perfil") {
                    compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
                    settle()
                }
                if (tab == "Perfil") scrollUntilComposed(hasText("Tu perfil", substring = true))
                if (marker == null) assertHomeDisplayed()
                else compose.onAllNodesWithText(marker, substring = true).onFirst().assertIsDisplayed()
            }
            compose.onNodeWithContentDescription("Inicio").performClick()
            settle()
            assertHomeDisplayed()
        }
    }

    private companion object {
        const val SCROLL_STEPS = 8
        const val SCROLL_PX = 700f
    }
}
