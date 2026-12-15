package app.ondara.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.ondara.core.designsystem.component.OndaraBackground
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.Album
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.Playlist
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.LocalMixCoverDispatcher
import app.ondara.core.ui.Nav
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
        compose.scrollHomeTo("hero")
        compose.onNodeWithText("En reproducción").assertIsDisplayed()
        compose.onNodeWithText("Otra frecuencia - Aurora").assertIsDisplayed()
        compose.onNodeWithText("Pausa").assertIsDisplayed()
        compose.scrollHomeTo("recent")
        compose.onNodeWithText("Escuchado recientemente").assertIsDisplayed()
    }

    @Test
    fun continuar() {
        capturar(estado(songs()), "continue")
        compose.scrollHomeTo("hero")
        compose.onNodeWithText("Continuar").assertIsDisplayed()
        compose.onNodeWithText("Reproducir").assertIsDisplayed()
        compose.onNodeWithContentDescription("Siguiente destacado").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Reproducciones aleatorias").assertIsDisplayed()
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
        compose.onNodeWithText("¡Gacha por aquí!").assertIsDisplayed()
        compose.onNodeWithText("Reproducciones aleatorias").assertIsDisplayed()
        compose.onNodeWithText("¡¡girar!!").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(HomeEvent.RollDice(animate = false), event) }
        compose.scrollHomeTo("hero")
        compose.onNodeWithContentDescription("Siguiente destacado").performClick()
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Abrir").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(HomeEvent.Open(items.first(), state.shelves.first()), event)
        }
        compose.scrollHomeTo("discover")
        compose.onNodeWithText("Luz de noviembre").assertIsDisplayed()
    }

    @Test
    fun primeraAperturaSinCatalogo() {
        val state = HomeUiState(loading = false, catalogLoading = false, settings = UserSettings())
        capturar(state, "without_catalog")
        compose.scrollHomeTo("catalog-empty")
        compose.onNodeWithText("Buscar música").assertIsDisplayed()
        compose.onNodeWithText("Reintentar").assertIsDisplayed()
        compose.onNodeWithText("Ir a descargas").assertIsDisplayed()
    }

    @Test
    fun deslizarLaPortadaCambiaElDestacadoSinReproducir() {
        val song = MusicItem.SongItem(songs().first())
        val playlist = MusicItem.PlaylistItem(Playlist("lista", "Selección de prueba", thumbnailUrl = cover(1)))
        val album = MusicItem.AlbumItem(Album("album", "Álbum de prueba", thumbnailUrl = cover(2)))
        val shelf = HomeShelf("Descubre música", items = listOf(song, playlist, album))
        val opened = mutableListOf<HomeEvent.Open>()
        capturar(HomeUiState(loading = false, catalogLoading = false, shelves = listOf(shelf)), "carousel") {
            if (it is HomeEvent.Open) opened += it
        }
        compose.scrollHomeTo("hero")
        val cover = compose.onNodeWithContentDescription("Carrusel de Inicio")
        cover.performTouchInput { swipe(Offset(width * .8f, height * .3f), Offset(width * .2f, height * .3f)) }
        compose.mainClock.advanceTimeBy(400)
        compose.runOnIdle { assertEquals(emptyList<HomeEvent.Open>(), opened) }
        compose.onNodeWithText("Abrir").performClick()
        cover.performTouchInput { swipe(Offset(width * .8f, height * .3f), Offset(width * .2f, height * .3f)) }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Abrir").performClick()
        cover.performTouchInput { swipe(Offset(width * .2f, height * .3f), Offset(width * .8f, height * .3f)) }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("Abrir").performClick()
        compose.runOnIdle {
            assertEquals(listOf(song, playlist, song).map { HomeEvent.Open(it, shelf) }, opened)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun carruselRetratoLigero() = capturarTipos(PerformanceTier.LIGHT, replay = true)

    @Test
    @Config(qualifiers = "w360dp-h800dp-mdpi")
    fun carruselRetratoCompleto() = capturarTipos(PerformanceTier.FULL, replay = true)

    @Test
    @Config(qualifiers = "w300dp-h400dp-mdpi")
    fun carruselCompacto() = capturarTipos(PerformanceTier.LIGHT)

    @Test
    @Config(qualifiers = "w800dp-h360dp-land-mdpi")
    fun carruselHorizontal() = capturarTipos(PerformanceTier.LIGHT)

    @Test
    @Config(qualifiers = "w2560dp-h1600dp-land-mdpi")
    fun carruselTableta() = capturarTipos(PerformanceTier.FULL)

    private fun capturarTipos(policy: PerformanceTier, replay: Boolean = false) {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText()).withAppearance(appearance)
        val songs = songs()
        val initial = estado(songs)
        val state = if (replay) initial.copy(personal = initial.personal.copy(replay = songs, replayYear = 2026)) else initial
        val events = mutableListOf<HomeEvent>()
        compose.setContent {
            OndaraTheme(spec, reduceMotion = false, animateColors = false, tier = policy) {
                OndaraBackground { HomeContent(state, events::add, greetingText = "Buenos días") }
            }
        }
        compose.mainClock.advanceTimeBy(256)
        val window = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val carousel = compose.onNodeWithContentDescription("Carrusel de Inicio")
        assertTrue(carousel.fetchSemanticsNode().boundsInRoot.width <= minOf(window.width, 961f))
        val slides = buildList {
            if (replay) add(Triple("Tu Replay 2026", "Ver", "replay"))
            add(Triple("Continuar", "Reproducir", "continuar"))
            add(Triple("Reproducciones aleatorias", "¡¡girar!!", "azar"))
            add(Triple("Mix Descubrir", "Abrir", "destacado"))
        }
        for ((title, action, name) in slides) {
            val label = hasText(title)
            val heroLabel = if (name == "destacado") label and SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) else label
            compose.onNode(heroLabel).assertIsDisplayed()
            compose.onNodeWithText(action).assertIsDisplayed()
            if (name == "replay") {
                compose.onNodeWithText("Ver").performClick()
                compose.runOnIdle { assertEquals(HomeEvent.Navigate(Nav.Playlist(MixIds.REPLAY)), events.last()) }
                compose.onNodeWithText("Compartir").assertIsDisplayed().performClick()
                compose.runOnIdle { assertEquals(HomeEvent.ShareReplay, events.last()) }
            }
            compose.onNodeWithContentDescription("Abrir perfil").assertIsDisplayed()
            compose.onRoot().captureRoboImage(
                "build/outputs/roborazzi/hero_${window.width.toInt()}x${window.height.toInt()}_${appearance.lowercase()}_${policy.name.lowercase()}_$name.png",
            )
            compose.onNodeWithContentDescription("Siguiente destacado").performClick()
            compose.mainClock.advanceTimeBy(1_300)
        }
    }

    private fun capturar(state: HomeUiState, name: String, onEvent: (HomeEvent) -> Unit = {}) {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText()).withAppearance(appearance)
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                CompositionLocalProvider(LocalMixCoverDispatcher provides Dispatchers.Unconfined) {
                    OndaraBackground { HomeContent(state, onEvent, greetingText = "Buenos días") }
                }
            }
        }
        compose.mainClock.advanceTimeBy(64)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/home_mochy_${name}_${appearance.lowercase()}.png")
    }

    private fun songs() = listOf("Otra frecuencia", "Luz de noviembre", "Mar abierto", "Órbita").mapIndexed { i, title ->
        Song("cancion-$i", title, listOf(ArtistRef("aurora", "Aurora")), thumbnailUrl = cover(i))
    }

    private fun estado(songs: List<Song>) = HomeUiState(
        loading = false, catalogLoading = false, historyLoaded = true, hasHistory = true,
        settings = UserSettings(profileName = "Luna", accountsBannerDismissed = true),
        recent = songs.map { MusicItem.SongItem(it) },
        history = songs,
        randomHistory = songs,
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

internal fun ComposeContentTestRule.scrollHomeTo(key: String) {
    onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and hasScrollToIndexAction())
        .performScrollToKey(key)
}
