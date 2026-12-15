package app.ondara

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import app.ondara.core.designsystem.ShowcaseScreen
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.Nav
import app.ondara.feature.account.AboutScreen
import app.ondara.feature.account.OnboardingScreen
import app.ondara.feature.account.ProfileScreen
import app.ondara.feature.account.SpotifyConnectScreen
import app.ondara.feature.account.UnmatchedScreen
import app.ondara.feature.album.AlbumScreen
import app.ondara.feature.library.LibraryCategoryScreen
import app.ondara.feature.news.NewsScreen
import app.ondara.feature.player.PlayerSettingsScreen
import app.ondara.feature.player.PlayerTutorialRoute
import app.ondara.feature.settings.AudioLab
import app.ondara.feature.settings.AudioEffectsScreen
import app.ondara.feature.settings.AudioPassScreen
import app.ondara.feature.settings.SpatialDeviceScreen
import app.ondara.feature.settings.AutoEqScreen
import app.ondara.feature.settings.ProviderOrderScreen
import app.ondara.feature.settings.stage.StageScreen
import app.ondara.feature.settings.mixer.MixerScreen
import app.ondara.feature.settings.CrossmixSettingsScreen
import app.ondara.feature.settings.ImportMusicScreen
import app.ondara.feature.settings.AudioEngineScreen
import app.ondara.feature.settings.SignalPathScreen
import app.ondara.feature.settings.ServersScreen
import app.ondara.feature.settings.UsbOutputScreen
import app.ondara.feature.radio.RadioScreen
import app.ondara.feature.artist.ArtistScreen
import app.ondara.feature.home.HomeScreen
import app.ondara.feature.home.MoodScreen
import app.ondara.feature.library.LibraryScreen
import app.ondara.feature.playlist.PlaylistScreen
import app.ondara.feature.search.SearchScreen
import app.ondara.feature.settings.LoginScreen
import app.ondara.feature.settings.SettingsScreen
import app.ondara.feature.themes.ThemeEditorScreen
import app.ondara.feature.themes.ThemesScreen
import kotlinx.serialization.Serializable

@Serializable data object HomeRoute

@Serializable data object HubRoute

@Serializable data object SearchRoute

@Serializable data object LibraryRoute

@Serializable data class AlbumRoute(val id: String)

@Serializable data class ArtistRoute(val id: String)

@Serializable data class PlaylistRoute(val id: String)

@Serializable data class MoodRoute(val title: String, val browseId: String, val params: String? = null)

@Serializable data object SettingsRoute

@Serializable data object ThemesRoute

@Serializable data object TutorialRoute

@Serializable data object ThemeEditorRoute

@Serializable data object ShowcaseRoute

@Serializable data class LoginRoute(val autoSync: Boolean = true)

@Serializable data object NewsRoute

@Serializable data object RadioRoute

@Serializable data object ProfileRoute

@Serializable data object OnboardingRoute

@Serializable data class SpotifyConnectRoute(val forImport: Boolean = false)

@Serializable data object UnmatchedRoute

@Serializable data object AboutRoute

@Serializable data object LastCrashRoute

@Serializable data object PlayerSettingsRoute

@Serializable data object AudioLabSpeedRoute

@Serializable data object AudioEqualizerRoute

@Serializable data object AudioEffectsRoute

@Serializable data object ServersRoute

@Serializable data object UsbOutputRoute

@Serializable data object AudioPassRoute

@Serializable data object SpatialDeviceRoute

@Serializable data object AutoEqRoute

@Serializable data object ProviderOrderRoute

@Serializable data object StageRoute

@Serializable data object MixerRoute

@Serializable data object CrossmixSettingsRoute

@Serializable data class ImportMusicRoute(val source: String)

@Serializable data object AudioEngineRoute

@Serializable data object SignalPathRoute

@Serializable data class LibraryCategoryRoute(val category: String)

/**
 * Grafo raíz. `:app` es el único módulo que conoce todos los features: cada pantalla emite [Nav]
 * y aquí se traduce a rutas tipadas.
 */
@Composable
fun OndaraNavHost(
    navController: NavHostController, onNavigate: (Nav) -> Unit, homeScrollRequest: Int, onOnboardingFinished: () -> Unit,
) {
    val motion = OndaraTheme.motion
    val slide = motion.navigationSlide<androidx.compose.ui.unit.IntOffset>()
    val fade = motion.navigationFade<Float>()
    val lite = OndaraTheme.lite
    val enter = motion.navigationFade<Float>(entering = true)
    val tabEnter = if (motion.reduced) EnterTransition.None else fadeIn(enter)
    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        enterTransition = {
            when {
                motion.reduced -> EnterTransition.None
                lite -> fadeIn(enter)
                else -> fadeIn(enter) + slideInHorizontally(slide) { it / 8 }
            }
        },
        exitTransition = {
            when {
                motion.reduced -> ExitTransition.None
                lite || targetState.destination.isPrimaryTab() -> fadeOut(fade)
                initialState.destination.isPrimaryTab() -> fadeOut(fade) + scaleOut(motion.detailRecede(), targetScale = .92f)
                else -> fadeOut(fade) + slideOutHorizontally(slide) { -it / 8 }
            }
        },
        popEnterTransition = {
            when {
                motion.reduced -> EnterTransition.None
                lite -> fadeIn(enter)
                targetState.destination.isPrimaryTab() -> fadeIn(motion.detailReturn(), initialAlpha = .45f) +
                    scaleIn(motion.detailReturn(), initialScale = .92f)
                else -> fadeIn(enter) + slideInHorizontally(slide) { -it / 8 }
            }
        },
        popExitTransition = {
            when {
                motion.reduced -> ExitTransition.None
                lite || initialState.destination.isPrimaryTab() -> fadeOut(fade)
                else -> fadeOut(fade) + slideOutHorizontally(slide) { it / 8 }
            }
        },
    ) {
        composable<HomeRoute>(enterTransition = { tabEnter }) { HomeScreen(onNavigate, scrollRequest = homeScrollRequest) }
        composable<HubRoute>(enterTransition = { tabEnter }) {
            if (OndaraTheme.mochyChrome) {
                app.ondara.feature.settings.OndaraHub(onNavigate)
            } else {
                LaunchedEffect(Unit) { navController.popBackStack(HomeRoute, inclusive = false) }
            }
        }
        composable<SearchRoute>(enterTransition = { tabEnter }) { SearchScreen(onNavigate) }
        composable<LibraryRoute>(enterTransition = { tabEnter }) { LibraryScreen(onNavigate) }
        composable<NewsRoute>(enterTransition = { tabEnter }) { NewsScreen(onNavigate) }
        composable<RadioRoute>(enterTransition = { tabEnter }) { RadioScreen(onNavigate) }
        composable<LibraryCategoryRoute> { LibraryCategoryScreen(it.toRoute<LibraryCategoryRoute>().category, onNavigate) }
        composable<ProfileRoute> { ProfileScreen(onNavigate) }
        composable<OnboardingRoute> {
            OnboardingScreen(onFinished = onOnboardingFinished, onNavigate = onNavigate, tutorial = { done -> PlayerTutorialRoute(done) })
        }
        composable<TutorialRoute> { PlayerTutorialRoute(onDone = { onNavigate(Nav.Back) }) }
        composable<SpotifyConnectRoute> { SpotifyConnectScreen(onNavigate, forImport = it.toRoute<SpotifyConnectRoute>().forImport) }
        composable<UnmatchedRoute> { UnmatchedScreen(onNavigate) }
        composable<AboutRoute> { AboutScreen(onNavigate) }
        composable<LastCrashRoute> { LastCrashScreen(onNavigate) }
        composable<PlayerSettingsRoute> { PlayerSettingsScreen(onNavigate) }
        composable<AudioEffectsRoute> { AudioLab(onNavigate) }
        composable<AudioLabSpeedRoute> { AudioLab(onNavigate, effectsPage = true) }
        composable<AudioEqualizerRoute> { AudioEffectsScreen(onNavigate) }
        composable<ServersRoute> { ServersScreen(onNavigate) }
        composable<UsbOutputRoute> { UsbOutputScreen(onNavigate) }
        composable<AudioPassRoute> { AudioPassScreen(onNavigate) }
        composable<SpatialDeviceRoute> { SpatialDeviceScreen(onNavigate) }
        composable<AutoEqRoute> { AutoEqScreen(onNavigate) }
        composable<ProviderOrderRoute> { ProviderOrderScreen(onNavigate) }
        composable<StageRoute> { StageScreen(onNavigate) }
        composable<MixerRoute> { MixerScreen(onNavigate) }
        composable<CrossmixSettingsRoute> { CrossmixSettingsScreen(onNavigate) }
        composable<ImportMusicRoute> { ImportMusicScreen(it.toRoute<ImportMusicRoute>().source, onNavigate) }
        composable<AudioEngineRoute> { AudioEngineScreen(onNavigate) }
        composable<SignalPathRoute> { SignalPathScreen(onNavigate) }
        composable<AlbumRoute> { AlbumScreen(it.toRoute<AlbumRoute>().id, onNavigate) }
        composable<ArtistRoute> { ArtistScreen(it.toRoute<ArtistRoute>().id, onNavigate) }
        composable<PlaylistRoute> { PlaylistScreen(it.toRoute<PlaylistRoute>().id, onNavigate) }
        composable<MoodRoute> {
            val route = it.toRoute<MoodRoute>()
            MoodScreen(Nav.Mood(route.title, route.browseId, route.params), onNavigate)
        }
        composable<SettingsRoute> { SettingsScreen(onNavigate) }
        composable<ThemesRoute> { ThemesScreen(onNavigate) }
        composable<ThemeEditorRoute> { ThemeEditorScreen(onNavigate) }
        composable<ShowcaseRoute> { ShowcaseScreen(onBack = { onNavigate(Nav.Back) }) }
        composable<LoginRoute> { LoginScreen(onNavigate, autoSync = it.toRoute<LoginRoute>().autoSync) }
    }
}

private fun androidx.navigation.NavDestination.isPrimaryTab(): Boolean =
    hasRoute<HomeRoute>() || hasRoute<LibraryRoute>() || hasRoute<SearchRoute>() ||
        hasRoute<NewsRoute>() || hasRoute<RadioRoute>() || hasRoute<HubRoute>()
