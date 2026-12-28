package app.ondara.tv.accounts

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.tvui.FocusOnEnterEffect
import app.ondara.core.tvui.TvButton
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import java.net.URI
import kotlinx.coroutines.delay

/**
 * Páginas oficiales de inicio de sesión y cómo se reconoce que terminó. Puro (se prueba en la JVM): las URLs se leen
 * con `java.net.URI`, no con `android.net.Uri`.
 */
object TvWebLogin {
    /** La misma página que usa el teléfono: inicio de sesión de Google que vuelve a YouTube Music. */
    const val YOUTUBE_START =
        "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
    const val YOUTUBE_ORIGIN = "https://music.youtube.com"
    const val SPOTIFY_START = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
    const val SPOTIFY_ORIGIN = "https://open.spotify.com"

    /** Versión de Chromium por debajo de la cual se avisa de que Google o Spotify podrían rechazar el navegador. */
    const val OLD_WEBVIEW_MAJOR = 90

    fun startUrl(service: TvLoginService) = when (service) {
        TvLoginService.YOUTUBE -> YOUTUBE_START
        TvLoginService.SPOTIFY -> SPOTIFY_START
    }

    fun origin(service: TvLoginService) = when (service) {
        TvLoginService.YOUTUBE -> YOUTUBE_ORIGIN
        TvLoginService.SPOTIFY -> SPOTIFY_ORIGIN
    }

    /** Solo se navega por https: ni http (la red de la app sí lo permite) ni `intent:`, `market:`… */
    fun allowed(url: String): Boolean = runCatching { URI(url).scheme.equals("https", ignoreCase = true) }.getOrDefault(false)

    /** La página llegó a [host] por https (el destino final del inicio de sesión). */
    fun reached(url: String, host: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme.equals("https", ignoreCase = true) && uri.host.equals(host, ignoreCase = true)
    }.getOrDefault(false)

    /**
     * Sesión que se guarda al terminar: para YouTube, la cabecera de cookies completa de `music.youtube.com` (debe traer
     * `SAPISID`, como en el teléfono); para Spotify, solo el valor de `sp_dc`. `null` si todavía no hay sesión.
     */
    fun session(service: TvLoginService, pageUrl: String, cookies: String?): String? {
        val parts = cookies.orEmpty().split(';').map { it.trim() }
        return when (service) {
            TvLoginService.YOUTUBE -> cookies.takeIf {
                reached(pageUrl, "music.youtube.com") && parts.any { it.startsWith("SAPISID=") && it.substringAfter('=').isNotBlank() }
            }
            TvLoginService.SPOTIFY -> parts.firstOrNull { it.startsWith("sp_dc=") }?.substringAfter('=')
                ?.takeIf { it.isNotBlank() && reached(pageUrl, "open.spotify.com") }
        }
    }

    /** «74.0.3729.186» → 74. `null` si no se sabe. */
    fun webViewMajor(versionName: String?): Int? = versionName?.substringBefore('.')?.trim()?.toIntOrNull()

    fun isOld(versionName: String?): Boolean = webViewMajor(versionName)?.let { it < OLD_WEBVIEW_MAJOR } ?: false
}

/**
 * Inicio de sesión a pantalla completa con la página oficial. Va en un `Dialog` propio: tapa la barra lateral, tiene
 * su propio foco (la página) y Atrás retrocede en la página o, si no hay a dónde, cierra. El teclado es el del sistema.
 */
@Composable
fun TvLoginDialog(
    login: TvLoginState,
    onSession: (TvLoginService, String) -> Unit,
    onFailed: (message: String, canRetry: Boolean) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    val density = LocalDensity.current
    val page = remember { mutableStateOf<WebView?>(null) }
    val webViewVersion = remember { installedWebViewVersion() }
    Dialog(
        onDismissRequest = {
            val web = page.value
            if (web != null && web.canGoBack()) web.goBack() else onClose()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false),
    ) {
        // La ventana del diálogo trae la densidad del sistema: se vuelve a dar la del lienzo de TV (ver TvTheme).
        CompositionLocalProvider(LocalDensity provides density) {
            TvLoginFrame(login, webViewVersion, onRetry, onClose) {
                key(login.attempt) {
                    LoginPage(login.service, page, onSession, onFailed)
                }
            }
        }
    }
}

/**
 * Marco del inicio de sesión sin la página (también lo usan las capturas): encabezado discreto con instrucciones y,
 * debajo, la página, «Comprobando la cuenta…» o el error con Reintentar y Volver.
 */
@Composable
fun TvLoginFrame(
    login: TvLoginState,
    webViewVersion: String?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    page: @Composable () -> Unit,
) {
    val colors = OndaraTheme.colors
    Column(
        Modifier
            .fillMaxSize()
            .background(colors.background)
            .semantics { paneTitle = "Iniciar sesión en ${login.service.label}" },
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = TvSpacing.safeHorizontal, end = TvSpacing.safeHorizontal, top = TvSpacing.safeVertical, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(44.dp).background(colors.surface, OndaraTheme.shapes.large), contentAlignment = Alignment.Center) {
                Icon(login.service.icon, contentDescription = null, tint = colors.accent, size = 24.dp)
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Iniciar sesión en ${login.service.label}", style = TvTheme.type.bodyStrong, color = colors.onBackground, maxLines = 1)
                Text(
                    "Flechas para moverte · OK para escribir o pulsar · Atrás para volver. La sesión se guarda cifrada solo en este televisor.",
                    style = TvTheme.type.secondary,
                    color = colors.onMuted,
                    maxLines = 2,
                )
                if (TvWebLogin.isOld(webViewVersion)) {
                    Text(
                        "El navegador interno de este televisor es antiguo (Chromium ${TvWebLogin.webViewMajor(webViewVersion)}). " +
                            "Si la página no te deja continuar, actualiza «Android System WebView».",
                        style = TvTheme.type.secondary,
                        color = colors.onMuted,
                        maxLines = 2,
                    )
                }
            }
        }
        // La página también respeta los márgenes seguros: algunos televisores recortan los bordes (overscan).
        Box(Modifier.fillMaxWidth().weight(1f).padding(start = TvSpacing.safeHorizontal, end = TvSpacing.safeHorizontal, bottom = TvSpacing.safeVertical)) {
            when (val step = login.step) {
                TvLoginStep.Browsing -> page()
                TvLoginStep.Checking -> Centered {
                    Text("Comprobando la cuenta…", style = TvTheme.type.title, color = colors.onBackground)
                    Spacer(Modifier.height(16.dp))
                    Skeleton(Modifier.size(width = 360.dp, height = 10.dp))
                }
                is TvLoginStep.Failed -> LoginFailure(step, onRetry, onClose)
            }
        }
    }
}

@Composable
private fun LoginFailure(step: TvLoginStep.Failed, onRetry: () -> Unit, onClose: () -> Unit) {
    val first = remember { FocusRequester() }
    Centered {
        Box(Modifier.size(88.dp).background(OndaraTheme.colors.surface, OndaraTheme.shapes.large), contentAlignment = Alignment.Center) {
            Icon(OndaraIcons.Info, contentDescription = null, tint = OndaraTheme.colors.accent, size = 40.dp)
        }
        Spacer(Modifier.height(24.dp))
        Text("No se pudo iniciar sesión", style = TvTheme.type.title, color = OndaraTheme.colors.onBackground, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(step.message, style = TvTheme.type.body, color = OndaraTheme.colors.onMuted, textAlign = TextAlign.Center)
        Spacer(Modifier.height(28.dp))
        Row(Modifier.focusGroup(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (step.canRetry) TvButton("Reintentar", onRetry, Modifier.focusRequester(first))
            TvButton("Volver", onClose, if (step.canRetry) Modifier else Modifier.focusRequester(first))
        }
    }
    FocusOnEnterEffect(first, step)
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 640.dp).padding(TvSpacing.safeVertical), horizontalAlignment = Alignment.CenterHorizontally) {
            content()
        }
    }
}

/**
 * La página oficial en un WebView que recibe el foco (la cruceta la recorre con la navegación espacial de Chromium,
 * activa en aparatos sin pantalla táctil). Empieza y termina sin cookies; la sesión solo sale de aquí hacia
 * [onSession] y nunca se registra.
 */
@Composable
private fun LoginPage(
    service: TvLoginService,
    page: androidx.compose.runtime.MutableState<WebView?>,
    onSession: (TvLoginService, String) -> Unit,
    onFailed: (String, Boolean) -> Unit,
) {
    val session by rememberUpdatedState(onSession)
    val failed by rememberUpdatedState(onFailed)
    var loaded by remember { mutableStateOf(false) }
    var landed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // Una caja débil puede tardar en abrir la página, pero no se queda esperando para siempre.
    LaunchedEffect(loaded) {
        if (loaded) return@LaunchedEffect
        delay(LOAD_TIMEOUT_MS)
        failed("La página de ${service.label} no terminó de abrir. Revisa la conexión del televisor e inténtalo de nuevo.", true)
    }
    // Spotify fija `sp_dc` al terminar el inicio de sesión; al llegar al reproductor web se busca cada segundo.
    LaunchedEffect(landed) {
        if (!landed || service != TvLoginService.SPOTIFY) return@LaunchedEffect
        while (true) {
            val web = page.value ?: return@LaunchedEffect
            val found = runCatching { TvWebLogin.session(service, web.url.orEmpty(), CookieManager.getInstance().getCookie(TvWebLogin.SPOTIFY_ORIGIN)) }.getOrNull()
            if (found != null) {
                session(service, found)
                return@LaunchedEffect
            }
            delay(1_000)
        }
    }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize().focusRequester(focus),
            factory = { context ->
                createLoginWebView(
                    context,
                    service,
                    onLoaded = { loaded = true },
                    onPage = { web, url ->
                        if (TvWebLogin.reached(url, URI(TvWebLogin.origin(service)).host)) landed = true
                        val cookies = runCatching { CookieManager.getInstance().getCookie(TvWebLogin.origin(service)) }.getOrNull()
                        TvWebLogin.session(service, url, cookies)?.let { session(service, it) }
                        if (!web.hasFocus()) web.requestFocus()
                    },
                    onError = { message, retry -> failed(message, retry) },
                ).also { if (it is WebView) page.value = it }
            },
            onRelease = { view ->
                page.value = null
                (view as? WebView)?.let(::releaseLoginWebView)
            },
        )
        if (!loaded) {
            Column(
                Modifier.fillMaxSize().background(OndaraTheme.colors.background).padding(vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Abriendo la página de ${service.label}…", style = TvTheme.type.body, color = OndaraTheme.colors.onMuted)
                Skeleton(Modifier.size(width = 420.dp, height = 40.dp))
                Skeleton(Modifier.size(width = 560.dp, height = 56.dp))
                Skeleton(Modifier.size(width = 560.dp, height = 56.dp))
                Skeleton(Modifier.size(width = 200.dp, height = 48.dp), shape = OndaraTheme.shapes.large)
            }
        }
    }
    FocusOnEnterEffect(focus)
}

/**
 * Crea la página; si el televisor no tiene WebView (algunos Fire TV y Android TV lo traen desactivado, y entonces
 * `WebView(context)` lanza), devuelve una vista vacía y lo dice con claridad.
 */
@SuppressLint("SetJavaScriptEnabled")
private fun createLoginWebView(
    context: Context,
    service: TvLoginService,
    onLoaded: () -> Unit,
    onPage: (WebView, String) -> Unit,
    onError: (String, Boolean) -> Unit,
): View {
    val web = try {
        WebView(context)
    } catch (_: Throwable) {
        return View(context).also {
            it.post {
                onError(
                    "Este televisor no tiene el componente para abrir páginas web (Android System WebView), o está " +
                        "desactivado, así que aquí no se puede iniciar sesión. Si tu televisor permite instalarlo o activarlo, " +
                        "hazlo y vuelve a intentarlo.",
                    false,
                )
            }
        }
    }
    return web.apply {
        isFocusable = true
        isFocusableInTouchMode = true
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        // Sin ventanas emergentes: lo que se abriría en otra se carga en esta (el control no maneja dos páginas).
        settings.setSupportMultipleWindows(false)
        settings.saveFormData = false
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        cookies.setAcceptThirdPartyCookies(this, true)
        webViewClient = LoginClient(service, onLoaded, onPage, onError)
        // Se empieza sin ninguna sesión anterior en el WebView.
        cookies.removeAllCookies {
            cookies.flush()
            loadUrl(TvWebLogin.startUrl(service))
        }
    }
}

private class LoginClient(
    private val service: TvLoginService,
    private val onLoaded: () -> Unit,
    private val onPage: (WebView, String) -> Unit,
    private val onError: (String, Boolean) -> Unit,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
        !TvWebLogin.allowed(request.url.toString())

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = Unit

    override fun onPageFinished(view: WebView, url: String) {
        onLoaded()
        onPage(view, url)
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame) onError("No se pudo abrir la página de ${service.label}. Revisa la conexión del televisor.", true)
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
        if (request.isForMainFrame && errorResponse.statusCode >= HTTP_SERVER_ERROR) {
            onError("${service.label} no respondió (HTTP ${errorResponse.statusCode}). Inténtalo de nuevo en un rato.", true)
        }
    }

    /** Sin esto, si el sistema cierra el proceso de la página (poca memoria) se cerraría la app entera. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        onError("La página se cerró porque el televisor se quedó sin memoria. Vuelve a intentarlo.", true)
        return true
    }
}

/** Al salir no queda nada: ni cookies, ni almacenamiento, ni caché, ni historial. */
private fun releaseLoginWebView(web: WebView) {
    runCatching {
        web.stopLoading()
        web.clearHistory()
        web.clearCache(true)
        web.clearFormData()
        web.destroy()
    }
    runCatching {
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        WebStorage.getInstance().deleteAllData()
    }
}

/** Versión del WebView del sistema o `null` si no hay (o el sistema no lo dice). */
private fun installedWebViewVersion(): String? = runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull()

private val TvLoginService.icon
    get() = when (this) {
        TvLoginService.YOUTUBE -> OndaraIcons.YouTube
        TvLoginService.SPOTIFY -> OndaraIcons.Spotify
    }

private const val LOAD_TIMEOUT_MS = 25_000L
private const val HTTP_SERVER_ERROR = 500
