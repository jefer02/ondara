package app.ondara.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import app.ondara.core.designsystem.component.OndaraBackground
import app.ondara.core.designsystem.theme.ArtworkPalette
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MixIds
import app.ondara.core.model.MoodCategory
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.TopPick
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Captura reproducible de Inicio en los siete temas con portadas en memoria. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
@OptIn(DelicateCoilApi::class)
class HomeScreenshotTest(private val themeId: String) {
    @get:Rule val compose = createComposeRule()

    private var imageLoader: ImageLoader? = null

    @Before
    fun prepararCapturas() {
        // Inicializa java.nio antes de que Robolectric mida el texto.
        val warmup = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        warmup.copyPixelsToBuffer(ByteBuffer.allocate(16))
        warmup.recycle()
    }

    private fun instalarPortadas() {
        compose.mainClock.autoAdvance = false
        val images = CoverColors.mapIndexed { index, color -> coverUrl(index) to crearPortada(color) }.toMap()
        imageLoader = ImageLoader.Builder(ApplicationProvider.getApplicationContext())
            .memoryCache(null)
            .diskCache(null)
            .interceptorCoroutineContext(EmptyCoroutineContext)
            .components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val request = chain.request
                        return SuccessResult(images.getValue(request.data.toString()), request, DataSource.MEMORY_CACHE)
                    }
                })
            }
            .build()
            .also { SingletonImageLoader.setUnsafe(it) }
    }

    @After
    fun restaurarCoil() {
        imageLoader?.let {
            SingletonImageLoader.reset()
            it.shutdown()
        }
    }

    @Test
    fun capturaPorTema() {
        instalarPortadas()
        val state = estadoDeInicio()
        if (themeId == "cupertino" || themeId == "cupertino_dark") {
            CupertinoScreenshotScene(compose).capture(dark = themeId == "cupertino_dark", state, CoverColors.first())
            return
        }
        // Inicio clásico (el que conservan los temas personalizados); el de Mochy se prueba en HomeMochyScreenshotTest.
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/$themeId.json").readText()).copy(mochyChrome = false)
        compose.setContent {
            OndaraTheme(spec, Artwork, reduceMotion = true, animateColors = false) {
                CompositionLocalProvider(LocalMixCoverDispatcher provides Dispatchers.Unconfined) {
                    OndaraBackground { HomeContent(state, {}, greetingText = "Buenos días") }
                }
            }
        }
        // Aplica los resultados de Coil y el collage antes de capturar la raíz.
        compose.mainClock.advanceTimeBy(SettleMs)
        compose.scrollHomeTo("picks")
        compose.onAllNodesWithText("Selecciones para ti").onFirst().assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/home_$themeId.png")
    }

    private fun estadoDeInicio(): HomeUiState {
        val songs = listOf("Otra frecuencia (Sesión en vivo)", "Luz de noviembre", "Mar abierto").mapIndexed { index, title ->
            MusicItem.SongItem(Song("cancion-$index", title, listOf(ArtistRef("aurora", "Aurora")), thumbnailUrl = coverUrl(index)))
        }
        val mixes = listOf(
            Playlist(MixIds.DISCOVER, "Mix Descubrir", author = "40 canciones · Aurora", songCount = 40, artworkUrls = listOf(3, 4, 5).map(::coverUrl)),
            Playlist(MixIds.FAVORITES_MIX, "Mix Favoritos", author = "40 canciones · Aurora", songCount = 40, artworkUrls = listOf(4, 0, 1).map(::coverUrl)),
            Playlist(MixIds.NEW, "Mix Novedades", author = "40 canciones · Aurora", songCount = 40, artworkUrls = listOf(5, 2, 3).map(::coverUrl)),
        )
        val moods = listOf(MoodCategory("Calma", "calma", null, 0), MoodCategory("Concentración", "concentracion", null, 0))
        return HomeUiState(
            loading = false,
            catalogLoading = false,
            settings = UserSettings(profileName = "Luna", accountsBannerDismissed = true),
            historyLoaded = true,
            hasHistory = true,
            recent = songs,
            personal = PersonalHome(
                topPicks = listOf(TopPick("Música nueva para ti", MusicItem.PlaylistItem(mixes.first())), TopPick("Canción de tu historial", songs.first())),
                mixes = mixes,
            ),
            moods = moods,
            moodArtwork = moods.mapIndexed { index, mood -> mood to coverUrl(index) }.toMap(),
        )
    }

    private fun coverUrl(index: Int) = "file:///home_fixture_$index.png"

    private fun crearPortada(background: Int) = Bitmap.createBitmap(CoverEdge, CoverEdge, Bitmap.Config.ARGB_8888).apply {
        eraseColor(background)
        val canvas = Canvas(this)
        val edge = width.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CoverHighlight }
        canvas.drawCircle(edge * 0.38f, edge * 0.35f, edge * 0.27f, paint)
        paint.color = CoverShadow
        canvas.drawOval(-edge * 0.3f, edge * 0.53f, edge * 1.1f, edge * 1.23f, paint)
    }.asImage()

    companion object {
        private const val SettleMs = 64L
        private const val CoverEdge = 96
        private const val CoverHighlight = 0xB8FFD6A0.toInt()
        private const val CoverShadow = 0x6206222A
        private val CoverColors = listOf(
            0xFF344969.toInt(), 0xFF687D62.toInt(), 0xFF865576.toInt(),
            0xFF306D75.toInt(), 0xFFA85145.toInt(), 0xFFC8934C.toInt(),
        )
        private val Artwork = ArtworkPalette(
            dominant = Color(0xFFA85145),
            vibrant = Color(0xFFE37B58),
            muted = Color(0xFF603A39),
            light = Color(0xFFF4DDD0),
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf("ondara", "cupertino", "cupertino_dark", "mono", "vinilo", "neon", "dinamico", "tinta")
    }
}
