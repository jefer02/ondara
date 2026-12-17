package app.ondara.feature.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.ondara.core.designsystem.component.BottomFade
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.NavItem
import app.ondara.core.designsystem.component.NavPillHeight
import app.ondara.core.designsystem.component.NavPillMargin
import app.ondara.core.designsystem.component.OndaraBackground
import app.ondara.core.designsystem.component.OndaraNavigation
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.ArtworkPalette
import app.ondara.core.designsystem.theme.ColorMode
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.TopPick
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.LocalMixCoverDispatcher
import app.ondara.core.ui.LocalProfileBadge
import app.ondara.core.ui.MiniPlayer
import app.ondara.core.ui.MiniPlayerHeight
import app.ondara.core.ui.ProfileBadge
import app.ondara.core.ui.TopPickCard
import coil3.BitmapImage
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
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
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

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-mdpi")
@OptIn(DelicateCoilApi::class)
class OndaraLightScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val portadas = mutableMapOf<String, BitmapImage>()
    private var imageLoader: ImageLoader? = null

    // Inicio clásico (temas personalizados basados en Ondara); el de Mochy está en HomeMochyScreenshotTest.
    private val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText()).copy(mochyChrome = false)

    @Before
    fun prepararCapturas() {
        // Inicializa java.nio antes de que Robolectric mida el texto.
        val warmup = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        warmup.copyPixelsToBuffer(ByteBuffer.allocate(16))
        warmup.recycle()
        compose.mainClock.autoAdvance = false
        imageLoader = ImageLoader.Builder(ApplicationProvider.getApplicationContext())
            .memoryCache(null)
            .diskCache(null)
            .interceptorCoroutineContext(EmptyCoroutineContext)
            .components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val request = chain.request
                        // Devuelve la portada en el mismo hilo y omite el fundido de Coil.
                        return SuccessResult(portadas.getValue(request.data.toString()), request, DataSource.MEMORY_CACHE)
                    }
                })
            }
            .build()
            .also { SingletonImageLoader.setUnsafe(it) }
    }

    @After
    fun restaurarCoil() {
        SingletonImageLoader.reset()
        imageLoader?.shutdown()
    }

    @Test
    fun capturaFondoClaro() = capturaFondo(Apariencia.CLARA)

    @Test
    fun capturaFondoOscuro() = capturaFondo(Apariencia.OSCURA)

    @Test
    fun capturaTopPickClaro() = capturaTopPick(Apariencia.CLARA)

    @Test
    fun capturaTopPickOscuro() = capturaTopPick(Apariencia.OSCURA)

    @Test
    fun capturaInicioClaro() = capturaInicio(Apariencia.CLARA)

    @Test
    fun capturaInicioOscuro() = capturaInicio(Apariencia.OSCURA)

    private fun capturaFondo(apariencia: Apariencia) {
        val artwork = Artwork.copy(dominant = Color.Magenta, vibrant = Color.Red, muted = Color.Black)
        montarEscena(apariencia, artwork) { OndaraBackground() }
        val imagen = capturarRaiz()
        assertEquals(apariencia.fondoSuperior, imagen.getPixel(imagen.width / 2, 0))
        assertEquals(apariencia.fondoInferior, imagen.getPixel(imagen.width / 2, imagen.height - 1))
        imagen.captureRoboImage("build/outputs/roborazzi/ondara_${apariencia.sufijo}_background.png")
    }

    private fun capturaTopPick(apariencia: Apariencia) {
        val pick = mixDescubrir(listOf(Artwork.dominant, Artwork.vibrant, Artwork.muted).mapIndexed { index, color -> crearPortada(index, color) })
        montarEscena(apariencia) {
            OndaraBackground {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    TopPickCard(pick, {}, Modifier.width(CardWidth).testTag(CARD_TAG))
                }
            }
        }
        compose.onNodeWithText("Mix Descubrir").assertIsDisplayed()
        val card = compose.onNodeWithTag(CARD_TAG).fetchSemanticsNode().boundsInRoot
        val imagen = capturarRaiz()
        val sample = card.width / 3
        assertEquals(Artwork.dominant.toArgb(), imagen.getPixel((card.left + sample).roundToInt(), (card.top + sample).roundToInt()))
        assertEquals(apariencia.superficie, imagen.getPixel(card.center.x.roundToInt(), card.bottom.roundToInt() - BASE_SAMPLE_INSET))
        imagen.captureRoboImage("build/outputs/roborazzi/ondara_${apariencia.sufijo}_top_pick.png")
    }

    private fun capturaInicio(apariencia: Apariencia) {
        val covers = HomeCoverColors.mapIndexed { index, color -> crearPortada(index, color, illustrated = true) }
        val songs = listOf("Mar abierto", "Luz de noviembre", "Órbita").mapIndexed { index, title ->
            Song("cancion-$index", title, listOf(ArtistRef("aurora", "Aurora")), thumbnailUrl = covers[index + COLLAGE_SIZE])
        }
        val settings = UserSettings(profileName = "Luna", accountsBannerDismissed = true)
        val state = HomeUiState(
            loading = false, catalogLoading = false, settings = settings, hasHistory = true, historyLoaded = true,
            recent = songs.map { MusicItem.SongItem(it) },
            personal = PersonalHome(topPicks = listOf(mixDescubrir(covers.take(COLLAGE_SIZE)))),
        )
        val player = PlayerState(queue = songs, currentIndex = 0, isPlaying = true)
        montarEscena(apariencia) {
            CompositionLocalProvider(LocalProfileBadge provides ProfileBadge(settings)) {
                InicioConBarras(state, player)
            }
        }
        compose.onNodeWithText("Buenos días, Luna · Tu música, en otra frecuencia.").assertIsDisplayed()
        compose.scrollHomeTo("picks")
        compose.onNodeWithText("Mix Descubrir").assertIsDisplayed()
        compose.onNodeWithText("Escuchado recientemente").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pausar").assertIsDisplayed()
        compose.onNodeWithContentDescription("Buscar").assertIsDisplayed()
        val imagen = capturarRaiz()
        verificarPortadasDeInicio(imagen)
        imagen.captureRoboImage("build/outputs/roborazzi/ondara_${apariencia.sufijo}_home.png")
    }

    private fun montarEscena(apariencia: Apariencia, artwork: ArtworkPalette = Artwork, content: @Composable () -> Unit) {
        val theme = spec.withAppearance(apariencia.modo.name)
        compose.setContent {
            OndaraTheme(theme, artwork, reduceMotion = true, animateColors = false, tier = PerformanceTier.FULL) {
                CompositionLocalProvider(LocalMixCoverDispatcher provides Dispatchers.Unconfined, content = content)
            }
        }
        // El montaje sincroniza el layout inicial. Estos fotogramas aplican los resultados de Coil y del collage.
        compose.mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun capturarRaiz(): Bitmap = compose.onRoot().captureToImage().asAndroidBitmap()

    @Composable
    private fun InicioConBarras(state: HomeUiState, player: PlayerState) {
        val spacing = OndaraTheme.spacing
        val systemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val navHeight = NavPillHeight + NavPillMargin
        val bottomInset = systemBottom + navHeight + MiniPlayerHeight + spacing.md
        OndaraBackground {
            CompositionLocalProvider(LocalBottomInset provides bottomInset) {
                HomeContent(state, {}, greetingText = "Buenos días")
            }
            BottomFade(bottomInset + spacing.xxl, Modifier.align(Alignment.BottomCenter))
            OndaraNavigation(
                Tabs, selected = 0, onSelect = {}, modifier = Modifier.align(Alignment.BottomCenter),
                search = NavItem(OndaraIcons.Search, "Buscar"),
            )
            MiniPlayer(
                player, progress = { PLAYER_PROGRESS }, onToggle = {}, onNext = {}, onExpand = {},
                modifier = Modifier.align(Alignment.BottomCenter)
                    .padding(horizontal = NavPillMargin).padding(bottom = systemBottom + navHeight + spacing.sm),
            )
        }
    }

    private fun verificarPortadasDeInicio(imagen: Bitmap) {
        val pixels = IntArray(imagen.width * imagen.height)
        imagen.getPixels(pixels, 0, imagen.width, 0, 0, imagen.width, imagen.height)
        // Las piezas de atrás del collage y las últimas tarjetas pueden quedar tapadas o recortadas.
        assertTrue("Falta la portada principal del collage", HomeCoverColors.first().toArgb() in pixels)
        assertTrue("Falta la portada de la primera canción", HomeCoverColors[COLLAGE_SIZE].toArgb() in pixels)
    }

    private fun mixDescubrir(covers: List<String>): TopPick =
        TopPick("Música nueva para ti", MusicItem.PlaylistItem(Playlist(MixIds.DISCOVER, "Mix Descubrir", artworkUrls = covers)))

    private fun crearPortada(index: Int, color: Color, illustrated: Boolean = false): String {
        // La caché del collage identifica cada portada por su URL.
        val tipo = if (illustrated) "ilustrada" else "plana"
        val url = "file:///${tipo}_$index.png"
        val bitmap = Bitmap.createBitmap(COVER_EDGE, COVER_EDGE, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color.toArgb())
        if (illustrated) dibujarPortada(bitmap, index)
        portadas[url] = bitmap.asImage()
        return url
    }

    private fun dibujarPortada(bitmap: Bitmap, index: Int) {
        val canvas = Canvas(bitmap)
        val edge = bitmap.width.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xB8FFD6A0.toInt() }
        canvas.drawCircle(edge * 0.32f, edge * 0.35f, edge * (0.16f + index % 3 * 0.04f), paint)
        paint.color = 0x6206222A
        canvas.drawOval(-edge * 0.2f, edge * 0.63f, edge * 1.2f, edge * 1.34f, paint)
        paint.color = 0x52FFFFFF
        canvas.drawRect(edge * 0.66f, edge * 0.14f, edge * 0.69f, edge * 0.83f, paint)
    }

    private enum class Apariencia(val modo: ColorMode, val sufijo: String, val fondoSuperior: Int, val fondoInferior: Int, val superficie: Int) {
        CLARA(ColorMode.LIGHT, "light", 0xFFFFFFFF.toInt(), 0xFFF1F5F6.toInt(), 0xFFFFFFFF.toInt()),
        OSCURA(ColorMode.DARK, "dark", 0xFF000000.toInt(), 0xFF000000.toInt(), 0xFF2C2C2E.toInt()),
    }

    private companion object {
        const val CARD_TAG = "top_pick"
        const val SETTLE_MS = 64L
        const val COVER_EDGE = 96
        const val BASE_SAMPLE_INSET = 4
        const val COLLAGE_SIZE = 3
        const val PLAYER_PROGRESS = 0.34f
        val CardWidth = 275.dp
        val Tabs = listOf(
            NavItem(OndaraIcons.Home, "Inicio"),
            NavItem(OndaraIcons.News, "Novedades"),
            NavItem(OndaraIcons.Radio, "Radio"),
            NavItem(OndaraIcons.Library, "Biblioteca"),
        )
        val HomeCoverColors = listOf(
            Color(0xFF306D75), Color(0xFFA85145), Color(0xFFC8934C),
            Color(0xFF344969), Color(0xFF687D62), Color(0xFF865576),
        )
        val Artwork = ArtworkPalette(
            dominant = Color(0xFF6B6A2E),
            vibrant = Color(0xFFC9C24A),
            muted = Color(0xFF3A3F3B),
            light = Color(0xFFF3F8F8),
        )
    }
}
