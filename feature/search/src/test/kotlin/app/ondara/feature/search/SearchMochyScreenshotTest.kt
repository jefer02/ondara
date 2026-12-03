package app.ondara.feature.search

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.paging.PagingData
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.Album
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.SearchFilter
import app.ondara.core.model.Song
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.File
import java.nio.ByteBuffer
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Resultados con la interfaz de Mochy del tema Ondara (REF 10, panel 17), en claro y oscuro. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h851dp-xhdpi")
class SearchMochyScreenshotTest(private val appearance: String) {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
    }

    @Test
    fun resultados() {
        val artist = ArtistRef("maluma", "Maluma")
        val items = listOf(
            MusicItem.ArtistItem(Artist("maluma", "Maluma")),
            MusicItem.SongItem(Song("admv", "ADMV", listOf(artist), durationSec = 194, videoType = MusicVideoType.SONG)),
            MusicItem.SongItem(Song("recuerdo", "Tu recuerdo", listOf(artist), durationSec = 201, videoType = MusicVideoType.SONG)),
            MusicItem.SongItem(Song("hawai", "Hawái", listOf(artist), durationSec = 199, videoType = MusicVideoType.SONG)),
            MusicItem.AlbumItem(Album("papi", "Papi Juancho", listOf(artist), year = 2020)),
        )
        val state = SearchUiState(query = "maluma", submitted = "maluma", filter = SearchFilter.ALL, moodsLoading = false)
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
            .withAppearance(appearance)
        val results = kotlinx.coroutines.flow.MutableStateFlow(PagingData.from(items))
        compose.setContent {
            OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                Box(Modifier.fillMaxSize().background(OndaraTheme.colors.background)) {
                    SearchContent(state, {}, {}, results)
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/search_mochy_${appearance.lowercase()}.png")
        compose.onAllNodesWithText(MOCHY_TOP).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText(MOCHY_EXACT).onFirst().assertIsDisplayed()
        compose.onAllNodesWithText("Video").onFirst().assertIsDisplayed()
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun appearances() = listOf("DARK", "LIGHT")
    }
}
