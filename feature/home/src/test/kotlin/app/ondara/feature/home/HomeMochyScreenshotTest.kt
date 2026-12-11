package app.ondara.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import app.ondara.core.designsystem.component.OndaraBackground
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.Album
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.LocalMixCoverDispatcher
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.ByteBuffer
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Inicio con la interfaz de Mochy en el tema Ondara (REF 10, paneles 11 y 18), en claro y oscuro. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
@OptIn(DelicateCoilApi::class)
class HomeMochyScreenshotTest(private val appearance: String) {
    @get:Rule val compose = createComposeRule()

    private var imageLoader: ImageLoader? = null

    @Before
    fun prepararCapturas() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
        compose.mainClock.autoAdvance = false
        val images = Colors.mapIndexed { index, color -> cover(index) to portada(color) }.toMap()
        imageLoader = ImageLoader.Builder(ApplicationProvider.getApplicationContext())
            .memoryCache(null).diskCache(null).interceptorCoroutineContext(EmptyCoroutineContext)
            .components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult =
                        SuccessResult(images.getValue(chain.request.data.toString()), chain.request, DataSource.MEMORY_CACHE)
                })
            }
            .build().also { SingletonImageLoader.setUnsafe(it) }
    }

    @After
    fun restaurarCoil() {
        imageLoader?.let {
            SingletonImageLoader.reset()
            it.shutdown()
        }
    }

    @Test
    fun logoDeEntradaSeDesplazaDesdeElCentroAlEncabezado() {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText()).withAppearance(appearance)
        var finished = false
        compose.setContent {
            OndaraTheme(spec, reduceMotion = false, animateColors = false) {
                HomeLogoIntro(ink = OndaraTheme.colors.onBackground, onFinished = { finished = true })
            }
        }
        compose.mainClock.advanceTimeBy(64)
        val logo = compose.onNodeWithContentDescription("Logotipo de Ondara")
        val initial = logo.fetchSemanticsNode().boundsInRoot.center
        assertEquals(compose.onRoot().fetchSemanticsNode().boundsInRoot.center.y, initial.y, 2f)
        compose.mainClock.advanceTimeBy(480)
        val moving = logo.fetchSemanticsNode().boundsInRoot.center
        assertTrue(moving.y < initial.y && moving.x < initial.x)
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { assertTrue(finished) }
    }

    @Test
    fun enReproduccion() {
        val songs = songs()
        capturar(estado(songs).copy(nowPlaying = songs.first(), isPlaying = true), "playing")
        compose.onNodeWithText("En reproducción").assertIsDisplayed()
        compose.onNodeWithText("Otra frecuencia - Aurora").assertIsDisplayed()
        compose.onNodeWithText("Pausa").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToIndex(1)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Escuchado recientemente").assertIsDisplayed()
    }

    @Test
    fun carruselUnicoAvanzaCadaCuatroSegundosYPermiteGirarElDado() {
        val events = mutableListOf<HomeEvent>()
        mostrar(estado(songs()), reduceMotion = false, onEvent = events::add)
        compose.mainClock.advanceTimeBy(64)
        compose.onAllNodesWithContentDescription("Carrusel de Inicio").assertCountEquals(1)
        compose.onNodeWithText("Continuar").assertIsDisplayed()

        compose.mainClock.advanceTimeBy(3_700)
        compose.onNodeWithText("Continuar").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(900)
        val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
        compose.onNode(hasText("Mix Descubrir") and heading).assertIsDisplayed()

        compose.onNodeWithContentDescription("Pausar cambio de sección").performClick()
        compose.mainClock.advanceTimeBy(4_500)
        compose.onNode(hasText("Mix Descubrir") and heading).assertIsDisplayed()
        compose.onNodeWithContentDescription("Siguiente sección").performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNode(hasText("Faro") and heading).assertIsDisplayed()
        compose.runOnIdle { assertTrue(HomeEvent.PlayRandom !in events) }

        compose.onNodeWithContentDescription("Elegir canción al azar").performClick()
        compose.mainClock.advanceTimeBy(700)
        compose.onNode(hasText("Música aleatoria") and heading).assertIsDisplayed()
        compose.onNodeWithText("Girar").performClick()
        compose.runOnIdle { assertEquals(2, events.count { it == HomeEvent.PlayRandom }) }
    }

    @Test
    fun continuar() {
        capturar(estado(songs()), "continue")
        compose.onNodeWithText("Continuar").assertIsDisplayed()
        compose.onNodeWithText("Reproducir").assertIsDisplayed()
    }

    @Test
    fun primeraAperturaConCatalogoPublico() {
        val items = songs().map(MusicItem::SongItem)
        val state = HomeUiState(
            loading = false, catalogLoading = false, historyLoaded = true, settings = UserSettings(),
            shelves = listOf(HomeShelf("Descubre música", items = items)),
        )
        var event: HomeEvent? = null
        capturar(state, "first_open") { event = it }
        compose.onNodeWithText("Abrir").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(HomeEvent.Open(items.first(), state.shelves.first()), event)
        }
        compose.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
            .performScrollToIndex(1)
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText("Luz de noviembre").assertIsDisplayed()
    }

    @Test
    fun primeraAperturaSinCatalogo() {
        val state = HomeUiState(loading = false, catalogLoading = false, settings = UserSettings())
        capturar(state, "without_catalog")
        compose.onNodeWithText("Buscar música").assertIsDisplayed()
        compose.onNodeWithText("Reintentar").assertIsDisplayed()
        compose.onNodeWithText("Ir a descargas").assertIsDisplayed()
    }

    @Test
    fun tocarYDeslizarLaPortadaCambiaElDestacadoSinReproducir() {
        val song = MusicItem.SongItem(songs().first())
        val playlist = MusicItem.PlaylistItem(Playlist("lista", "Selección de prueba", thumbnailUrl = cover(1)))
        val album = MusicItem.AlbumItem(Album("album", "Álbum de prueba", thumbnailUrl = cover(2)))
        val shelf = HomeShelf("Descubre música", items = listOf(song))
        val playlists = HomeShelf("Listas", items = listOf(playlist))
        val albums = HomeShelf("Álbumes", items = listOf(album))
        val opened = mutableListOf<HomeEvent.Open>()
        capturar(HomeUiState(loading = false, catalogLoading = false, shelves = listOf(shelf, playlists, albums)), "carousel") {
            if (it is HomeEvent.Open) opened += it
        }
        val cover = compose.onNodeWithContentDescription("Carrusel de Inicio")
        cover.performTouchInput { click(Offset(center.x, height * 0.3f)) }
        compose.runOnIdle { assertEquals(emptyList<HomeEvent.Open>(), opened) }
        compose.onNodeWithText("Abrir").performClick()
        cover.performTouchInput { swipe(Offset(width * .8f, height * .3f), Offset(width * .2f, height * .3f)) }
        compose.onNodeWithText("Abrir").performClick()
        cover.performTouchInput { swipe(Offset(width * .2f, height * .3f), Offset(width * .8f, height * .3f)) }
        compose.onNodeWithText("Abrir").performClick()
        compose.runOnIdle {
            assertEquals(
                listOf(HomeEvent.Open(playlist, playlists), HomeEvent.Open(album, albums), HomeEvent.Open(playlist, playlists)),
                opened,
            )
        }
    }

    private fun capturar(state: HomeUiState, name: String, onEvent: (HomeEvent) -> Unit = {}) {
        mostrar(state, onEvent = onEvent)
        compose.mainClock.advanceTimeBy(64)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/home_mochy_${name}_${appearance.lowercase()}.png")
    }

    private fun mostrar(state: HomeUiState, reduceMotion: Boolean = true, onEvent: (HomeEvent) -> Unit = {}) {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText()).withAppearance(appearance)
        compose.setContent {
            OndaraTheme(spec, reduceMotion = reduceMotion, animateColors = false) {
                CompositionLocalProvider(LocalMixCoverDispatcher provides Dispatchers.Unconfined) {
                    OndaraBackground { HomeContent(state, onEvent, greetingText = "Buenos días") }
                }
            }
        }
    }

    private fun songs() = listOf("Otra frecuencia", "Luz de noviembre", "Mar abierto", "Órbita").mapIndexed { i, title ->
        Song("cancion-$i", title, listOf(ArtistRef("aurora", "Aurora")), thumbnailUrl = cover(i))
    }

    private fun estado(songs: List<Song>) = HomeUiState(
        loading = false, catalogLoading = false, historyLoaded = true, hasHistory = true,
        settings = UserSettings(profileName = "Luna", accountsBannerDismissed = true),
        recent = songs.map { MusicItem.SongItem(it) },
        personal = PersonalHome(
            mixes = listOf(Playlist(MixIds.DISCOVER, "Mix Descubrir", author = "40 canciones", songCount = 40, artworkUrls = listOf(1, 2, 3).map(::cover))),
            releases = listOf(MusicItem.AlbumItem(Album("al", "Faro", listOf(ArtistRef("b", "Bruma")), year = 2026, thumbnailUrl = cover(4)))),
        ),
    )

    private fun cover(index: Int) = "file:///mochy_home_$index.png"

    private fun portada(color: Int) = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
        eraseColor(color)
        val canvas = Canvas(this)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = 0xB8FFD6A0.toInt() }
        canvas.drawCircle(width * 0.38f, height * 0.35f, width * 0.27f, paint)
    }.asImage()

    companion object {
        private val Colors = listOf(0xFF865576.toInt(), 0xFF344969.toInt(), 0xFF687D62.toInt(), 0xFF306D75.toInt(), 0xFFA85145.toInt())

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = listOf("DARK", "LIGHT")
    }
}
