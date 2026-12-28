package app.ondara

import android.hardware.display.DisplayManager
import android.Manifest
import android.view.KeyEvent
import android.content.Intent
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.util.Rational
import android.content.res.Configuration
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.ondara.feature.home.LocalHomeCovered
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.ondara.core.designsystem.component.BottomFade
import app.ondara.core.designsystem.component.CupertinoTabBarHeight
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
import app.ondara.core.designsystem.component.LocalPlaybackActive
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
import app.ondara.core.domain.VideoModeController
import app.ondara.core.domain.VideoModeState
import app.ondara.core.model.Song
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.PlayerState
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
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.displayed
import app.ondara.core.ui.SpotifyMiniHeight
import app.ondara.core.ui.ProfileBadge
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.rememberArtworkPalette
import app.ondara.feature.lyrics.CurrentLyricLine
import app.ondara.feature.lyrics.LyricsPreview
import app.ondara.feature.lyrics.LyricsView
import app.ondara.feature.player.LyricsSlots
import app.ondara.feature.connect.ConnectIdleBar
import app.ondara.feature.connect.ConnectOverlays
import app.ondara.feature.connect.idleOnTv
import app.ondara.feature.connect.rememberConnectController
import app.ondara.core.ui.LocalOpenDevices
import app.ondara.feature.player.PlayerHost
import app.ondara.feature.player.PictureInPictureVideo
import app.ondara.core.designsystem.component.LocalPictureInPicture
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
import kotlinx.coroutines.flow.MutableStateFlow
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
    remote: RemotePlayback,
) : ViewModel() {
    val state: StateFlow<AppUiState> = combine(
        settings.settings,
        themes.themes,
        // Con un televisor conectado, la portada de fondo y «sonando» son los de la TV (decisión 169).
        remote.displayed(player.state).map { Triple(it.current?.id, it.isPlaying, it.current?.thumbnailUrl) }.distinctUntilChanged(),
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
                    _notices.send("Spotify conectado como ${it.account.name}.")
                    if (it.autoSync) sync.syncNow()
                }
                .onFailure { _notices.send(it.message ?: "No se pudo conectar con Spotify") }
        }
    }
}

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var governor: AppPerformanceGovernor

    @Inject lateinit var routes: AudioRouteMonitor

    @Inject lateinit var player: PlayerController

    @Inject lateinit var video: VideoModeController

    /** Ondara Connect: con un televisor conectado las teclas de volumen mueven el suyo (decisión 174). */
    @Inject lateinit var remote: RemotePlayback

    /** Última tecla de volumen que movió el de la TV: la interfaz enseña «Volumen de …» un momento. */
    private var tvVolumeKeyAt by mutableLongStateOf(0L)

    private var tracker: JankStats? = null
    private var inPip by mutableStateOf(false)
    private val videoVisible = MutableStateFlow(false)
    private val supportsPip by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    private val pipAction by lazy { "$packageName.PIP_TRANSPORT" }
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!inPip || intent.action != pipAction) return
            when (intent.getIntExtra(PIP_COMMAND, 0)) {
                PIP_PREVIOUS -> player.previous()
                PIP_PLAY_PAUSE -> player.togglePlayPause()
                PIP_NEXT -> player.next()
            }
        }
    }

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

    /**
     * Salida del splash de Android 12+: la marca crece un 8 % y se funde junto con el fondo (240 ms), como una onda
     * que se abre hacia la app. Respeta la escala de animaciones del sistema (con 0 desaparece al instante).
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun splashExit() {
        splashScreen.setOnExitAnimationListener { view ->
            // Si la app arranca antes de que la marca termine de trazarse, la salida espera a que acabe.
            // El inicio se mide con el reloj de `SystemClock.uptimeMillis()`, como documenta AndroidX.
            val start = view.iconAnimationStart?.toEpochMilli()
            val duration = view.iconAnimationDuration?.toMillis()
            val drawn = if (start != null && duration != null) start + duration - android.os.SystemClock.uptimeMillis() else 0L
            val wait = drawn.coerceIn(0L, SPLASH_MAX_WAIT_MS)
            view.iconView?.animate()?.scaleX(1.08f)?.scaleY(1.08f)?.setStartDelay(wait)?.setDuration(SPLASH_EXIT_MS)?.start()
            view.animate().alpha(0f).setStartDelay(wait).setDuration(SPLASH_EXIT_MS)
                .setInterpolator(android.view.animation.DecelerateInterpolator())
                .withEndAction { view.remove() }.start()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // El tema de arranque solo pinta el splash; la app usa el tema normal en cuanto se crea la actividad.
        setTheme(R.style.Theme_Ondara)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) splashExit()
        inPip = isInPictureInPictureMode
        if (supportsPip) {
            ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(pipAction), ContextCompat.RECEIVER_NOT_EXPORTED)
            lifecycleScope.launch {
                combine(player.state, video.state, video.videoSize, videoVisible) { playback, mode, size, visible ->
                    PipPlayback(
                        playing = playback.isPlaying || playback.isBuffering,
                        hasTrack = playback.current != null,
                        canSkipNext = playback.canSkipNext,
                        eligible = visible && canEnterPip(playback, mode),
                        size = size,
                    )
                }.distinctUntilChanged().collect { presentation ->
                    if (inPip || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || presentation.eligible) {
                        runCatching { setPictureInPictureParams(pipParams(presentation)) }
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            // Sin este permiso no se ven los controles de reproducción en la notificación.
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (savedInstanceState == null) handleDeepLink(intent)
        setContent { OndaraRoot(appViewModel, governor, routes, inPip, { tvVolumeKeyAt }) { videoVisible.value = it } }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S || !supportsPip || inPip) return
        val playback = player.state.value
        if (videoVisible.value && canEnterPip(playback, video.state.value)) {
            runCatching {
                enterPictureInPictureMode(pipParams(PipPlayback(true, true, playback.canSkipNext, true, video.videoSize.value)))
            }
        }
    }

    override fun onDestroy() {
        if (supportsPip) unregisterReceiver(pipReceiver)
        super.onDestroy()
    }

    private fun pipParams(presentation: PipPlayback): PictureInPictureParams {
        val playing = presentation.playing
        val (width, height) = presentation.size
        val aspect = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(1f / 2.39f, 2.39f) else 16f / 9f
        val actions = buildList {
            if (presentation.hasTrack) {
                add(pipControl(PIP_PREVIOUS, android.R.drawable.ic_media_previous, "Anterior"))
                add(pipControl(PIP_PLAY_PAUSE, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (playing) "Pausar" else "Reproducir"))
                add(pipControl(PIP_NEXT, android.R.drawable.ic_media_next, "Siguiente").apply { isEnabled = presentation.canSkipNext })
            }
        }
        return PictureInPictureParams.Builder()
            .setAspectRatio(Rational((aspect * 1000).toInt().coerceIn(419, 2390), 1000))
            .setActions(actions)
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(presentation.eligible) }
            .build()
    }

    private fun pipControl(command: Int, icon: Int, label: String): RemoteAction {
        val intent = Intent(pipAction).setPackage(packageName).putExtra(PIP_COMMAND, command)
        val pending = PendingIntent.getBroadcast(this, command, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return RemoteAction(Icon.createWithResource(this, icon), label, label, pending)
    }

    // Falso positivo de lint: es el override público de Activity, no la API restringida de androidx.core.
    @android.annotation.SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val steps = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> 1
            KeyEvent.KEYCODE_VOLUME_DOWN -> -1
            else -> 0
        }
        // Con un televisor conectado que deja cambiar su volumen, las teclas son suyas (con volumen fijo, el teléfono
        // sigue con el suyo). En segundo plano lo hace la sesión de Media3, que pasa a ser remota con el de la TV.
        val tvVolume = remote.session.value?.volume
        if (tvVolume != null && steps != 0) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                remote.setVolume(tvVolume.level + steps)
                tvVolumeKeyAt = android.os.SystemClock.uptimeMillis()
            }
            return true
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
    NavItem(OndaraIcons.Wave, "Perfil") to ProfileRoute,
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
    AudioEngineRoute::class, SignalPathRoute::class, AboutRoute::class, LastCrashRoute::class,
)

@Composable
private fun OndaraRoot(
    viewModel: AppViewModel, governor: AppPerformanceGovernor, routes: AudioRouteMonitor,
    inPip: Boolean, tvVolumeKeyAt: () -> Long, onVideoVisible: (Boolean) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val recommended by governor.tier.collectAsStateWithLifecycle()
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val layout = with(density) { windowLayout(window.width.toDp().value, window.height.toDp().value, recommended) }
    val tier = if (inPip) PerformanceTier.MINIMAL else layout.tier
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
            var updateRequest by remember { mutableStateOf(0) }
            val snackbar = remember { OndaraSnackbarState() }
            val swipe: (Song) -> Unit = remember(viewModel, snackbar) {
                { song ->
                    viewModel.queueNext(song)
                    snackbar.show("Se reproducirá a continuación", "Deshacer") { viewModel.undoQueueNext(song.id) }
                }
            }
            CompositionLocalProvider(
                LocalCheckUpdates provides { updateRequest++ },
                LocalSnackbar provides snackbar,
                LocalSongSwipe provides swipe,
                LocalHapticsEnabled provides state.haptics,
                LocalNowPlaying provides state.nowPlaying,
                LocalAudioAmplitude provides viewModel.amplitude,
                LocalPlaybackActive provides state.nowPlaying.isPlaying,
                LocalThemeTransition provides transition,
                LocalProfileBadge provides state.profile,
                LocalDitherArtwork provides state.ditherArtwork,
                LocalPictureInPicture provides inPip,
            ) {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize()
                        .graphicsLayer { alpha = if (inPip) 0f else 1f }
                        .windowInsetsPadding(WindowInsets.captionBar)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .imePadding()) {
                        AppScaffold(theme, state, viewModel, governor, routes, layout, tvVolumeKeyAt, onVideoVisible)
                        if (!inPip) AppUpdatePrompt(updateRequest)
                        if (!inPip) WhatsNewPrompt()
                    }
                    if (inPip) PictureInPictureVideo()
                }
            }
        }
    }
}

@Composable
private fun AppScaffold(
    theme: ThemeSpec, state: AppUiState, viewModel: AppViewModel, governor: AppPerformanceGovernor,
    routes: AudioRouteMonitor, layout: WindowLayout, tvVolumeKeyAt: () -> Long, onVideoVisible: (Boolean) -> Unit,
) {
    val navController = rememberNavController()
    val cupertino = OndaraTheme.cupertinoChrome
    val ondara = OndaraTheme.mochyChrome
    val spotify = OndaraTheme.spotifyChrome
    val glassEnabled = if (ondara) OndaraTheme.blurEffects else !OndaraTheme.brandBackground
    val haze = if (glassEnabled && OndaraTheme.materials.blur > 0.dp) rememberHazeState() else null
    val chrome = rememberChromeState()
    var playerExpanded by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var namingPlaylist by rememberSaveable { mutableStateOf(false) }
    var homeScrollRequest by rememberSaveable { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<String?>(null) }
    val systemBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val navStyle = when {
        theme.navigation == NavStyle.SIDE_RAIL && !layout.railFits -> NavStyle.BOTTOM_BAR
        theme.navigation == NavStyle.FLOATING_GLASS_PILL && layout.narrow && !ondara -> NavStyle.BOTTOM_BAR
        else -> theme.navigation
    }
    val rail = navStyle == NavStyle.SIDE_RAIL && !ondara
    val pill = navStyle == NavStyle.FLOATING_GLASS_PILL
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
    if (state.onboardingDone == true && !LocalPictureInPicture.current) {
        UsbDacNotice(routes, state.usbBitPerfect, state.usbDirect, viewModel::enableUsbBitPerfect, viewModel::enableUsbDirect) {
            navController.navigate(UsbOutputRoute) { launchSingleTop = true }
        }
    }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val fullscreen = (keyboardOpen && destination?.hasRoute(SearchRoute::class) == true) ||
        (!ondara && destination?.hasRoute(ProfileRoute::class) == true) ||
        FULLSCREEN_ROUTES.any { destination?.hierarchy?.any { node -> node.hasRoute(it) } == true }
    SideEffect { onVideoVisible(playerExpanded && !fullscreen && state.nowPlaying.songId != null) }
    // Reproductor expandido a pantalla completa: sin hora ni batería. Un gesto desde arriba las muestra un momento.
    val immersive = playerExpanded && !fullscreen && state.nowPlaying.songId != null && !LocalPictureInPicture.current
    DisposableEffect(immersive, view) {
        val window = (view.context as? ComponentActivity)?.window
        val insets = window?.let { WindowCompat.getInsetsController(it, view) }
        if (immersive && insets != null) {
            insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            insets.hide(WindowInsetsCompat.Type.statusBars())
        }
        onDispose { if (immersive) insets?.show(WindowInsetsCompat.Type.statusBars()) }
    }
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
        navStyle == NavStyle.BOTTOM_BAR -> 58.dp
        else -> 0.dp
    }
    // Ondara Connect: mientras la música suena en un televisor, el reproductor de siempre (mini y completo) muestra lo
    // que suena allí con «Sonando en …» (decisión 169). Solo si en la TV no suena nada hay una barra propia.
    val connect = rememberConnectController()
    val tvIdle = connect.idleOnTv()
    LaunchedEffect(tvIdle) { if (tvIdle) playerExpanded = false }
    val hasPlayer = (state.nowPlaying.songId != null || tvIdle) && !fullscreen
    // Lo que las listas deben dejar libre abajo: barra + mini-reproductor + márgenes.
    val miniHeight = when {
        spotify -> SpotifyMiniHeight
        ondara -> app.ondara.core.ui.OndaraMiniHeight
        else -> MiniPlayerHeight
    }
    val bottomInset = systemBottom + navHeight + if (hasPlayer) miniHeight + 12.dp else 0.dp

    fun selectTab(route: Any) {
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
    val checkUpdates = LocalCheckUpdates.current
    val onNavigate: (Nav) -> Unit = { nav ->
        when (nav) {
            Nav.CheckUpdates -> checkUpdates()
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
                LocalHomeCovered provides (playerExpanded || LocalPictureInPicture.current),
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

        CompositionLocalProvider(
            LocalHazeState provides haze,
            LocalStartInset provides if (rail && !fullscreen) RailWidth + 1.dp else 0.dp,
            LocalOpenDevices provides connect::openDevices,
        ) {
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
                    { selectTab(ONDARA_TABS[it].second) }, Modifier.align(Alignment.BottomCenter).widthIn(max = 600.dp),
                ) else OndaraNavigation(
                    items = remember { TABS.map { it.first } },
                    selected = selected,
                    onSelect = { index -> selectTab(if (index == TABS.size) SearchRoute else TABS[index].second) },
                    modifier = Modifier.align(if (rail) Alignment.CenterStart else Alignment.BottomCenter),
                    search = SEARCH_TAB,
                    collapsed = collapsed,
                    style = navStyle,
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
                        cupertino && !pill -> OndaraTheme.spacing.sm
                        else -> NavPillMargin
                    },
                    motion.spring(),
                    label = "miniSide",
                )
                val bottom by animateDpAsState(
                    systemBottom + when {
                        collapsed -> NavPillMargin + (NavPillHeight - MiniPlayerHeight) / 2
                        cupertino -> navHeight + OndaraTheme.spacing.sm
                        else -> navHeight + 8.dp
                    },
                    motion.spring(),
                    label = "miniBottom",
                )
                if (tvIdle) ConnectIdleBar(
                    connect,
                    Modifier.align(Alignment.BottomCenter).padding(start = side + if (rail) RailWidth + 1.dp else 0.dp, end = side, bottom = bottom)
                        .then(if (ondara) Modifier.widthIn(max = 600.dp) else Modifier),
                ) else PlayerHost(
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

            ConnectOverlays(connect, tvVolumeKeyAt())

            if (!fullscreen && spotify && creating) OndaraSheet({ creating = false }, title = "Crear") {
                MenuAction(OndaraIcons.Add, "Nueva playlist", { creating = false; namingPlaylist = true })
                MenuAction(OndaraIcons.Spotify, "Importar de Spotify", {
                    creating = false
                    navController.navigate(SpotifyConnectRoute(forImport = true)) { launchSingleTop = true }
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
private const val SPLASH_EXIT_MS = 240L

/** Espera máxima para que la marca termine de trazarse antes de salir (duración del vector del splash). */
private const val SPLASH_MAX_WAIT_MS = 820L
private const val PIP_COMMAND = "comando"
private const val PIP_PREVIOUS = 1
private const val PIP_PLAY_PAUSE = 2
private const val PIP_NEXT = 3

private data class PipPlayback(
    val playing: Boolean, val hasTrack: Boolean, val canSkipNext: Boolean, val eligible: Boolean, val size: Pair<Int, Int>,
)

internal data class WindowLayout(val narrow: Boolean, val railFits: Boolean, val tier: PerformanceTier)

internal fun windowLayout(widthDp: Float, heightDp: Float, tier: PerformanceTier): WindowLayout = WindowLayout(
    narrow = widthDp > 0f && widthDp < 360f,
    railFits = widthDp >= 600f && heightDp >= 360f,
    tier = if ((widthDp > 0f && widthDp < 360f) || (heightDp > 0f && heightDp < 480f)) maxOf(tier, PerformanceTier.LIGHT) else tier,
)

internal fun canEnterPip(playback: PlayerState, mode: VideoModeState): Boolean =
    playback.isPlaying && mode is VideoModeState.Playing && mode.songId == playback.current?.id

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
        is Nav.ImportMusic -> navigate(ImportMusicRoute(nav.source)) { launchSingleTop = true }
        is Nav.LibraryCategory -> navigate(LibraryCategoryRoute(nav.category))
        // Los gestiona AppScaffold (pestañas); aquí no hay nada que hacer.
        Nav.Search, Nav.Radio -> Unit
        else -> singleTopRoute(nav)?.let { route -> navigate(route) { launchSingleTop = true } }
    }
}

/** Pantallas que no deben apilarse dos veces si se abren repetidamente. */
@Suppress("CyclomaticComplexMethod") // tabla plana Nav → ruta, una rama por destino
private fun singleTopRoute(nav: Nav): Any? = when (nav) {
    Nav.News -> NewsRoute
    Nav.Settings -> SettingsRoute
    Nav.Themes -> ThemesRoute
    Nav.Login -> LoginRoute()
    Nav.LoginForImport -> LoginRoute(autoSync = false)
    Nav.Account, Nav.Profile -> ProfileRoute
    Nav.Hub -> HubRoute
    Nav.SpotifyConnect -> SpotifyConnectRoute()
    Nav.SpotifyConnectForImport -> SpotifyConnectRoute(forImport = true)
    Nav.Unmatched -> UnmatchedRoute
    Nav.About -> AboutRoute
    Nav.LastCrash -> LastCrashRoute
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
