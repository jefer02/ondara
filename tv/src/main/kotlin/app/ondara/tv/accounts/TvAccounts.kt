package app.ondara.tv.accounts

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.SyncRepository
import app.ondara.core.model.AccountsState
import app.ondara.core.model.SyncProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Servicio con el que se inicia sesión en el televisor. */
enum class TvLoginService(val label: String) { YOUTUBE("YouTube Music"), SPOTIFY("Spotify") }

/** Paso del inicio de sesión a pantalla completa. */
@Immutable
sealed interface TvLoginStep {
    /** La página oficial está abierta y el usuario escribe con el control. */
    data object Browsing : TvLoginStep

    /** Se detectó la sesión y se comprueba con el servicio. */
    data object Checking : TvLoginStep

    /** No se pudo (sin WebView, la página no abrió o el servicio rechazó la sesión). */
    data class Failed(val message: String, val canRetry: Boolean = true) : TvLoginStep
}

/** [attempt] cambia en cada reintento: se crea una página nueva, sin cookies. */
@Immutable
data class TvLoginState(val service: TvLoginService, val step: TvLoginStep = TvLoginStep.Browsing, val attempt: Int = 0)

/** Lo que muestra Ajustes › Cuentas. */
@Immutable
data class TvAccountsState(
    val accounts: AccountsState = AccountsState(),
    val sync: SyncProgress = SyncProgress(),
    /** Se pidió «Sincronizar ahora» y todavía no empezó (WorkManager espera a que haya red). */
    val syncQueued: Boolean = false,
    val lastSyncAt: Long = 0L,
)

/** Acciones de la sección de cuentas (las pruebas pasan lambdas vacías). */
@Immutable
data class TvAccountActions(
    val login: (TvLoginService) -> Unit = {},
    val switchYouTube: (id: String) -> Unit = {},
    val signOutYouTube: () -> Unit = {},
    val signOutSpotify: () -> Unit = {},
    val syncNow: () -> Unit = {},
)

/**
 * Cuentas de este televisor. La TV es otra app con su propia bóveda cifrada: el inicio de sesión se hace aquí, en la
 * página oficial, y nada se copia del teléfono. La cookie solo pasa por memoria camino de `AccountRepository`, que la
 * valida y la guarda cifrada; nunca se registra.
 */
@HiltViewModel
class TvAccountsViewModel @Inject constructor(
    private val accounts: AccountRepository,
    private val sync: SyncRepository,
    private val session: TvAccountSession,
) : ViewModel() {
    private val queued = MutableStateFlow(false)
    private val _login = MutableStateFlow<TvLoginState?>(null)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 2)

    val login: StateFlow<TvLoginState?> = _login.asStateFlow()
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val state: StateFlow<TvAccountsState> = combine(accounts.accounts, sync.progress, queued, session.lastSyncAt) { a, p, q, last ->
        TvAccountsState(a, p, q && !p.running, last)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvAccountsState(accounts.accounts.value, sync.progress.value))

    val actions = TvAccountActions(
        login = ::openLogin,
        switchYouTube = ::switchYouTube,
        signOutYouTube = ::signOutYouTube,
        signOutSpotify = ::signOutSpotify,
        syncNow = ::syncNow,
    )

    init {
        // En cuanto la sincronización pedida empieza, deja de estar «en cola».
        viewModelScope.launch { sync.progress.collect { if (it.running) queued.value = false } }
    }

    private fun openLogin(service: TvLoginService) {
        if (_login.value == null) _login.value = TvLoginState(service)
    }

    fun closeLogin() {
        _login.value = null
    }

    fun retryLogin() = _login.update { it?.copy(step = TvLoginStep.Browsing, attempt = it.attempt + 1) }

    /** La página no se pudo usar (sin WebView, sin red, proceso de la página cerrado). */
    fun loginFailed(message: String, canRetry: Boolean) = _login.update { current ->
        current?.takeIf { it.step == TvLoginStep.Browsing }?.copy(step = TvLoginStep.Failed(message, canRetry)) ?: current
    }

    /** La página dejó una sesión: se valida y se guarda cifrada. Solo cuenta la primera de cada intento. */
    fun sessionFound(service: TvLoginService, secret: String) {
        val current = _login.value ?: return
        if (current.service != service || current.step != TvLoginStep.Browsing) return
        _login.value = current.copy(step = TvLoginStep.Checking)
        viewModelScope.launch {
            try {
                val name = when (service) {
                    TvLoginService.YOUTUBE -> accounts.addYouTubeAccount(secret).name
                    TvLoginService.SPOTIFY -> accounts.connectSpotifyWithCookie(secret).name
                }
                _login.value = null
                session.accountChanged(syncNow = true)
                _messages.tryEmit("Sesión iniciada como $name. Trayendo tu biblioteca…")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "${service.label} no aceptó la sesión. Vuelve a intentarlo."
                _login.update { it?.copy(step = TvLoginStep.Failed(message)) }
            }
        }
    }

    private fun switchYouTube(id: String) = perform {
        if (accounts.accounts.value.activeYouTubeId == id) return@perform
        accounts.switchYouTubeAccount(id)
        session.accountChanged(syncNow = true)
        accounts.accounts.value.activeYouTube?.let { _messages.tryEmit("Ahora usas la cuenta ${it.name}.") }
    }

    private fun signOutYouTube() = perform {
        val active = accounts.accounts.value.activeYouTube ?: return@perform
        accounts.removeYouTubeAccount(active.id)
        session.accountChanged(syncNow = accounts.accounts.value.activeYouTube != null)
        _messages.tryEmit("Se cerró la sesión de ${active.name} en este televisor.")
    }

    private fun signOutSpotify() = perform {
        accounts.disconnectSpotify()
        session.accountChanged(syncNow = false)
        _messages.tryEmit("Se cerró la sesión de Spotify en este televisor.")
    }

    private fun syncNow() {
        if (!accounts.accounts.value.anyConnected || sync.progress.value.running) return
        queued.value = true
        sync.syncNow()
    }

    private fun perform(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit(e.message?.takeIf { it.isNotBlank() } ?: "No se pudo completar. Inténtalo de nuevo.")
            }
        }
    }
}

// ---- Textos (puros, se prueban en la JVM) ----

/** «hace 5 min», «hace 3 h», «hace 2 días»; en español siempre, sin depender del idioma del televisor. */
fun relativeTime(nowMs: Long, atMs: Long): String {
    val minutes = ((nowMs - atMs).coerceAtLeast(0L) / 60_000L)
    val hours = minutes / 60
    val days = hours / 24
    return when {
        minutes < 1 -> "hace un momento"
        minutes < 60 -> "hace $minutes min"
        hours < 24 -> "hace $hours h"
        days == 1L -> "hace 1 día"
        else -> "hace $days días"
    }
}

/** Línea bajo «Sincronizar ahora»: lo que está pasando o cuándo fue la última. */
fun syncLine(state: TvAccountsState, nowMs: Long): String {
    val sync = state.sync
    return when {
        sync.running -> {
            val count = if (sync.total > 0) " (${sync.done} de ${sync.total})" else ""
            sync.message.ifBlank { "Sincronizando…" } + count
        }
        state.syncQueued -> "En cola: empieza en cuanto el televisor tenga conexión."
        sync.error != null -> sync.error.orEmpty()
        state.lastSyncAt > 0 -> "Última sincronización: ${relativeTime(nowMs, state.lastSyncAt)}. Se repite sola cada 12 horas."
        else -> "Todavía no se ha sincronizado. Se repite sola cada 12 horas."
    }
}

fun youTubeStatus(accounts: AccountsState): String = accounts.activeYouTube?.let { active ->
    val others = accounts.youtube.size - 1
    "Conectada como ${active.name}" + if (others > 0) " · ${accounts.youtube.size} cuentas en este televisor" else ""
} ?: "Sin conectar"

fun spotifyStatus(accounts: AccountsState): String = accounts.spotify?.let { "Conectada como ${it.name}" } ?: "Sin conectar"

/** Claves de foco de la sección, en orden; la primera es por donde se entra en Ajustes. */
object TvAccountKeys {
    const val YT_LOGIN = "acct/yt-login"
    const val YT_SWITCH = "acct/yt-switch"
    const val YT_ADD = "acct/yt-add"
    const val YT_LOGOUT = "acct/yt-logout"
    const val SP_LOGIN = "acct/sp-login"
    const val SP_LOGOUT = "acct/sp-logout"
    const val SYNC = "acct/sync"

    /** Filas enfocables según el estado: sin botones que no hagan nada (cambiar solo con 2+ cuentas). O(1). */
    fun rows(accounts: AccountsState): List<String> = buildList {
        if (accounts.activeYouTube == null) {
            add(YT_LOGIN)
        } else {
            if (accounts.youtube.size > 1) add(YT_SWITCH)
            add(YT_ADD)
            add(YT_LOGOUT)
        }
        add(if (accounts.spotify == null) SP_LOGIN else SP_LOGOUT)
        if (accounts.anyConnected) add(SYNC)
    }
}
