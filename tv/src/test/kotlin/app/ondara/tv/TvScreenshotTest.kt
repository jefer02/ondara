package app.ondara.tv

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
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.model.PerformanceTier
import app.ondara.core.tvui.TvTheme
import app.ondara.tv.home.TvHomeState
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

/**
 * Capturas de 1920 × 1080 (960 × 540 dp en xhdpi, modo televisor) de cada pantalla en los tres niveles visuales.
 * Salen en `tv/build/outputs/roborazzi/`. Son de Robolectric: muestran el diseño, no la fluidez.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class TvScreenshotTest(private val tier: PerformanceTier) {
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

    @Test fun inicioConFocoEnUnaTarjeta() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false) }
        compose.waitForIdle()
        press(Key.DirectionDown)
        shot("inicio")
    }

    @Test fun inicioConElBotonDestacado() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false) }
        shot("inicio_destacado")
    }

    @Test fun inicioConLoQueSuena() {
        compose.setContent { TestTvApp(tier, sampleHome().copy(featuredPlaying = true), reduceMotion = false) }
        shot("inicio_sonando")
    }

    @Test fun barraLateralAbierta() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false) }
        compose.waitForIdle()
        press(Key.DirectionDown)
        press(Key.DirectionLeft, 2)
        shot("barra_lateral")
    }

    @Test fun inicioCargando() {
        compose.setContent { TestTvApp(tier, TvHomeState(loading = true), reduceMotion = false) }
        shot("inicio_cargando")
    }

    @Test fun inicioSinInternet() {
        compose.setContent { TestTvApp(tier, TvHomeState(loading = false, error = "sin red"), reduceMotion = false) }
        shot("inicio_sin_internet")
    }

    @Test fun inicioVacio() {
        compose.setContent { TestTvApp(tier, TvHomeState(loading = false), reduceMotion = false) }
        shot("inicio_vacio")
    }

    @Test fun ajustes() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false) }
        compose.waitForIdle()
        press(Key.DirectionLeft)
        press(Key.DirectionDown, 4)
        press(Key.DirectionCenter)
        press(Key.DirectionDown)
        shot("ajustes")
    }

    @Test fun buscarVacio() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.SEARCH, voice = true) }
        compose.waitForIdle()
        shot("buscar")
    }

    @Test fun buscarEscribiendo() {
        compose.setContent {
            TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.SEARCH, search = sampleTyping(), searchQuery = "aur", voice = true)
        }
        compose.waitForIdle()
        // Derecha al final de la fila sale del teclado a las sugerencias.
        press(Key.DirectionRight, 10)
        shot("buscar_escribiendo")
    }

    @Test fun buscarResultados() {
        compose.setContent {
            TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.SEARCH, search = sampleResults("aurora"), searchQuery = "aurora")
        }
        compose.waitForIdle()
        press(Key.DirectionDown, 5)
        press(Key.DirectionRight)
        shot("buscar_resultados")
    }

    @Test fun buscarCargando() {
        val loading = sampleResults("aurora").let { panel ->
            panel.copy(results = app.ondara.tv.search.TvSearchResults.build(app.ondara.tv.search.TvResultKind.entries.associateWith { app.ondara.tv.search.TvRowLoad.Loading }))
        }
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.SEARCH, search = loading, searchQuery = "aurora") }
        compose.waitForIdle()
        shot("buscar_cargando")
    }

    @Test fun buscarSinResultados() {
        compose.setContent {
            TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.SEARCH, search = sampleNoResults("zqxv"), searchQuery = "zqxv")
        }
        compose.waitForIdle()
        shot("buscar_sin_resultados")
    }

    @Test fun biblioteca() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.LIBRARY) }
        compose.waitForIdle()
        press(Key.DirectionDown)
        shot("biblioteca")
    }

    @Test fun bibliotecaVacia() {
        val empty = app.ondara.tv.library.TvLibraryState.build(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.LIBRARY, library = empty) }
        compose.waitForIdle()
        shot("biblioteca_vacia")
    }

    @Test fun detalleDeAlbum() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.LIBRARY) }
        compose.waitForIdle()
        press(Key.DirectionDown, 2)
        press(Key.DirectionCenter)
        compose.mainClock.advanceTimeBy(400)
        compose.waitForIdle()
        press(Key.DirectionDown)
        shot("detalle_album")
    }

    @Test fun detalleDeArtista() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.LIBRARY) }
        compose.waitForIdle()
        press(Key.DirectionDown, 3)
        press(Key.DirectionCenter)
        shot("detalle_artista")
    }

    @Test fun salirConMusica() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, playing = true) }
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/tv_salir_$name.png")
    }

    @Test fun reproduciendo() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, player = samplePlayer(), stage = sampleStage(), initial = TvRoutes.NOW) }
        compose.waitForIdle()
        shot("reproduciendo")
    }

    @Test fun reproduciendoBuscandoLetra() {
        val stage = sampleStage(lyrics = app.ondara.tv.player.TvLyricsState.Loading)
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, player = samplePlayer(), stage = stage, initial = TvRoutes.NOW) }
        compose.waitForIdle()
        shot("reproduciendo_cargando_letra")
    }

    @Test fun reproduciendoSinPanelDeLetra() {
        compose.setContent {
            TestTvApp(tier, sampleHome(), reduceMotion = false, player = samplePlayer(), stage = sampleStage(lyricsEnabled = false), initial = TvRoutes.NOW)
        }
        compose.waitForIdle()
        shot("reproduciendo_sin_letra")
    }

    @Test fun reproduciendoInterruptorDeLetraEnfocado() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, player = samplePlayer(), stage = sampleStage(), initial = TvRoutes.NOW) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(800)
        press(Key.DirectionRight, 2)
        shot("reproduciendo_interruptor")
    }

    @Test fun reproduciendoColaEnfocada() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, player = samplePlayer(), stage = sampleStage(), initial = TvRoutes.NOW) }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(800)
        press(Key.DirectionDown)
        shot("reproduciendo_cola")
    }

    @Test fun videosConFocoEnUnaTarjeta() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.VIDEOS) }
        compose.waitForIdle()
        press(Key.DirectionDown)
        shot("videos")
    }

    @Test fun videosConElCartel() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.VIDEOS) }
        shot("videos_destacado")
    }

    @Test fun videosCargando() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.VIDEOS, videos = app.ondara.tv.videos.TvVideosState(loading = true)) }
        shot("videos_cargando")
    }

    @Test fun videosSinInternet() {
        val state = app.ondara.tv.videos.TvVideosState(loading = false, error = "sin red")
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, initial = TvRoutes.VIDEOS, videos = state) }
        shot("videos_sin_internet")
    }

    @Test fun reproduciendoEnModoVideo() {
        compose.setContent {
            TestTvApp(tier, sampleHome(), reduceMotion = false, player = sampleWatching(), stage = sampleWatchStage(), initial = TvRoutes.NOW)
        }
        compose.waitForIdle()
        shot("reproduciendo_modo_video")
    }

    @Test fun reproduciendoEnModoVideoSinTocarElControl() {
        compose.setContent {
            TestTvApp(tier, sampleHome(), reduceMotion = false, player = sampleWatching(), stage = sampleWatchStage(), initial = TvRoutes.NOW)
        }
        compose.waitForIdle()
        // La espera del modo ambiente compara con la hora del sistema: se adelantan los dos relojes.
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(3_000))
        compose.mainClock.advanceTimeBy(3_000)
        shot("reproduciendo_modo_video_ambiente")
    }

    @Test fun actualizacionDisponible() {
        compose.setContent { TestTvApp(tier, sampleHome(), reduceMotion = false, update = app.ondara.tv.update.TvUpdateState.Available(sampleUpdate())) }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/tv_actualizacion_$name.png")
    }

    @Test fun primerInicio() {
        compose.setContent {
            TvTheme(ondaraSpec, tier = tier, reduceMotion = false) {
                androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides androidx.compose.ui.graphics.Color.White) {
                    TvIntro(onMeasured = {})
                }
            }
        }
        shot("primer_inicio")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun tiers() = PerformanceTier.entries.map { arrayOf<Any>(it) }
    }
}
