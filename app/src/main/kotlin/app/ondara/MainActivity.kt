package app.ondara

import android.hardware.display.DisplayManager
import android.Manifest
import android.view.KeyEvent
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.ondara.core.designsystem.component.BottomFade
import app.ondara.core.designsystem.component.CupertinoTabBarHeight
import app.ondara.core.designsystem.component.GlassOverlaySheet
import app.ondara.core.designsystem.component.GlassSurface
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.LocalChromeState
import app.ondara.core.designsystem.component.LocalHapticsEnabled
import app.ondara.core.designsystem.component.LocalHazeState
import app.ondara.core.designsystem.component.LocalSnackbar
import app.ondara.core.designsystem.component.LocalStartInset
import app.ondara.core.designsystem.component.LocalThemeTransition
import app.ondara.core.designsystem.component.OndaraTabPill
import app.ondara.core.designsystem.component.OndaraPillGap
import app.ondara.core.designsystem.component.OndaraPillSide
import app.ondara.core.designsystem.component.OndaraPillHeight
import app.ondara.core.designsystem.component.NavItem
import app.ondara.core.designsystem.component.NavPillHeight
import app.ondara.core.designsystem.component.NavPillMargin
import app.ondara.core.designsystem.component.OndaraBackground
import app.ondara.core.designsystem.component.OndaraNavigation
import app.ondara.core.designsystem.component.OndaraSnackbarHost
import app.ondara.core.designsystem.component.OndaraSnackbarState
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.RailWidth
import app.ondara.core.designsystem.component.SpotifyBottomBar
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.ThemeTransitionHost
import app.ondara.core.designsystem.component.rememberChromeState
import app.ondara.core.designsystem.component.rememberThemeTransitionState
import app.ondara.core.designsystem.icon.OndaraIcons
import androidx.metrics.performance.JankStats
import app.ondara.core.designsystem.theme.LocalAudioAmplitude
import androidx.metrics.performance.PerformanceMetricsState
import app.ondara.core.designsystem.theme.NavStyle
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.withAppearance
import app.ondara.core.designsystem.theme.ThemeSpec
import app.ondara.core.designsystem.theme.ThemeStore
import app.ondara.core.designsystem.theme.rememberReduceMotion
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.SwipeQueueLogic
import app.ondara.core.domain.SyncRepository
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import android.view.MotionEvent
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.LocalDitherArtwork
import app.ondara.core.ui.LocalNowPlaying
import app.ondara.core.ui.LocalProfileBadge
import app.ondara.core.ui.LocalSongSwipe
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.MiniPlayerHeight
import app.ondara.core.ui.NameDialog
import app.ondara.core.ui.Nav
import app.ondara.core.ui.NowPlaying
import app.ondara.core.ui.SpotifyMiniHeight
import app.ondara.core.ui.ProfileBadge
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.rememberArtworkPalette
import app.ondara.feature.account.AccountSheetContent
import app.ondara.feature.lyrics.CurrentLyricLine
import app.ondara.feature.lyrics.LyricsPreview
import app.ondara.feature.lyrics.LyricsView
import app.ondara.feature.player.LyricsSlots
import app.ondara.feature.player.PlayerHost
import app.ondara.feature.settings.UsbDacNotice
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AppUiState(
    val theme: ThemeSpec,
    val haptics: Boolean = true,
    val nowPlaying: NowPlaying = NowPlaying(),
    val artworkUrl: String? = null,
    val profile: ProfileBadge = ProfileBadge(),
    val ditherArtwork: Boolean = true,
    /** `null` mientras DataStore no ha entregado el primer valor: evita mostrar el onboarding por error. */
    val onboardingDone: Boolean? = null,
    val blurDisabled: Boolean = false,
    val perfOverlay: Boolean = false,
    val usbBitPerfect: Boolean = false,
    val usbDirect: Boolean = false,
)

@HiltViewModel
class AppViewModel @Inject constructor(
    themes: ThemeStore,
    private val settings: SettingsRepository,
    private val player: PlayerController,
    private val accounts: AccountRepository,
    private val sync: SyncRepository,
    private val library: LibraryRepository,
) : ViewModel() {
    val state: StateFlow<AppUiState> = combine(
        settings.settings,
        themes.themes,
        player.state.map { Triple(it.current?.id, it.isPlaying, it.current?.thumbnailUrl) }.distinctUntilChanged(),
        accounts.accounts,
    ) { prefs, all, (songId, playing, artwork), linked ->
        AppUiState(
            theme = (all.firstOrNull { it.id == prefs.themeId } ?: themes.default).withAppearance(prefs.appearance),
            haptics = prefs.haptics,
            nowPlaying = NowPlaying(songId, playing),
            artworkUrl = artwork,
            profile = ProfileBadge(prefs, linked.anyConnected),
            ditherArtwork = prefs.ditherArtwork,
            // Quien completó un onboarding anterior a v8 ve una vez la versión corta del nuevo.
            onboardingDone = prefs.onboardingDone && prefs.onboardingVersion >= UserSettings.ONBOARDING_V8,
            blurDisabled = prefs.blurDisabled,
            perfOverlay = prefs.perfOverlay,
            usbBitPerfect = prefs.usbBitPerfect,
            usbDirect = prefs.usbDirect,
        )
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, AppUiState(themes.default))

    /** Avisos breves de una sola vez (resultado de conectar Spotify). */
    private val _notices = Channel<String>(Channel.BUFFERED)
    val notices = _notices.receiveAsFlow()

    init {
        viewModelScope.launch {
            // La fecha de "Escuchando desde" se fija en el primer arranque.
            if (settings.settings.first().joinedAtMs == 0L) settings.update { it.copy(joinedAtMs = System.currentTimeMillis()) }
        }
        // La re-sincronización periódica (12 h) existe solo mientras haya cuentas conectadas.
        viewModelScope.launch { accounts.accounts.map { it.anyConnected }.distinctUntilChanged().collect { sync.schedulePeriodic() } }
        // Aviso global al terminar una importación de Spotify, aunque el usuario ya no esté en esa pantalla.
        viewModelScope.launch {
            var wasRunning = false
            sync.progress.collect { progress ->
                if (wasRunning && !progress.running && progress.error == null) {
                    progress.summary?.let { _notices.send(it) }
                }
                wasRunning = progress.running
            }
        }
    }

    /** Se lee en la fase de dibujo (tema Neón); no provoca recomposiciones. */
    val amplitude: () -> Float = { player.amplitude.value }

    /** Gesto "deslizar a la derecha": la canción suena justo después de la actual. */
    fun queueNext(song: Song) = player.playNext(song)

    /** Deshacer del snackbar: quita actual+1 solo si sigue siendo esa canción. */
    fun undoQueueNext(songId: String) {
        val state = player.state.value
        SwipeQueueLogic.undoIndex(state.queue.map { it.id }, state.currentIndex, songId)?.let(player::removeQueueItem)
    }

    fun finishOnboarding() {
        viewModelScope.launch { settings.update { it.copy(onboardingDone = true) } }
    }

    fun enableUsbBitPerfect() {
        viewModelScope.launch { settings.update { it.copy(usbBitPerfect = true) } }
    }

    fun enableUsbDirect() {
        viewModelScope.launch { settings.update { it.copy(usbDirect = true) } }
    }

    /** Crea una playlist local desde la hoja «Crear» del tema Spotify. */
    fun createPlaylist(name: String, onCreated: (String) -> Unit) {
        viewModelScope.launch { onCreated(library.createPlaylist(name)) }
    }

    /** Redirect de OAuth de Spotify (`ondara://spotify-callback?...`). */
    fun onSpotifyCallback(uri: String) {
        viewModelScope.launch {
            runCatching { accounts.completeSpotifyAuthorization(uri) }
                .onSuccess {
                    _notices.send("Spotify conectado como ${it.name}. Importando tu biblioteca…")
                    sync.syncNow()
                }
                .onFailure { _notices.send(it.message ?: "No se pudo conectar con Spotify") }
        }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var governor: AppPerformanceGovernor

    @Inject lateinit var routes: AudioRouteMonitor
    private var tracker: JankStats? = null

    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private val refreshListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            val display = window.decorView.display ?: return
            if (display.displayId == displayId) governor.refreshRate(display.refreshRate)
        }
    }

    @Suppress("DEPRECATION")
    override fun onResume() {
        super.onResume()
        routes.refreshUsbAccess()
        displays?.registerDisplayListener(refreshListener, null)
        governor.resume(window.decorView.display?.refreshRate ?: windowManager.defaultDisplay.refreshRate)
        runCatching {
            val existing = tracker
            if (existing == null) tracker = JankStats.createAndTrack(window, governor::frame)
            else existing.isTrackingEnabled = true
        }
    }

    override fun onPause() {
        displays?.unregisterDisplayListener(refreshListener)
        runCatching { tracker?.isTrackingEnabled = false }
        governor.pause()
        super.onPause()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        governor.interaction()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_SCROLL) governor.interaction()
        return super.dispatchGenericMotionEvent(ev)
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val appViewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        applyOrientationPolicy(resources.configuration)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Sin este permiso no se ven los controles de reproducción en la notificación.
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null) handleDeepLink(intent)
        setContent { OndaraRoot(appViewModel, governor, routes) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Un plegable que se abre o se cierra cambia de teléfono a tableta sin recrear la actividad.
        applyOrientationPolicy(newConfig)
    }

    /**
     * Teléfonos solo en vertical; tabletas (ancho mínimo ≥ 600 dp) en cualquier orientación. La pantalla
     * completa del modo vídeo fuerza horizontal por su cuenta y al cerrarse restaura esta política.
     */
    private fun applyOrientationPolicy(config: Configuration) {
        val wanted = if (config.smallestScreenWidthDp >= TABLET_MIN_DP) {
            ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        } else {
            ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        }
        // No pisar la orientación horizontal que pide la pantalla completa del vídeo.
        if (requestedOrientation != ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE && requestedOrientation != wanted) {
            requestedOrientation = wanted
        }
    }

    // Falso positivo de lint: es el override público de Activity, no la API restringida de androidx.core.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val steps = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> 0
        }
        val direct = routes.usbDirect.value
        // Con volumen por hardware, la sesión de Media3 es remota y el sistema lleva las teclas al DAC (con su barra
        // de volumen). Aquí solo se consumen si el DAC no tiene volumen, para no mover el volumen del teléfono, que no
        // afecta al driver propio.
        if (direct.claimed && direct.volumeRange == null && (steps != 0 || event.keyCode == KeyEvent.KEYCODE_VOLUME_MUTE)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (steps != 0) routes.adjustUsbDirectVolume(steps)
                else if (event.repeatCount == 0) direct.muted?.let { routes.setUsbDirectMute(!it) }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) routes.refreshUsbAccess()
        handleDeepLink(intent)
    }

    private fun handleDeepLink(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == "ondara" && data.host == "spotify-callback") appViewModel.onSpotifyCallback(data.toString())
    }
}

private val TABS = listOf(
    NavItem(OndaraIcons.Home, "Inicio") to HomeRoute,
    NavItem(OndaraIcons.News, "Novedades") to NewsRoute,
    NavItem(OndaraIcons.Radio, "Radio") to RadioRoute,
    NavItem(OndaraIcons.Library, "Biblioteca") to LibraryRoute,
)
private val SEARCH_TAB = NavItem(OndaraIcons.Search, "Buscar")

private val ONDARA_TABS = listOf(
    NavItem(OndaraIcons.Home, "Inicio") to HomeRoute,
    SEARCH_TAB to SearchRoute,
    NavItem(OndaraIcons.Library, "Biblioteca") to LibraryRoute,
    NavItem(OndaraIcons.Wave, "Ondara") to HubRoute,
)

/** Pestañas del tema Spotify; «Crear» no es una ruta: abre una hoja. */
private val SPOTIFY_TABS = listOf(
    NavItem(OndaraIcons.Home, "Inicio") to HomeRoute,
    SEARCH_TAB to SearchRoute,
    NavItem(OndaraIcons.Library, "Tu biblioteca") to LibraryRoute,
    NavItem(OndaraIcons.Add, "Crear") to null,
)

/** Flujos a pantalla completa: sin barra de pestañas ni mini-reproductor. */
private val FULLSCREEN_ROUTES = listOf(
    OnboardingRoute::class, LoginRoute::class, SpotifyConnectRoute::class, SettingsRoute::class,
    ThemesRoute::class, TutorialRoute::class, ThemeEditorRoute::class, PlayerSettingsRoute::class, AudioEffectsRoute::class, AudioLabSpeedRoute::class, AudioEqualizerRoute::class, ServersRoute::class, UsbOutputRoute::class,
    AudioPassRoute::class, SpatialDeviceRoute::class, AutoEqRoute::class, ProviderOrderRoute::class, StageRoute::class, MixerRoute::class, CrossmixSettingsRoute::class,
    AudioEngineRoute::class, SignalPathRoute::class, ProfileRoute::class, AboutRoute::class,
)

@Composable
private fun OndaraRoot(viewModel: AppViewModel, governor: AppPerformanceGovernor, routes: AudioRouteMonitor) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tier by governor.tier.collectAsStateWithLifecycle()
    val lite = tier.isLite
    // En modo ligero el cambio de tema es un fundido corto en vez del círculo a pantalla completa.
    val systemReduceMotion = rememberReduceMotion()
    val reduceMotion = systemReduceMotion || lite
    val transition = rememberThemeTransitionState()
    val palette = rememberArtworkPalette(state.artworkUrl)
    val theme = state.theme

    ThemeTransitionHost(transition, reduceMotion, themeKey = { viewModel.state.value.theme.id }) {
        OndaraTheme(theme, artwork = palette, reduceMotion = systemReduceMotion, lite = lite, tier = tier, blurDisabled = state.blurDisabled) {
            val dark = OndaraTheme.colors.isDark
            val view = LocalView.current
            SideEffect {
                (view.context as? ComponentActivity)?.window?.let { window ->
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
            }
            val snackbar = remember { OndaraSnackbarState() }
            val swipe: (Song) -> Unit = remember(viewModel, snackbar) {
                { song ->
                    viewModel.queueNext(song)
                    snackbar.show("Se reproducirá a continuación", "Deshacer") { viewModel.undoQueueNext(song.id) }
                }
            }
            CompositionLocalProvider(
                LocalSnackbar provides snackbar,
                LocalSongSwipe provides swipe,
                LocalHapticsEnabled provides state.haptics,
                LocalNowPlaying provides state.nowPlaying,
                LocalAudioAmplitude provides viewModel.amplitude,
                LocalThemeTransition provides transition,
                LocalProfileBadge provides state.profile,
                LocalDitherArtwork provides state.ditherArtwork,
            ) {
                AppScaffold(theme, state, viewModel, governor, routes)
                AppUpdatePrompt()
            }
        }
    }
}

@Composable
private fun AppScaffold(
    theme: ThemeSpec, state: AppUiState, viewModel: AppViewModel, governor: AppPerformanceGovernor,
    routes: AudioRouteMonitor,
) {
    val navController = rememberNavController()
    val cupertino = OndaraTheme.cupertinoChrome
    val ondara = OndaraTheme.mochyChrome
    val spotify = OndaraTheme.spotifyChrome
    val glassEnabled = if (ondara) OndaraTheme.blurEffects else !OndaraTheme.brandBackground
    val haze = if (glassEnabled && OndaraTheme.materials.blur > 0.dp) rememberHazeState() else null
    val chrome = rememberChromeState()
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var accountOpen by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var namingPlaylist by rememberSaveable { mutableStateOf(false) }
    var homeScrollRequest by rememberSaveable { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    val systemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val rail = theme.navigation == NavStyle.SIDE_RAIL
    val pill = theme.navigation == NavStyle.FLOATING_GLASS_PILL
    val entry by navController.currentBackStackEntryAsState()
    val destination = entry?.destination
    val view = LocalView.current
    LaunchedEffect(entry) {
        destination?.route?.let { route ->
            PerformanceMetricsState.getHolderForHierarchy(view).state?.putState(AppPerformanceGovernor.SCREEN, route)
            governor.navigated(route)
        }
    }
    val snackbar = LocalSnackbar.current
    val showNotice by governor.showLiteNotice.collectAsStateWithLifecycle()
    LaunchedEffect(showNotice) {
        if (showNotice && snackbar != null) {
            snackbar.show("Activamos el modo ligero para que todo vaya fluido", "Ajustes") {
                navController.navigate(SettingsRoute) { launchSingleTop = true }
            }
            governor.dismissLiteNotice()
        }
    }
    val direct by routes.usbDirect.collectAsStateWithLifecycle()
    LaunchedEffect(direct.failure) {
        direct.failure?.let { snackbar?.show("$it. Usando la salida de Android.") }
    }
    val usbAtFullVolume = direct.sampleRateHz != null && direct.volume == null
    LaunchedEffect(usbAtFullVolume) {
        if (usbAtFullVolume) snackbar?.show("USB directo al 100 %. Ajusta el volumen en el DAC.")
    }
    if (state.onboardingDone == true) {
        UsbDacNotice(routes, state.usbBitPerfect, state.usbDirect, viewModel::enableUsbBitPerfect, viewModel::enableUsbDirect) {
            navController.navigate(UsbOutputRoute) { launchSingleTop = true }
        }
    }
    val fullscreen = FULLSCREEN_ROUTES.any { destination?.hierarchy?.any { node -> node.hasRoute(it) } == true }
    val selected = when {
        spotify -> SPOTIFY_TABS.indexOfFirst { (_, route) -> route != null && destination?.hierarchy?.any { it.hasRoute(route::class) } == true }
        ondara -> ONDARA_TABS.indexOfFirst { (_, route) -> destination?.hierarchy?.any { it.hasRoute(route::class) } == true }
        destination?.hierarchy?.any { it.hasRoute(SearchRoute::class) } == true -> TABS.size
        else -> TABS.indexOfFirst { (_, route) -> destination?.hierarchy?.any { it.hasRoute(route::class) } == true }
    }
    val collapsed = pill && !ondara && !spotify && chrome.collapsed
    val navHeight = when {
        fullscreen -> 0.dp
        spotify -> 56.dp
        ondara -> OndaraPillHeight + OndaraPillGap
        pill -> NavPillHeight + NavPillMargin
        cupertino -> CupertinoTabBarHeight
        theme.navigation == NavStyle.BOTTOM_BAR -> 58.dp
        else -> 0.dp
    }
    val hasPlayer = state.nowPlaying.songId != null && !fullscreen
    // Lo que las listas deben dejar libre abajo: barra + mini-reproductor + márgenes.
    val miniHeight = when {
        spotify -> SpotifyMiniHeight
        ondara -> app.ondara.core.ui.OndaraMiniHeight
        else -> MiniPlayerHeight
    }
    val bottomInset = systemBottom + navHeight + if (hasPlayer) miniHeight + 12.dp else 0.dp

    fun selectTab(route: Any) {
        accountOpen = false
        chrome.expand()
        if (route == HomeRoute) {
            navController.popBackStack(HomeRoute, inclusive = false)
            homeScrollRequest++
        } else if (navController.currentDestination?.hierarchy?.any { it.hasRoute(route::class) } != true) {
            navController.navigate(route) {
                popUpTo<HomeRoute>()
                launchSingleTop = true
            }
        }
    }
    val onNavigate: (Nav) -> Unit = { nav ->
        when (nav) {
            Nav.Account -> accountOpen = true
            Nav.Search -> selectTab(SearchRoute)
            Nav.Radio -> selectTab(RadioRoute)
            else -> navController.navigateTo(nav)
        }
    }
    // Cada cambio de pantalla empieza con la barra expandida.
    LaunchedEffect(destination) { chrome.expand() }
    LaunchedEffect(state.onboardingDone) {
        if (state.onboardingDone == false && navController.currentDestination?.hasRoute(OnboardingRoute::class) != true) {
            navController.navigate(OnboardingRoute) { launchSingleTop = true }
        }
    }
    LaunchedEffect(Unit) { viewModel.notices.collect { notice = it } }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MS)
            notice = null
        }
    }
    BackHandler(enabled = accountOpen) { accountOpen = false }

    Box(Modifier.fillMaxSize()) {
        // Los temas con vidrio capturan el fondo, las pantallas y el velo inferior.
        OndaraBackground(
            if (haze != null) Modifier.hazeSource(haze) else Modifier,
            blurredArtwork = {
                if (state.artworkUrl != null && !OndaraTheme.blurEffects) {
                    SoftBlurArtwork(state.artworkUrl, Modifier.fillMaxSize().graphicsLayer { scaleX = 1.3f; scaleY = 1.3f })
                } else if (state.artworkUrl != null && OndaraTheme.blurEffects) {
                    Artwork(
                        state.artworkUrl,
                        Modifier.fillMaxSize().graphicsLayer {
                            scaleX = 1.3f
                            scaleY = 1.3f
                        }.blur(80.dp),
                        shape = RectangleShape,
                        sizePx = 240,
                        playing = true,
                    )
                }
            },
        ) {
            CompositionLocalProvider(
                LocalBottomInset provides bottomInset,
                LocalStartInset provides if (rail && !fullscreen) RailWidth + 1.dp else 0.dp,
                LocalChromeState provides chrome,
                // Dentro de la fuente de la app no puede haber efectos de su haze: cada pantalla usa el suyo.
                LocalHazeState provides null,
            ) {
                OndaraNavHost(
                    navController,
                    onNavigate,
                    homeScrollRequest = homeScrollRequest,
                    onOnboardingFinished = {
                        viewModel.finishOnboarding()
                        navController.popBackStack(HomeRoute, inclusive = false)
                    },
                )
            }
            // El contenido se funde con el fondo detrás de la barra y del mini-reproductor.
            if (!fullscreen && !rail && !cupertino) BottomFade(bottomInset + 28.dp, Modifier.align(Alignment.BottomCenter))
        }

        CompositionLocalProvider(LocalHazeState provides haze, LocalStartInset provides if (rail && !fullscreen) RailWidth + 1.dp else 0.dp) {
            if (!fullscreen && (!playerExpanded || rail)) {
                if (spotify) SpotifyBottomBar(
                    items = remember { SPOTIFY_TABS.map { it.first } },
                    selected = selected,
                    onSelect = { index ->
                        if (index == SPOTIFY_TABS.lastIndex) creating = true
                        else SPOTIFY_TABS.getOrNull(index)?.second?.let { selectTab(it) }
                    },
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) else if (ondara) OndaraTabPill(
                    remember { ONDARA_TABS.map { it.first } }, selected,
                    { selectTab(ONDARA_TABS[it].second) }, Modifier.align(Alignment.BottomCenter),
                ) else OndaraNavigation(
                    items = remember { TABS.map { it.first } },
                    selected = selected,
                    onSelect = { index -> selectTab(if (index == TABS.size) SearchRoute else TABS[index].second) },
                    modifier = Modifier.align(if (rail) Alignment.CenterStart else Alignment.BottomCenter),
                    search = SEARCH_TAB,
                    collapsed = collapsed,
                    onExpand = {
                        if (TABS.getOrNull(selected)?.second == HomeRoute) selectTab(HomeRoute) else chrome.expand()
                    },
                )
            }
            if (!fullscreen) {
                // Con la barra encogida el mini-reproductor baja y se coloca entre la pestaña activa y Buscar.
                val motion = OndaraTheme.motion
                val side by animateDpAsState(
                    when {
                        ondara -> OndaraPillSide
                        collapsed -> NavPillMargin + NavPillHeight + 8.dp
                        cupertino -> OndaraTheme.spacing.sm
                        else -> NavPillMargin
                    },
                    motion.spring(),
                    label = "miniSide",
                )
                val bottom by animateDpAsState(
                    systemBottom + when {
                        collapsed -> NavPillMargin + (NavPillHeight - MiniPlayerHeight) / 2
                        cupertino -> navHeight + OndaraTheme.spacing.xs
                        else -> navHeight + 8.dp
                    },
                    motion.spring(),
                    label = "miniBottom",
                )
                PlayerHost(
                    expanded = playerExpanded,
                    onExpandedChange = { playerExpanded = it },
                    // El riel lateral (tema Mono) ocupa el borde izquierdo: el mini-reproductor empieza después.
                    miniPadding = PaddingValues(start = side + if (rail) RailWidth + 1.dp else 0.dp, end = side, bottom = bottom),
                    onNavigate = onNavigate,
                    lyrics = remember {
                        LyricsSlots(
                            full = { modifier, close -> LyricsView(modifier, onClose = close) },
                            currentLine = { modifier -> CurrentLyricLine(modifier) },
                            preview = { modifier -> LyricsPreview(modifier) },
                            syncedLine = { app.ondara.feature.lyrics.currentSyncedLine() },
                        )
                    },
                )
            }
            // Hoja de Cuenta: vidrio real (hermana de la fuente), crece desde la esquina del avatar.
            if (!fullscreen) GlassOverlaySheet(accountOpen, { accountOpen = false }, origin = TransformOrigin(0.92f, 0f)) {
                AccountSheetContent(onNavigate = onNavigate, onDismiss = { accountOpen = false })
            }
            if (!fullscreen && spotify && creating) OndaraSheet({ creating = false }, title = "Crear") {
                MenuAction(OndaraIcons.Add, "Nueva playlist", { creating = false; namingPlaylist = true })
                MenuAction(OndaraIcons.Spotify, "Importar de Spotify", {
                    creating = false
                    navController.navigate(SpotifyConnectRoute) { launchSingleTop = true }
                })
            }
            if (spotify && namingPlaylist) NameDialog(
                "Nueva playlist", "Crear", { namingPlaylist = false },
                text = "Ponle un nombre a tu nueva playlist",
            ) { name ->
                namingPlaylist = false
                viewModel.createPlaylist(name) { id -> onNavigate(Nav.Playlist(id)) }
            }
            OndaraSnackbarHost(
                LocalSnackbar.current ?: remember { OndaraSnackbarState() },
                Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset + OndaraTheme.spacing.sm),
            )
            if (state.perfOverlay) PerformanceOverlay(governor)
            notice?.let { text ->
                GlassSurface(
                    Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(OndaraTheme.spacing.md),
                    shape = OndaraTheme.shapes.medium,
                ) { Text(text, Modifier.padding(OndaraTheme.spacing.md), style = OndaraTheme.type.caption, maxLines = 3) }
            }
        }
    }
}

private const val NOTICE_MS = 4_000L
private const val TABLET_MIN_DP = 600

internal fun NavHostController.navigateTo(nav: Nav) {
    when (nav) {
        Nav.Back -> popBackStack()
        is Nav.Album -> navigate(AlbumRoute(nav.id))
        is Nav.Artist -> navigate(ArtistRoute(nav.id))
        is Nav.Playlist -> navigate(PlaylistRoute(nav.id))
        is Nav.Mood -> navigate(MoodRoute(nav.title, nav.browseId, nav.params))
        Nav.ThemeEditor -> navigate(ThemeEditorRoute)
        Nav.Showcase -> navigate(ShowcaseRoute)
        Nav.Downloads -> navigate(LibraryCategoryRoute("downloads"))
        is Nav.LibraryCategory -> navigate(LibraryCategoryRoute(nav.category))
        // Los gestiona AppScaffold (hoja de Cuenta y pestañas); aquí no hay nada que hacer.
        Nav.Account, Nav.Search, Nav.Radio -> Unit
        else -> singleTopRoute(nav)?.let { route -> navigate(route) { launchSingleTop = true } }
    }
}

/** Pantallas que no deben apilarse dos veces si se abren repetidamente. */
@Suppress("CyclomaticComplexMethod") // tabla plana Nav → ruta, una rama por destino
private fun singleTopRoute(nav: Nav): Any? = when (nav) {
    Nav.News -> NewsRoute
    Nav.Settings -> SettingsRoute
    Nav.Themes -> ThemesRoute
    Nav.Login -> LoginRoute
    Nav.Profile -> ProfileRoute
    Nav.SpotifyConnect -> SpotifyConnectRoute
    Nav.Unmatched -> UnmatchedRoute
    Nav.About -> AboutRoute
    Nav.PlayerSettings -> PlayerSettingsRoute
    Nav.AudioLabSpeed -> AudioLabSpeedRoute
    Nav.AudioEqualizer -> AudioEqualizerRoute
    Nav.AudioEffects -> AudioEffectsRoute
    Nav.Servers -> ServersRoute
    Nav.UsbOutput -> UsbOutputRoute
    Nav.AudioPass -> AudioPassRoute
    Nav.SpatialDevice -> SpatialDeviceRoute
    Nav.AutoEq -> AutoEqRoute
    Nav.ProviderOrder -> ProviderOrderRoute
    Nav.Stage -> StageRoute
    Nav.Mixer -> MixerRoute
    Nav.CrossmixSettings -> CrossmixSettingsRoute
    Nav.AudioEngine -> AudioEngineRoute
    Nav.SignalPath -> SignalPathRoute
    Nav.Tutorial -> TutorialRoute
    else -> null
}
