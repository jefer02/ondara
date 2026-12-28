package app.ondara.tv

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.semantics.SemanticsProperties
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlayerState
import app.ondara.tv.player.TvPlayerActions
import app.ondara.tv.update.TvUpdateState
import kotlinx.coroutines.flow.MutableSharedFlow
import app.ondara.core.model.PerformanceTier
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

/**
 * Recorrido de Ondara TV solo con cruceta, OK y Atrás (Robolectric, 960 × 540 dp, modo televisor). Comprueba que
 * siempre hay foco, que vuelve al mismo elemento y que Atrás sigue la regla barra lateral → Inicio → salir.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvFocusTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var loader: ImageLoader? = null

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

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun assertFocused(fragment: String) {
        val label = compose.focusedLabel()
        assertTrue("Se esperaba foco en «$fragment» y está en «$label»", label.contains(fragment))
    }

    @Test fun alAbrirElFocoVaAlDestacadoYSeRecorreConLaCruceta() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome()) }
        compose.waitForIdle()
        assertFocused("Reproducir")
        // Abajo va a la tarjeta más cercana al botón (búsqueda geométrica, sin saltos inesperados).
        press(Key.DirectionDown)
        assertFocused(sampleSong(1).title)
        press(Key.DirectionLeft)
        assertFocused(sampleSong(0).title)
        press(Key.DirectionRight, 2)
        assertFocused(sampleSong(2).title)
        // La tarjeta con foco queda alineada al inicio: abajo va a la que está justo debajo.
        press(Key.DirectionDown)
        assertFocused(sampleSong(20).title)
        press(Key.DirectionUp)
        // La fila de arriba recuerda la tarjeta en la que estaba.
        assertFocused(sampleSong(2).title)
    }

    @Test fun izquierdaAbreLaBarraYDerechaVuelveALaMismaTarjeta() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome()) }
        compose.waitForIdle()
        press(Key.DirectionDown)
        press(Key.DirectionLeft)
        assertFocused(sampleSong(0).title)
        press(Key.DirectionLeft)
        assertFocused("Inicio")
        press(Key.DirectionRight)
        assertFocused(sampleSong(0).title)
    }

    @Test fun okEnUnaTarjetaReproduce() {
        var played: MusicItem? = null
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), onPlay = { played = it }) }
        compose.waitForIdle()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals(MusicItem.SongItem(sampleSong(1)), played)
    }

    @Test fun alVolverAInicioDesdeAjustesElFocoRegresaAlMismoElemento() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome()) }
        compose.waitForIdle()
        press(Key.DirectionDown, 2)
        press(Key.DirectionRight, 2)
        val card = compose.focusedLabel()
        assertTrue(card, card.contains(sampleSong(22).title))
        back()
        assertFocused("Inicio")
        press(Key.DirectionDown, 4)
        assertFocused("Ajustes")
        press(Key.DirectionCenter)
        // OK abre Ajustes y el foco entra en la primera acción de Cuentas.
        assertFocused("Iniciar sesión en YouTube Music")
        press(Key.DirectionDown)
        assertFocused("Iniciar sesión en Spotify")
        // Izquierda desde el contenido entra en la barra por el destino elegido, no por el icono más cercano.
        press(Key.DirectionLeft)
        assertFocused("Ajustes")
        press(Key.DirectionRight)
        assertFocused("Iniciar sesión en Spotify")
        back()
        assertFocused("Ajustes")
        back()
        // Atrás desde la barra en otra pantalla vuelve a Inicio, con el foco en la barra.
        assertFocused("Inicio")
        press(Key.DirectionRight)
        assertEquals(card, compose.focusedLabel())
    }

    @Test fun atrasDesdeInicioSaleYAvisaSiSuenaMusica() {
        var exits = 0
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), onExit = { exits++ }) }
        compose.waitForIdle()
        back()
        assertFocused("Inicio")
        assertEquals(0, exits)
        back()
        assertEquals(1, exits)
    }

    @Test fun conMusicaSonandoSalirPregunta() {
        var exit: Boolean? = null
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), playing = true, onExit = { exit = it }) }
        compose.waitForIdle()
        back()
        back()
        assertEquals(null, exit)
        // El diálogo enfoca la primera acción: seguir escuchando en segundo plano.
        assertFocused("Seguir escuchando")
        press(Key.DirectionRight)
        assertFocused("Detener y salir")
        press(Key.DirectionCenter)
        assertEquals(true, exit)
    }

    @Test fun siLaListaCambiaElFocoNoSePierde() {
        var home by mutableStateOf(sampleHome())
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, home) }
        compose.waitForIdle()
        press(Key.DirectionDown, 3)
        assertFocused("Marea alta")
        // Llega un inicio nuevo sin esa fila: el foco sigue en algún elemento de la pantalla.
        home = home.copy(shelves = home.shelves.take(2))
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
        compose.onNode(isFocused()).assertExists()
    }

    @Test fun okEnLaBarraEntraEnLaPantallaYAtrasVuelveALaBarra() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome()) }
        compose.waitForIdle()
        back()
        press(Key.DirectionDown, 2)
        assertFocused("Videos")
        press(Key.DirectionCenter)
        assertFocused("Ver video")
        back()
        assertFocused("Videos")
        press(Key.DirectionRight)
        compose.onNode(isFocused()).assertExists()
    }

    private fun settle() {
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
    }

    @Test fun buscarEscribeConElTecladoYAtrasVuelveDeLosResultadosAlTeclado() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), initial = TvRoutes.SEARCH) }
        compose.waitForIdle()
        assertEquals("A", compose.focusedLabel())
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        compose.onAllNodesWithContentDescription("Búsqueda: ba").onFirst().assertExists()
        // Abajo por índice hasta la fila de acciones y a la derecha hasta Buscar.
        press(Key.DirectionDown, 4)
        assertEquals("Espacio", compose.focusedLabel())
        press(Key.DirectionRight, 3)
        assertEquals("Buscar", compose.focusedLabel())
        press(Key.DirectionCenter)
        settle()
        press(Key.DirectionDown)
        val card = compose.focusedLabel()
        assertTrue("El foco debería estar en una canción y está en «$card»", (0 until 10).any { card.contains(sampleSong(it).title) })
        press(Key.DirectionRight)
        // Atrás desde los resultados vuelve a la última tecla, no a la barra.
        back()
        assertEquals("Buscar", compose.focusedLabel())
        press(Key.DirectionLeft)
        assertEquals("Limpiar", compose.focusedLabel())
        // Desde el teclado, Atrás sigue la regla general: barra lateral.
        back()
        press(Key.DirectionDown)
        assertFocused("Videos")
    }

    @Test fun bibliotecaAbreUnaPlaylistYAtrasVuelveALaMismaTarjeta() {
        var played: MusicItem? = null
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), initial = TvRoutes.LIBRARY, onPlay = { played = it }) }
        compose.waitForIdle()
        assertFocused(sampleSong(30).title)
        press(Key.DirectionDown)
        assertFocused("Mix Otra frecuencia")
        press(Key.DirectionRight)
        assertFocused("Mix Luz de noviembre")
        press(Key.DirectionCenter)
        settle()
        assertFocused("Reproducir")
        compose.onAllNodesWithText("PLAYLIST · YOUTUBE MUSIC").onFirst().assertExists()
        press(Key.DirectionDown, 2)
        assertFocused(sampleSong(11).title)
        press(Key.DirectionCenter)
        assertEquals(MusicItem.SongItem(sampleSong(11).copy(durationSec = 201)), played)
        back()
        settle()
        assertFocused("Mix Luz de noviembre")
        back()
        assertFocused("Biblioteca")
    }

    @Test fun unArtistaAbreUnAlbumYAtrasDesandaElCamino() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), initial = TvRoutes.SEARCH) }
        compose.waitForIdle()
        // Del teclado a «Abiertos hace poco»: el artista.
        press(Key.DirectionDown, 5)
        assertFocused(sampleArtist(0).name)
        press(Key.DirectionCenter)
        settle()
        assertFocused("Reproducir")
        // Cinco populares y, debajo, la fila de álbumes.
        press(Key.DirectionDown, 6)
        val album = compose.focusedLabel()
        assertTrue(album, (0 until 6).any { album.startsWith(sampleAlbum(it).title + ",") })
        press(Key.DirectionCenter)
        settle()
        assertFocused("Reproducir")
        compose.onAllNodesWithText("ÁLBUM").onFirst().assertExists()
        back()
        settle()
        assertEquals(album, compose.focusedLabel())
        back()
        settle()
        assertFocused(sampleArtist(0).name)
    }

    @Test fun bibliotecaVaciaLlevaABuscar() {
        val empty = app.ondara.tv.library.TvLibraryState.build(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), initial = TvRoutes.LIBRARY, library = empty) }
        compose.waitForIdle()
        assertFocused("Buscar música")
        press(Key.DirectionRight)
        assertFocused("Abrir Ajustes")
        press(Key.DirectionLeft)
        press(Key.DirectionCenter)
        settle()
        assertEquals("A", compose.focusedLabel())
    }

    @Test fun elTextoDelTelefonoAbreBuscar() {
        val open = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), openSearch = open) }
        compose.waitForIdle()
        assertFocused("Reproducir")
        open.tryEmit(Unit)
        settle()
        assertEquals("A", compose.focusedLabel())
    }

    @Test fun reproducirAbreReproduciendoYLosBotonesFuncionanConLaCruceta() {
        val started = MutableSharedFlow<Long>(extraBufferCapacity = 1)
        var player by mutableStateOf<PlayerState?>(null)
        val calls = mutableListOf<String>()
        val actions = TvPlayerActions(
            toggle = { calls += "pausa" },
            next = { calls += "siguiente" },
            previous = { calls += "anterior" },
            skipTo = { calls += "salto $it" },
        )
        compose.setContent {
            TestTvApp(
                PerformanceTier.LIGHT,
                sampleHome(),
                onPlay = {
                    player = samplePlayer()
                    started.tryEmit(SystemClock.uptimeMillis())
                },
                player = player,
                playerActions = actions,
                openPlayer = started,
            )
        }
        compose.waitForIdle()
        // Sin cola no hay «Reproduciendo» en la barra.
        assertEquals(0, compose.onAllNodesWithContentDescription("Reproduciendo").fetchSemanticsNodes().size)
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused("Pausar")
        assertEquals(1, compose.onAllNodesWithContentDescription("Reproduciendo").fetchSemanticsNodes().size)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        assertFocused("Siguiente")
        press(Key.DirectionCenter)
        press(Key.DirectionLeft, 2)
        assertFocused("Anterior")
        press(Key.DirectionCenter)
        // Abajo, a la cola (la primera tarjeta, que queda debajo de Anterior): OK salta a esa canción y el foco vuelve
        // a Pausar, porque la tarjeta deja la fila.
        press(Key.DirectionDown)
        assertFocused(sampleSong(4).title)
        press(Key.DirectionCenter)
        player = samplePlayer().copy(currentIndex = 1)
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertFocused("Pausar")
        assertEquals(listOf("pausa", "siguiente", "anterior", "salto 1"), calls)
    }

    @Test fun alSubirDesdeLaColaElEscenarioSeVeEnteroOtraVez() {
        val started = MutableSharedFlow<Long>(extraBufferCapacity = 1)
        var player by mutableStateOf<PlayerState?>(null)
        compose.setContent {
            TestTvApp(
                PerformanceTier.LIGHT,
                sampleHome(),
                onPlay = {
                    player = samplePlayer()
                    started.tryEmit(SystemClock.uptimeMillis())
                },
                player = player,
                openPlayer = started,
            )
        }
        compose.waitForIdle()
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused("Pausar")
        press(Key.DirectionDown)
        assertFocused(sampleSong(4).title)
        press(Key.DirectionUp)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertTrue(compose.focusedLabel().let { it.contains("Pausar") || it.contains("Anterior") })
        // Lo de más arriba del escenario (la línea «REPRODUCIENDO», bajo la portada) vuelve a estar dentro de la pantalla.
        val top = compose.onAllNodesWithText("REPRODUCIENDO", substring = true).onFirst().fetchSemanticsNode().boundsInRoot.top
        assertTrue("El escenario sigue cortado por arriba (línea de estado en $top px)", top >= 0f)
        val list = compose.onAllNodes(hasScrollAction()).onFirst().fetchSemanticsNode()
        assertEquals(0f, list.config[SemanticsProperties.VerticalScrollAxisRange].value(), 0.5f)
    }

    private fun assertListAtTop(screen: String) {
        val list = compose.onAllNodes(hasScrollAction()).onFirst().fetchSemanticsNode()
        assertEquals("$screen sigue cortado por arriba", 0f, list.config[SemanticsProperties.VerticalScrollAxisRange].value(), 0.5f)
    }

    @Test fun alSubirAlCartelDeInicioSeVeEntero() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome()) }
        compose.waitForIdle()
        assertFocused("Reproducir")
        press(Key.DirectionDown, 2)
        press(Key.DirectionUp, 2)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertFocused("Reproducir")
        assertListAtTop("Inicio")
    }

    @Test fun alSubirAlCartelDeVideosSeVeEntero() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), initial = TvRoutes.VIDEOS) }
        compose.waitForIdle()
        assertFocused("Ver video")
        press(Key.DirectionDown, 2)
        press(Key.DirectionUp, 2)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertFocused("Ver video")
        assertListAtTop("Videos")
    }

    @Test fun siLaColaSeVaciaVuelveAInicioSinPerderElFoco() {
        var player by mutableStateOf<PlayerState?>(samplePlayer())
        val started = MutableSharedFlow<Long>(extraBufferCapacity = 1)
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), player = player, openPlayer = started) }
        compose.waitForIdle()
        started.tryEmit(SystemClock.uptimeMillis())
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused("Pausar")
        player = null
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertEquals(0, compose.onAllNodesWithContentDescription("Reproduciendo").fetchSemanticsNodes().size)
        assertTrue(compose.onAllNodes(isFocused()).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun elDialogoDeActualizacionTieneElFocoYElGuardianNoSeLoQuita() {
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), update = TvUpdateState.Available(sampleUpdate())) }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused("Actualizar")
        press(Key.DirectionRight)
        assertFocused("Más tarde")
    }

    private fun card(video: app.ondara.core.model.Song) = "${video.title}, ${video.artistLine}"

    /** Pasa [ms] sin teclas: el reloj de Compose (las esperas) y el del sistema (la hora de la última tecla). */
    private fun idle(ms: Long) {
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }

    @Test fun videosDelCartelALasFilasYAtras() {
        var played: Pair<String, Int>? = null
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), onPlayVideo = { row, index -> played = row.key to index }) }
        compose.waitForIdle()
        back()
        press(Key.DirectionDown, 2)
        assertFocused("Videos")
        press(Key.DirectionCenter)
        // Al entrar, el foco va al botón del cartel.
        assertFocused("Ver video")
        press(Key.DirectionDown)
        assertFocused(card(sampleVideo(0)))
        press(Key.DirectionRight)
        assertFocused(card(sampleVideo(1)))
        // La tarjeta con foco queda alineada al inicio: abajo va a la primera de la fila siguiente, justo debajo.
        press(Key.DirectionDown)
        assertFocused(card(sampleVideo(10)))
        press(Key.DirectionUp)
        // La fila de arriba recuerda su tarjeta.
        assertFocused(card(sampleVideo(1)))
        press(Key.DirectionUp)
        assertFocused("Ver video")
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        assertEquals("for-you" to 1, played)
        // Atrás: a la barra (en Videos) y luego a Inicio.
        back()
        assertFocused("Videos")
        back()
        assertFocused("Inicio")
    }

    @Test fun elCartelReproduceSuVideoConSuFila() {
        var played: Pair<String, Int>? = null
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), initial = TvRoutes.VIDEOS, onPlayVideo = { row, index -> played = row.key to index }) }
        compose.waitForIdle()
        assertFocused("Ver video")
        press(Key.DirectionCenter)
        assertEquals("for-you" to 0, played)
    }

    @Test fun okEnUnVideoAbreReproduciendoEnModoVideoYElAmbienteLlegaAntes() {
        val started = MutableSharedFlow<Long>(extraBufferCapacity = 1)
        var player by mutableStateOf<PlayerState?>(null)
        compose.setContent {
            TestTvApp(
                PerformanceTier.LIGHT,
                sampleHome(),
                initial = TvRoutes.VIDEOS,
                onPlayVideo = { _, _ ->
                    player = sampleWatching()
                    started.tryEmit(SystemClock.uptimeMillis())
                },
                player = player,
                stage = sampleWatchStage(),
                openPlayer = started,
            )
        }
        compose.waitForIdle()
        press(Key.DirectionDown)
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused("Pausar")
        // La letra no se muestra en modo vídeo (su interruptor sigue ahí, apagado).
        assertEquals(0, compose.onAllNodesWithText("Sin letra", substring = true).fetchSemanticsNodes().size)
        // A los 2 s sin teclas se apartan los controles: la primera tecla solo los devuelve.
        idle(2_500)
        press(Key.DirectionRight)
        assertFocused("Pausar")
        press(Key.DirectionRight)
        assertFocused("Siguiente")
    }

    @Test fun fueraDelModoVideoElAmbienteEsperaMas() {
        val stage = sampleWatchStage().copy(video = app.ondara.core.domain.VideoModeState.Playing(samplePlayer().current!!.id))
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), player = samplePlayer(), stage = stage, initial = TvRoutes.NOW) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused("Pausar")
        // Con música (no desde Videos) los controles siguen a los 2,5 s: la tecla actúa.
        idle(2_500)
        press(Key.DirectionRight)
        assertFocused("Siguiente")
    }

    @Test fun unaCargaLentaNoQuitaLaPantallaSiElUsuarioSiguioNavegando() {
        val started = MutableSharedFlow<Long>(extraBufferCapacity = 1)
        compose.setContent { TestTvApp(PerformanceTier.LIGHT, sampleHome(), player = samplePlayer(), openPlayer = started) }
        compose.waitForIdle()
        val requestedAt = SystemClock.uptimeMillis()
        compose.mainClock.advanceTimeBy(500)
        press(Key.DirectionDown)
        // La playlist termina de cargar después de que el usuario se moviera: se queda donde está.
        started.tryEmit(requestedAt)
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertFocused(sampleSong(1).title)
    }
}
