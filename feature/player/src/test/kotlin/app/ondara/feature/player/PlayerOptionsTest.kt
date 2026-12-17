package app.ondara.feature.player

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.printToString
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.ondara.core.designsystem.theme.ColorMode
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.VideoModeState
import app.ondara.core.model.AlbumRef
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.Nav
import app.ondara.core.ui.SongActionsViewModel
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

@OptIn(ExperimentalSharedTransitionApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35], qualifiers = "w360dp-h800dp-mdpi",
    instrumentedPackages = ["dagger.hilt.android.internal.lifecycle"],
    shadows = [PlayerOptionsTest.FactoryShadow::class],
)
class PlayerOptionsTest(private val layout: PlayerLayout) {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun abreLasOpcionesDeCadaDiseno() = verifyOptions()

    @Test
    @Config(qualifiers = "w300dp-h400dp-mdpi")
    fun opcionesVentanaCompacta() = verifyOptions()

    @Test
    @Config(qualifiers = "w800dp-h1280dp-mdpi")
    fun opcionesTableta() = verifyOptions()

    @Test
    @Config(qualifiers = "w2560dp-h1600dp-land-mdpi")
    fun opcionesVentanaAncha() = verifyOptions()

    @Suppress("LongMethod", "CyclomaticComplexMethod") // prueba las combinaciones con la misma sesión de Compose
    private fun verifyOptions() {
        Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(16))
        val spec = ThemeJson.decode(File("../../core/designsystem/src/main/assets/themes/ondara.json").readText())
        val song = Song(
            "cancion", "Canción de prueba", listOf(ArtistRef("artista", "Artista de prueba")),
            album = AlbumRef("album", "Álbum de prueba"), videoType = MusicVideoType.OFFICIAL_VIDEO,
        )
        val choice = mutableStateOf(OptionsCase(layout, PerformanceTier.LIGHT, ColorMode.DARK, false, false, true))
        val navigations = mutableListOf<Nav>()
        val events = mutableListOf<PlayerEvent>()
        val calls = mutableListOf<String>()
        val position = flowOf(0L)
        // El fondo FULL dibuja continuamente. Se deja avanzar la entrada de la hoja sin esperar ese fondo.
        compose.mainClock.autoAdvance = false
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        compose.runOnUiThread {
            val actions = SongActionsViewModel(
                fake<LibraryRepository>(calls, "playlists" to flowOf(listOf(Playlist("lista", "Lista de prueba"))),
                    "isFavorite" to flowOf(false), "toggleFavorite" to true, "addToPlaylist" to Unit,
                    "favorites" to flowOf(emptyList<Song>())),
                fake<DownloadRepository>(calls, "download" to flowOf(null), "enqueue" to Unit),
                fake<PlayerController>(calls, "playNext" to Unit, "addToQueue" to Unit, "startRadio" to Unit),
                fake<SettingsRepository>(calls, "getSettings" to MutableStateFlow(UserSettings())),
            )
            ViewModelProvider.create(owner, factory = object : ViewModelProvider.Factory {
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = modelClass.cast(actions)!!
            })[SongActionsViewModel::class.java]
        }
        compose.setContent {
            val case = choice.value
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                OndaraTheme(spec.copy(colors = spec.colors.copy(mode = case.color)), reduceMotion = case.reduced,
                    animateColors = false, tier = case.tier) {
                    Box(Modifier.fillMaxSize()) {
                        if (!case.hasSong) Box(Modifier.fillMaxSize().testTag("sin-cancion"))
                        key(case.hasSong) {
                            SharedTransitionLayout(Modifier.fillMaxSize()) {
                                val shared = this
                                AnimatedVisibility(visible = true) {
                                    FullPlayer(
                                        PlayerUiState(
                                            player = if (case.hasSong) PlayerState(queue = listOf(song), currentIndex = 0) else PlayerState(),
                                            settings = UserSettings(playerLayoutByTheme = mapOf(spec.id to layout.name)),
                                            videoMode = if (case.video) VideoModeState.Playing(song.id) else VideoModeState.Off,
                                            videoAvailable = true,
                                            videoQualities = listOf(540, 720),
                                        ),
                                        events::add, position, {}, navigations::add,
                                        LyricsSlots(full = { _, _ -> }, currentLine = {}, preview = {}), shared, this, Modifier, active = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        fun settle() {
            compose.mainClock.advanceTimeBy(480)
            compose.waitForIdle()
        }
        fun scrollToIfNeeded(matcher: SemanticsMatcher) {
            val node = compose.onNode(matcher)
            if (node.isDisplayed()) return
            val list = compose.onNode(hasScrollAction() and hasAnyDescendant(matcher))
            list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -2_000f) }
            settle()
            repeat(10) {
                if (node.isDisplayed()) return
                list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 130f) }
                settle()
            }
            node.assertIsDisplayed()
        }
        fun awaitNode(matcher: SemanticsMatcher) {
            repeat(6) {
                if (compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()) return
                settle()
            }
        }
        fun tapIcon(description: String) {
            val label = hasContentDescription(description)
            try {
                awaitNode(label)
                scrollToIfNeeded(label)
                compose.onNode(label).assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
            } catch (failure: AssertionError) {
                val tree = runCatching { compose.onRoot().printToString() }.getOrDefault("")
                throw AssertionError("No se pudo pulsar «$description» para ${choice.value}\n$tree", failure)
            }
            settle()
        }
        fun open() = tapIcon("Más opciones")

        fun select(text: String, scroll: Boolean = false) {
            val label = hasText(text)
            awaitNode(label)
            if (scroll) scrollToIfNeeded(label)
            try {
                compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.OnClick)
            } catch (failure: AssertionError) {
                val tree = runCatching { compose.onRoot().printToString() }.getOrDefault("")
                throw AssertionError("No se pudo elegir «$text» para ${choice.value}\n$tree", failure)
            }
            settle()
        }
        fun checkAll(layout: PlayerLayout) {
            select("Añadir a Tus me gusta")
            compose.runOnIdle { assertEquals("toggleFavorite", calls.last()) }
            select("Descargar")
            compose.runOnIdle { assertEquals("enqueue", calls.last()) }
            select("Reproducir a continuación")
            compose.runOnIdle { assertEquals("playNext", calls.last()) }
            open()
            select("Añadir a la cola")
            compose.runOnIdle { assertEquals("addToQueue", calls.last()) }
            open()
            select("Iniciar radio")
            compose.runOnIdle { assertEquals("startRadio", calls.last()) }
            open()
            select("Añadir a playlist")
            select("Lista de prueba · 0")
            compose.runOnIdle { assertEquals("addToPlaylist", calls.last()) }
            open()
            select("Ir a Artista de prueba")
            compose.runOnIdle { assertEquals(Nav.Artist("artista"), navigations.last()) }
            open()
            select("Ir al álbum", scroll = true)
            compose.runOnIdle { assertEquals(Nav.Album("album"), navigations.last()) }
            open()
            select("Mostrar letra en el reproductor")
            compose.runOnIdle { assertEquals(PlayerEvent.TogglePlayerLyrics, events.last()) }
            if (layout == PlayerLayout.MOCHY || layout == PlayerLayout.CINEMATIC) {
                open()
                select("No me interesa")
                compose.runOnIdle { assertEquals(PlayerEvent.NotInterested, events.last()) }
            }
            tapIcon("Temporizador")
            select("15 minutos")
            compose.runOnIdle { assertEquals(PlayerEvent.SleepTimer(15), events.last()) }
            tapIcon("Compartir canción")
            compose.runOnIdle {
                assertEquals(Intent.ACTION_CHOOSER, shadowOf(compose.activity).nextStartedActivity?.action)
            }
            if (choice.value.video) {
                tapIcon("Calidad del vídeo")
                select("720p")
                compose.runOnIdle { assertEquals(PlayerEvent.VideoQuality(720), events.last()) }
            }
            open()
        }
        val variants = buildList {
            for (video in listOf(false, true)) {
                for (tier in PerformanceTier.entries) {
                    for (color in listOf(ColorMode.DARK, ColorMode.LIGHT)) {
                        for (reduced in listOf(false, true)) {
                            add(OptionsCase(layout, tier, color, reduced, video, hasSong = true))
                        }
                    }
                }
            }
        }
        try {
            for (case in variants) {
                compose.runOnIdle {
                    navigations.clear()
                    choice.value = case
                }
                settle()
                open()
                checkAll(case.layout)
                select("Ecualizador y efectos")
                compose.runOnIdle { assertEquals(Nav.AudioEffects, navigations.last()) }
            }
            for (case in variants) {
                compose.runOnIdle { choice.value = case.copy(hasSong = false) }
                settle()
                awaitNode(hasTestTag("sin-cancion"))
                compose.onNode(hasTestTag("sin-cancion")).assertIsDisplayed()
                compose.onAllNodes(hasContentDescription("Más opciones")).assertCountEquals(0)
            }
        } finally {
            compose.runOnUiThread { owner.viewModelStore.clear() }
        }
    }

    private inline fun <reified T> fake(calls: MutableList<String>, vararg results: Pair<String, Any>): T {
        val methods = results.toMap()
        return T::class.java.cast(Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            calls.add(method.name)
            checkNotNull(methods[method.name]) { "Llamada inesperada a ${method.name}" }
        })!!
    }

    private data class OptionsCase(
        val layout: PlayerLayout,
        val tier: PerformanceTier,
        val color: ColorMode,
        val reduced: Boolean,
        val video: Boolean,
        val hasSong: Boolean,
    )

    @Suppress("UtilityClassWithPublicConstructor") // Robolectric instancia el shadow desde su clase
    @Implements(dagger.hilt.android.internal.lifecycle.HiltViewModelFactory::class)
    class FactoryShadow {
        companion object {
            /** El almacén de la prueba ya contiene el ViewModel con repositorios falsos. */
            @JvmStatic
            @Implementation
            @Suppress("UNUSED_PARAMETER")
            fun createInternal(activity: Activity, delegate: ViewModelProvider.Factory): ViewModelProvider.Factory = delegate
        }
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun layouts() = PlayerLayout.entries.toList()
    }
}
