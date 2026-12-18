package app.ondara.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.ondara.core.designsystem.component.NavPillHeight
import app.ondara.core.designsystem.component.NavPillMargin
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.LocalHazeState
import app.ondara.core.designsystem.component.NavItem
import app.ondara.core.designsystem.component.OndaraBackground
import app.ondara.core.designsystem.component.OndaraNavigation
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.ColorMode
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlayerState
import app.ondara.core.ui.LocalProfileBadge
import app.ondara.core.ui.MiniPlayer
import app.ondara.core.ui.MiniPlayerHeight
import app.ondara.core.ui.ProfileBadge
import com.github.takahirom.roborazzi.captureRoboImage
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import java.io.File
import org.junit.Assert.assertTrue

/** Escena de Inicio con las mismas barras, insets y fuente de vidrio que la app. */
internal class CupertinoScreenshotScene(private val compose: ComposeContentTestRule) {

    fun capture(dark: Boolean, state: HomeUiState, firstCoverColor: Int) {
        val mode = if (dark) ColorMode.DARK else ColorMode.LIGHT
        val theme = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/cupertino.json").readText())
            .withAppearance(mode.name)
        val songs = state.recent.filterIsInstance<MusicItem.SongItem>().map { it.song }
        val player = PlayerState(queue = songs, currentIndex = 0, isPlaying = true)
        // Deja espacio en el mismo encuadre para recientes, mixes, estados de ánimo y las dos barras.
        val home = state.copy(personal = state.personal.copy(topPicks = emptyList()))
        compose.setContent {
            OndaraTheme(theme, reduceMotion = true, animateColors = false) {
                HomeWithChrome(home, player)
            }
        }
        compose.mainClock.advanceTimeBy(SettleMs)
        compose.scrollHomeTo("recent")
        // Espera a que el encabezado de vidrio se redibuje con la posición de scroll ya aplicada.
        compose.mainClock.advanceTimeBy(SettleMs)
        compose.waitForIdle()
        compose.onNodeWithText("Escuchado recientemente").assertIsDisplayed()
        compose.onNodeWithText("Hecho para ti").assertIsDisplayed()
        compose.onNodeWithText("Estados de ánimo").assertIsDisplayed()
        compose.onNodeWithContentDescription("Cuenta").assertIsDisplayed()
        compose.onNodeWithContentDescription("Buscar").assertIsDisplayed()
        compose.onNodeWithContentDescription("Pausar").assertIsDisplayed()

        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        val pageColor = if (dark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        // v9: el material de iOS 26 es translúcido (72 %) y deja pasar el contenido desenfocado: tolerancia de 2 por canal.
        assertTrue("El fondo de la página no es el del tema", sameColor(pageColor, image.getPixel(0, 0), tolerance = 2))
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        assertTrue("Falta la portada de la primera canción", firstCoverColor in pixels)
        val suffix = if (dark) "_dark" else ""
        image.captureRoboImage("build/outputs/roborazzi/home_cupertino$suffix.png")
    }

    @Composable
    private fun HomeWithChrome(state: HomeUiState, player: PlayerState) {
        val haze = rememberHazeState()
        val spacing = OndaraTheme.spacing
        val systemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        // v9: Cupertino usa la píldora flotante de iOS 26 y el mini queda a `spacing.sm` sobre ella.
        val miniBottom = systemBottom + NavPillHeight + NavPillMargin + spacing.sm
        val bottomInset = miniBottom + MiniPlayerHeight + spacing.sm
        Box(Modifier.fillMaxSize()) {
            OndaraBackground(Modifier.hazeSource(haze), blurredArtwork = {
                Box(Modifier.fillMaxSize().background(Color.Magenta))
            }) {
                CompositionLocalProvider(LocalBottomInset provides bottomInset, LocalProfileBadge provides ProfileBadge("Luna", hasAccounts = true)) {
                    HomeContent(state, {})
                }
            }
            CompositionLocalProvider(LocalHazeState provides haze) {
                OndaraNavigation(
                    Tabs, selected = 0, onSelect = {}, modifier = Modifier.align(Alignment.BottomCenter),
                    search = NavItem(OndaraIcons.Search, "Buscar"),
                )
                MiniPlayer(
                    player, progress = { 0f }, onToggle = {}, onNext = {}, onExpand = {},
                    modifier = Modifier.align(Alignment.BottomCenter)
                        .padding(horizontal = NavPillMargin).padding(bottom = miniBottom),
                )
            }
        }
    }

    private fun sameColor(expected: Int, actual: Int, tolerance: Int): Boolean =
        listOf(16, 8, 0).all { shift -> kotlin.math.abs((expected shr shift and 0xFF) - (actual shr shift and 0xFF)) <= tolerance }

    private companion object {
        const val SettleMs = 64L
        val Tabs = listOf(
            NavItem(OndaraIcons.Home, "Inicio"),
            NavItem(OndaraIcons.News, "Novedades"),
            NavItem(OndaraIcons.Radio, "Radio"),
            NavItem(OndaraIcons.Library, "Biblioteca"),
        )
    }
}
