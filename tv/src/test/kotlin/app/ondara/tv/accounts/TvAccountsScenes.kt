package app.ondara.tv.accounts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.domain.Resource
import app.ondara.core.model.AccountsState
import app.ondara.core.model.Album
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.RecommendationReason
import app.ondara.core.model.RecommendedSong
import app.ondara.core.model.SpotifyAccount
import app.ondara.core.model.SyncProgress
import app.ondara.core.model.YouTubeAccount
import app.ondara.core.tvui.TvTheme
import app.ondara.tv.TestCovers
import app.ondara.tv.TvRoutes
import app.ondara.tv.TvShell
import app.ondara.tv.home.TvHomeContent
import app.ondara.tv.home.TvHomeState
import app.ondara.tv.home.TvHomeViewModel
import app.ondara.tv.ondaraSpec
import app.ondara.tv.sampleHome
import app.ondara.tv.sampleSnapshot
import app.ondara.tv.sampleSong
import app.ondara.tv.settings.TvSettingsContent

internal fun signedOut() = TvAccountsState()

/** Dos cuentas de YouTube (Beto en uso) y Spotify; la última sincronización fue hace 5 min. */
internal fun signedIn(sync: SyncProgress = SyncProgress()) = TvAccountsState(
    accounts = AccountsState(
        youtube = listOf(YouTubeAccount("@ana", "Ana Ruiz"), YouTubeAccount("@beto", "Beto Salas")),
        activeYouTubeId = "@beto",
        spotify = SpotifyAccount("carla", "Carla", experimental = true),
    ),
    sync = sync,
    lastSyncAt = System.currentTimeMillis() - 5 * 60_000L,
)

/** La app con Ajustes de prueba (cuentas incluidas) e Inicio de muestra; sin red ni Hilt. */
@Composable
internal fun TestAccountsApp(
    tier: PerformanceTier,
    accounts: TvAccountsState,
    actions: TvAccountActions = TvAccountActions(),
    home: TvHomeState = sampleHome(),
    initial: String = TvRoutes.SETTINGS,
) {
    TvTheme(ondaraSpec, tier = tier, reduceMotion = true) {
        TvShell(isPlaying = { false }, onExit = {}, onNavigated = {}, initialRoute = initial) { route, ready, _ ->
            when (route) {
                TvRoutes.SETTINGS -> {
                    TvSettingsContent(sampleSnapshot(tier), "0.3.25", onMode = {}, accounts = accounts, accountActions = actions)
                    LaunchedEffect(Unit) { ready() }
                }
                else -> TvHomeContent(home, onPlay = {}, onRetry = {}, onContentReady = ready)
            }
        }
    }
}

/** El marco del inicio de sesión sin WebView (Robolectric no dibuja páginas): comprobando o con error. */
@Composable
internal fun TestLoginFrame(tier: PerformanceTier, login: TvLoginState, webView: String? = "74.0.3729.186", onRetry: () -> Unit = {}, onClose: () -> Unit = {}) {
    TvTheme(ondaraSpec, tier = tier, reduceMotion = true) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            TvLoginFrame(login, webView, onRetry, onClose) {}
        }
    }
}

/** Inicio con cuenta: lo que arma el ViewModel con historial, Para ti, playlists traídas, mixes y YouTube Music. */
internal fun signedInHome(): TvHomeState {
    val feed = HomeFeed(
        listOf(
            HomeShelf("Videos musicales para ti", items = List(8) { MusicItem.SongItem(sampleSong(it + 30)) }),
            HomeShelf(
                "Novedades",
                items = List(8) { MusicItem.AlbumItem(Album("al-$it", "Álbum $it", listOf(ArtistRef("a", "Aurora Vela")), thumbnailUrl = TestCovers.url(it + 40))) },
            ),
        ),
    )
    val personal = PersonalHome(
        forYou = List(10) { RecommendedSong(sampleSong(it + 20), RecommendationReason.ARTIST, "Aurora Vela") },
        mixes = List(4) { Playlist("mix_$it", "Mix ${it + 1}", author = "Ondara", thumbnailUrl = TestCovers.url(it + 90)) },
    )
    val playlists = listOf(
        Playlist("yt_LM", "Me gusta de YouTube Music", thumbnailUrl = TestCovers.url(81), isLocal = true, source = PlaylistSource.YOUTUBE),
        Playlist("yt_1", "Para correr", author = "Beto Salas", thumbnailUrl = TestCovers.url(82), isLocal = true, source = PlaylistSource.YOUTUBE),
        Playlist("sp_liked", "Tus me gusta de Spotify", thumbnailUrl = TestCovers.url(83), isLocal = true, source = PlaylistSource.SPOTIFY),
        Playlist("sp_2", "Domingo", author = "Carla", thumbnailUrl = TestCovers.url(84), isLocal = true, source = PlaylistSource.SPOTIFY),
    )
    val recent = List(8) { MusicItem.SongItem(sampleSong(it)) }
    return TvHomeViewModel.build(Resource.Success(feed, fromCache = false), recent, personal, playlists)
}
