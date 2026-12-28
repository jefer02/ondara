package app.ondara.tv

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.tvui.TvDestination
import app.ondara.core.tvui.TvDialog
import app.ondara.core.tvui.TvDialogAction
import app.ondara.core.tvui.TvMessage
import app.ondara.core.tvui.TvNoticeHost
import app.ondara.core.tvui.TvNoticeState
import app.ondara.core.tvui.TvSidebar
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberTvNoticeState
import app.ondara.core.tvui.tryFocus
import app.ondara.tv.home.TvHomeScreen
import app.ondara.tv.player.TvNowPlayingScreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import app.ondara.tv.settings.TvSettingsScreen
import app.ondara.tv.videos.TvVideosScreen
import androidx.hilt.navigation.compose.hiltViewModel
import app.ondara.tv.library.TvLibraryScreen
import app.ondara.tv.search.TvSearchEntryViewModel
import app.ondara.tv.search.TvSearchScreen

/** Destinos de la barra lateral, en el orden del encargo. */
object TvRoutes {
    const val NOW = "now"
    const val HOME = "home"
    const val SEARCH = "search"
    const val VIDEOS = "videos"
    const val LIBRARY = "library"
    const val SETTINGS = "settings"

    val destinations = listOf(
        TvDestination(HOME, "Inicio", OndaraIcons.Home),
        TvDestination(SEARCH, "Buscar", OndaraIcons.Search),
        TvDestination(VIDEOS, "Videos", OndaraIcons.Video),
        TvDestination(LIBRARY, "Biblioteca", OndaraIcons.Library),
        TvDestination(SETTINGS, "Ajustes", OndaraIcons.Settings),
    )

    /** «Reproduciendo» encabeza la barra solo cuando hay algo en la cola: nunca un destino vacío. */
    val nowPlaying = TvDestination(NOW, "Reproduciendo", OndaraIcons.Headphones)
    val all = listOf(nowPlaying) + destinations

    fun visible(hasQueue: Boolean) = if (hasQueue) all else destinations
}

/** Qué hacer al pulsar Atrás según dónde esté el foco. Pura (se prueba en la JVM). */
enum class BackAction { FOCUS_SIDEBAR, GO_HOME, EXIT }

fun backAction(sidebarFocused: Boolean, selected: String): BackAction = when {
    !sidebarFocused -> BackAction.FOCUS_SIDEBAR
    selected != TvRoutes.HOME -> BackAction.GO_HOME
    else -> BackAction.EXIT
}

/**
 * Raíz de Ondara TV: barra lateral + pantalla actual + avisos. Reglas de foco:
 * - siempre hay un elemento con foco: si se pierde (una lista cambió, se cerró un menú) vuelve a la pantalla actual
 *   (a su último elemento) o, si no tiene nada enfocable, a la barra lateral;
 * - cada pantalla guarda su estado (listas, foco) al cambiar de destino y lo recupera al volver;
 * - Atrás desde el contenido lleva a la barra lateral; desde la barra, a Inicio; desde Inicio, sale (avisando si suena
 *   música, que nunca se corta sin preguntar).
 */
@Composable
fun TvRoot(
    version: String,
    isPlaying: () -> Boolean,
    needsProbe: Boolean,
    onProbe: (app.ondara.core.domain.perf.TvProbe) -> Unit,
    onExit: (stopMusic: Boolean) -> Unit,
    onNavigated: () -> Unit,
    hasQueue: Boolean = false,
    openPlayer: Flow<Long> = emptyFlow(),
    /** Un diálogo de fuera de la pantalla (actualización) tiene el foco. */
    dialogOpen: Boolean = false,
    /** Lo que se pinta encima (el diálogo de actualización recoge su propio estado: su progreso no recompone la raíz). */
    overlay: @Composable () -> Unit = {},
) {
    if (needsProbe) {
        TvIntro(onProbe)
        return
    }
    // Texto que llega del teléfono: se escribe en Buscar y, si estaba en otra pantalla, la abre.
    val searchEntry: TvSearchEntryViewModel = hiltViewModel()
    TvShell(
        isPlaying,
        onExit,
        onNavigated,
        hasQueue = hasQueue,
        openPlayer = openPlayer,
        openSearch = searchEntry.open,
        dialogOpen = dialogOpen,
    ) { route, contentReady, notices ->
        when (route) {
            TvRoutes.NOW -> TvNowPlayingScreen(onContentReady = contentReady)
            TvRoutes.HOME -> TvHomeScreen(onContentReady = contentReady, onMessage = notices::show)
            TvRoutes.SETTINGS -> TvSettingsScreen(version, onContentReady = contentReady, onMessage = notices::show)
            TvRoutes.SEARCH -> TvSearchScreen(onContentReady = contentReady, onMessage = notices::show)
            TvRoutes.VIDEOS -> TvVideosScreen(onContentReady = contentReady)
            else -> TvLibraryScreen(onContentReady = contentReady, onMessage = notices::show)
        }
    }
    overlay()
}

/** Barra lateral, pantalla, foco, Atrás y avisos; [screen] pinta el destino (las pruebas pasan pantallas sin red). */
@Composable
fun TvShell(
    isPlaying: () -> Boolean,
    onExit: (stopMusic: Boolean) -> Unit,
    onNavigated: () -> Unit,
    initialRoute: String = TvRoutes.HOME,
    hasQueue: Boolean = false,
    openPlayer: Flow<Long> = emptyFlow(),
    /** Llegó texto para Buscar (del teléfono): se abre Buscar. */
    openSearch: Flow<Unit> = emptyFlow(),
    /** Hay un diálogo de fuera (actualización) con el foco: el guardián no debe quitárselo. */
    dialogOpen: Boolean = false,
    screen: @Composable (route: String, contentReady: () -> Unit, notices: TvNoticeState) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(initialRoute) }
    val sidebarRequesters = remember { TvRoutes.all.associate { it.key to FocusRequester() } }
    // Una entrada por pantalla: durante el fundido conviven la que sale y la que entra, y el foco debe ir a la nueva.
    val screenEntries = remember { TvRoutes.all.associate { it.key to FocusRequester() } }
    var sidebarFocused by remember { mutableStateOf(false) }
    var contentFocused by remember { mutableStateOf(false) }
    var pendingContentFocus by remember { mutableStateOf(true) }
    var exitDialog by remember { mutableStateOf(false) }
    var lastKeyAt by remember { mutableLongStateOf(0L) }
    val notices = rememberTvNoticeState()
    val holder = rememberSaveableStateHolder()
    val immersive = remember { mutableStateOf(false) }
    val sidebarAlpha = animateFloatAsState(
        if (immersive.value && !sidebarFocused) 0f else 1f,
        tween(if (TvTheme.effects.screenMs == 0) 0 else SIDEBAR_FADE_MS),
        label = "barra",
    )

    fun focusSidebar() = tryFocus(sidebarRequesters.getValue(selected))
    val contentReady: () -> Unit = {
        if (pendingContentFocus) {
            pendingContentFocus = false
            tryFocus(screenEntries.getValue(selected))
        }
    }

    // Al empezar a sonar algo desde una tarjeta se abre «Reproduciendo»: se ve al momento que el OK hizo algo.
    LaunchedEffect(openPlayer) {
        openPlayer.collect { requestedAt ->
            if (lastKeyAt > requestedAt) return@collect
            if (selected != TvRoutes.NOW) {
                selected = TvRoutes.NOW
                onNavigated()
            }
            pendingContentFocus = true
        }
    }
    LaunchedEffect(openSearch) {
        openSearch.collect {
            if (selected != TvRoutes.SEARCH) {
                selected = TvRoutes.SEARCH
                onNavigated()
            }
            pendingContentFocus = true
        }
    }
    // Una pantalla lleva a otro destino (la Biblioteca vacía ofrece Buscar y Ajustes), como si se eligiera en la barra.
    val navigate: (String) -> Unit = remember(onNavigated) {
        { key ->
            if (key != selected) {
                selected = key
                onNavigated()
            }
            pendingContentFocus = true
        }
    }
    // Si la cola se vacía con «Reproduciendo» abierto, se vuelve a Inicio (el destino desaparece de la barra).
    LaunchedEffect(hasQueue) {
        if (!hasQueue && selected == TvRoutes.NOW) {
            selected = TvRoutes.HOME
            pendingContentFocus = true
        }
    }

    // Guardián del foco: dos fotogramas sin foco en ningún sitio (y sin diálogo) → se recupera.
    LaunchedEffect(sidebarFocused || contentFocused, exitDialog || dialogOpen) {
        if (sidebarFocused || contentFocused || exitDialog || dialogOpen) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        if (sidebarFocused || contentFocused) return@LaunchedEffect
        tryFocus(screenEntries.getValue(selected))
        withFrameNanos { }
        if (!sidebarFocused && !contentFocused) focusSidebar()
    }

    BackHandler(enabled = !exitDialog && !dialogOpen) {
        when (backAction(sidebarFocused, selected)) {
            BackAction.FOCUS_SIDEBAR -> focusSidebar()
            BackAction.GO_HOME -> {
                selected = TvRoutes.HOME
                tryFocus(sidebarRequesters.getValue(TvRoutes.HOME))
                onNavigated()
            }
            BackAction.EXIT -> if (isPlaying()) exitDialog = true else onExit(false)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            // Si el usuario ya movió el foco, la carga de Inicio no se lo quita.
            .onPreviewKeyEvent {
                pendingContentFocus = false
                if (it.type == KeyEventType.KeyDown) lastKeyAt = SystemClock.uptimeMillis()
                false
            },
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .onFocusChanged { contentFocused = it.hasFocus }
                .focusGroup(),
        ) {
            val ms = TvTheme.effects.screenMs
            AnimatedContent(
                targetState = selected,
                transitionSpec = { fadeIn(tween(ms)) togetherWith fadeOut(tween(ms / 2)) },
                label = "pantalla",
            ) { route ->
                Box(Modifier.fillMaxSize().focusRequester(screenEntries.getValue(route)).focusGroup()) {
                    CompositionLocalProvider(LocalTvImmersive provides immersive, LocalTvNavigate provides navigate) {
                        holder.SaveableStateProvider(route) { screen(route, contentReady, notices) }
                    }
                }
            }
        }
        TvSidebar(
            destinations = TvRoutes.visible(hasQueue),
            selected = selected,
            onSelect = { key ->
                if (key != selected) {
                    selected = key
                    onNavigated()
                }
                pendingContentFocus = true
            },
            requester = sidebarRequesters::getValue,
            onFocusChange = { sidebarFocused = it },
            onMoveRight = { tryFocus(screenEntries.getValue(selected)) },
            // Sobre el vídeo de «Reproduciendo» la barra no lleva velo opaco (sería una franja negra) y en el modo
            // ambiente se desvanece con los controles.
            solid = selected != TvRoutes.NOW,
            modifier = Modifier.graphicsLayer { alpha = sidebarAlpha.value },
        )
        TvNoticeHost(notices)
    }

    if (exitDialog) {
        TvDialog(
            title = "¿Salir de Ondara?",
            body = "La música está sonando. Puedes dejarla en segundo plano o detenerla al salir.",
            actions = listOf(
                TvDialogAction("Seguir escuchando") {
                    exitDialog = false
                    onExit(false)
                },
                TvDialogAction("Detener y salir") {
                    exitDialog = false
                    onExit(true)
                },
                TvDialogAction("Cancelar") { exitDialog = false },
            ),
            onDismiss = { exitDialog = false },
        )
    }
}

/** Destino de una fase posterior: se dice con claridad qué llegará, sin botones que no hagan nada. */
@Composable
internal fun Upcoming(title: String, body: String) {
    Box(Modifier.fillMaxSize().padding(start = TvSpacing.contentStart), contentAlignment = Alignment.Center) {
        TvMessage(OndaraIcons.Info, "$title llega en la próxima versión", body)
    }
}

/**
 * Modo ambiente de «Reproduciendo»: la pantalla lo activa tras unos segundos sin teclas con el vídeo sonando y el
 * marco (barra lateral) se desvanece con sus controles.
 */
val LocalTvImmersive = staticCompositionLocalOf<MutableState<Boolean>> { mutableStateOf(false) }

/** Ir a otro destino de la barra lateral desde una pantalla (con el foco en su contenido). */
val LocalTvNavigate = staticCompositionLocalOf<(String) -> Unit> { {} }

private const val SIDEBAR_FADE_MS = 500
