package app.ondara.feature.home

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.model.MixIds
import app.ondara.core.ui.LocalMixCoverDispatcher
import app.ondara.core.ui.MixCover
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-xhdpi")
class HomeMixTitleTest(private val themeId: String) {
    @get:Rule val compose = createComposeRule()

    @Before
    fun prepararRuntimeNativo() {
        val warmup = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
        warmup.copyPixelsToBuffer(ByteBuffer.allocate(16))
        warmup.recycle()
    }

    @Test
    fun titulosCompletosEnDosLineas() {
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/$themeId.json").readText())
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, EnlargedFontScale),
                LocalMixCoverDispatcher provides Dispatchers.Unconfined,
            ) {
                OndaraTheme(spec, reduceMotion = true, animateColors = false) {
                    Column {
                        MixCover(MixIds.FAVORITES_MIX, "Mix Favoritos", Modifier.size(TileWidth))
                        MixCover(MixIds.NEW, "Mix Novedades de la semana", Modifier.size(TileWidth))
                        MixCover(MixIds.STATION_PREFIX + "aurora", "Radio de Aurora Nocturna", Modifier.size(TileWidth))
                    }
                }
            }
        }

        for (title in listOf("Mix Favoritos", "Mix Novedades de la semana", "Radio de Aurora Nocturna")) {
            val results = mutableListOf<TextLayoutResult>()
            compose.onNodeWithText(title, useUnmergedTree = true)
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            assertEquals(title, layout.layoutInput.text.text)
            assertFalse("Se desborda «$title» en $themeId", layout.hasVisualOverflow)
            assertTrue(layout.lineCount <= MaxLines)
            if (layout.lineCount == MaxLines) {
                val end = layout.getLineEnd(0)
                assertTrue("Se parte una palabra de «$title»", title[end - 1].isWhitespace() || title[end].isWhitespace())
            }
        }
    }

    companion object {
        private const val EnlargedFontScale = 1.3f
        private const val MaxLines = 2
        private val TileWidth = 148.dp

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun themes() = listOf("mono", "tinta")
    }
}
