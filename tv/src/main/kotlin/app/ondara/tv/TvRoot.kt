package app.ondara.tv

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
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
import app.ondara.tv.settings.TvSettingsScreen

/** Destinos de la barra lateral, en el orden del encargo. */
object TvRoutes {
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
) {
    if (needsProbe) {
        TvIntro(onProbe)
        return
    }
    TvShell(isPlaying, onExit, onNavigated) { route, contentReady, notices ->
        when (route) {
            TvRoutes.HOME -> TvHomeScreen(onContentReady = contentReady, onMessage = notices::show)
            TvRoutes.SETTINGS -> TvSettingsScreen(version, onContentReady = contentReady)
            TvRoutes.SEARCH -> Upcoming("Buscar", "Teclado para el control, voz si el televisor la ofrece y texto desde tu teléfono.")
            TvRoutes.VIDEOS -> Upcoming("Videos", "Estrenos, recomendados y videos de tus artistas a pantalla completa.")
            else -> Upcoming("Biblioteca", "Lo guardado en este televisor y, con tu teléfono conectado, sus playlists.")
        }
    }
}

/** Barra lateral, pantalla, foco, Atrás y avisos; [screen] pinta el destino (las pruebas pasan pantallas sin red). */
@Composable
fun TvShell(
    isPlaying: () -> Boolean,
    onExit: (stopMusic: Boolean) -> Unit,
    onNavigated: () -> Unit,
    initialRoute: String = TvRoutes.HOME,
    screen: @Composable (route: String, contentReady: () -> Unit, notices: TvNoticeState) -> Unit,
) {
    var selected by rememberSaveable { mutableStateOf(initialRoute) }
    val sidebarRequesters = remember { TvRoutes.destinations.associate { it.key to FocusRequester() } }
    // Una entrada por pantalla: durante el fundido conviven la que sale y la que entra, y el foco debe ir a la nueva.
    val screenEntries = remember { TvRoutes.destinations.associate { it.key to FocusRequester() } }
    var sidebarFocused by remember { mutableStateOf(false) }
    var contentFocused by remember { mutableStateOf(false) }
    var pendingContentFocus by remember { mutableStateOf(true) }
    var exitDialog by remember { mutableStateOf(false) }
    val notices = rememberTvNoticeState()
    val holder = rememberSaveableStateHolder()

    fun focusSidebar() = tryFocus(sidebarRequesters.getValue(selected))
    val contentReady: () -> Unit = {
        if (pendingContentFocus) {
            pendingContentFocus = false
            tryFocus(screenEntries.getValue(selected))
        }
    }

    // Guardián del foco: dos fotogramas sin foco en ningún sitio (y sin diálogo) → se recupera.
    LaunchedEffect(sidebarFocused || contentFocused, exitDialog) {
        if (sidebarFocused || contentFocused || exitDialog) return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        if (sidebarFocused || contentFocused) return@LaunchedEffect
        tryFocus(screenEntries.getValue(selected))
        withFrameNanos { }
        if (!sidebarFocused && !contentFocused) focusSidebar()
    }

    BackHandler(enabled = !exitDialog) {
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
                    holder.SaveableStateProvider(route) { screen(route, contentReady, notices) }
                }
            }
        }
        TvSidebar(
            destinations = TvRoutes.destinations,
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
