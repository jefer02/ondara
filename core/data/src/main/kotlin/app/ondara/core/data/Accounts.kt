package app.ondara.core.data

import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.SpotifyAuthorizationResult
import app.ondara.core.model.AccountsState
import app.ondara.core.model.SpotifyAccount
import app.ondara.core.model.YouTubeAccount
import app.ondara.source.innertube.InnerTubeClient
import app.ondara.source.spotify.PkceAuthProvider
import app.ondara.source.spotify.SpotifyAuthProvider
import app.ondara.source.spotify.SpotifyClient
import app.ondara.source.spotify.WebCookieAuthProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class StoredYouTubeAccount(val account: YouTubeAccount, val cookie: String)

@Serializable
internal data class AccountsVault(
    val youtube: List<StoredYouTubeAccount> = emptyList(),
    val activeId: String? = null,
    val spotify: SpotifyAccount? = null,
)

/**
 * Estado en memoria de las cuentas, respaldado por [SecretStore]. Es la pieza que lee el cliente de
 * InnerTube en cada petición ([activeCookie]) y no depende de él, lo que evita un ciclo de inyección.
 */
@Singleton
class AccountStore @Inject constructor(private val secrets: SecretStore, @ApplicationScope private val scope: CoroutineScope) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _vault = MutableStateFlow(AccountsVault())
    private val _state = MutableStateFlow(AccountsState())
    val state: StateFlow<AccountsState> = _state.asStateFlow()
    private val loaded = MutableStateFlow(false)

    /** Cookie de la cuenta de YouTube activa, o vacío. Lectura O(n) sobre las cuentas (≤ unas pocas). */
    val activeCookie: String
        get() = _vault.value.let { v -> v.youtube.firstOrNull { it.account.id == v.activeId }?.cookie.orEmpty() }

    /** Las cuentas se leyeron bien (o no había): solo entonces se puede escribir encima. */
    @Volatile private var readable = false

    init {
        scope.launch {
            // Un fallo pasajero del Keystore no debe parecer «sin cuentas»: se reintenta antes de rendirse.
            for (wait in RETRY_DELAYS_MS) {
                if (reload()) break
                kotlinx.coroutines.delay(wait)
            }
            loaded.value = true
        }
        scope.launch { secrets.sessionsLost.collect { lost -> publish(_vault.value, lost) } }
    }

    private suspend fun reload(): Boolean = when (val read = secrets.read(KEY)) {
        is SecretRead.Value -> {
            runCatching { json.decodeFromString(AccountsVault.serializer(), read.text) }.getOrNull()?.let { publish(it) }
            readable = true
            true
        }
        SecretRead.Absent -> {
            readable = true
            true
        }
        is SecretRead.Unavailable -> false
    }

    internal suspend fun awaitLoaded() {
        loaded.first { it }
    }

    internal val vault: AccountsVault get() = _vault.value

    /**
     * Guarda las cuentas. Si no se pudieron leer, se reintenta y, si sigue fallando, no se escribe nada: si no,
     * se sobrescribirían las cuentas guardadas con una lista vacía. @throws SecretStoreException
     */
    internal suspend fun update(transform: (AccountsVault) -> AccountsVault) {
        awaitLoaded()
        if (!readable && !reload()) throw SecretStoreException("No se pudo acceder a las cuentas guardadas. Inténtalo de nuevo.")
        val next = transform(_vault.value)
        secrets.save(KEY, json.encodeToString(AccountsVault.serializer(), next))
        if (next.youtube.isNotEmpty() || next.spotify != null) secrets.acknowledgeLostSessions()
        publish(next)
    }

    private fun publish(vault: AccountsVault, lost: Boolean = secrets.sessionsLost.value) {
        _vault.value = vault
        _state.value = AccountsState(vault.youtube.map { it.account }, vault.activeId, vault.spotify, sessionsLost = lost)
    }

    private companion object {
        const val KEY = "accounts"
        val RETRY_DELAYS_MS = listOf(1_000L, 3_000L, 0L)
    }
}

/** Elige la estrategia de autenticación de Spotify según la cuenta conectada (patrón Strategy). */
@Singleton
class SpotifySession @Inject constructor(
    private val store: AccountStore,
    val pkce: PkceAuthProvider,
    val webCookie: WebCookieAuthProvider,
) {
    val provider: SpotifyAuthProvider get() = if (store.vault.spotify?.experimental == true) webCookie else pkce
}

@Singleton
class AccountRepositoryImpl @Inject constructor(
    private val store: AccountStore,
    private val innerTube: InnerTubeClient,
    private val session: SpotifySession,
    private val spotify: SpotifyClient,
    private val settings: SettingsRepository,
    private val spotifyData: SpotifyLocalData,
    @ApplicationScope scope: CoroutineScope,
) : AccountRepository {
    override val accounts: StateFlow<AccountsState> = store.state

    init {
        // Migración v1 → v2: la cookie vivía en claro en los ajustes; pasa al almacén cifrado.
        scope.launch {
            store.awaitLoaded()
            val legacy = settings.settings.first().youtubeCookie
            if (legacy.isNotBlank()) {
                runCatching { addYouTubeAccount(legacy) }.onFailure { register(legacy, YouTubeAccount(LEGACY_ID, "Cuenta de YouTube")) }
                settings.update { it.copy(youtubeCookie = "") }
            }
        }
    }

    override suspend fun addYouTubeAccount(cookie: String): YouTubeAccount = withContext(Dispatchers.IO) {
        require("SAPISID=" in cookie) { "No se detectó una sesión de YouTube Music" }
        val info = runCatching { innerTube.accountInfo(cookie) }.getOrNull()
            ?: throw IllegalArgumentException("YouTube no reconoció la sesión; vuelve a iniciar sesión")
        val id = (info.handle ?: info.name).lowercase().filter { it.isLetterOrDigit() || it == '@' || it == '.' || it == '_' }.ifEmpty { LEGACY_ID }
        YouTubeAccount(id, info.name, info.handle, info.avatarUrl).also { register(cookie, it) }
    }

    private suspend fun register(cookie: String, account: YouTubeAccount) = store.update { vault ->
        vault.copy(youtube = vault.youtube.filterNot { it.account.id == account.id } + StoredYouTubeAccount(account, cookie), activeId = account.id)
    }

    override suspend fun switchYouTubeAccount(id: String) = store.update { vault ->
        if (vault.youtube.any { it.account.id == id }) vault.copy(activeId = id) else vault
    }

    override suspend fun removeYouTubeAccount(id: String) {
        store.update { vault ->
            val rest = vault.youtube.filterNot { it.account.id == id }
            vault.copy(youtube = rest, activeId = if (vault.activeId == id) rest.firstOrNull()?.account?.id else vault.activeId)
        }
        // Sin ninguna sesión, las playlists reflejadas de YouTube dejan de tener sentido.
        if (store.vault.youtube.isEmpty()) spotifyData.clearYouTubeMirror()
    }

    override suspend fun spotifyAuthorizationUrl(autoSync: Boolean): String = session.pkce.beginAuthorization(autoSync)

    override suspend fun completeSpotifyAuthorization(callbackUri: String): SpotifyAuthorizationResult = withContext(Dispatchers.IO) {
        val autoSync = session.pkce.completeAuthorization(callbackUri)
        store.update { it.copy(spotify = SpotifyAccount(PENDING_ID, "Spotify", experimental = false)) }
        SpotifyAuthorizationResult(describeSpotify(experimental = false), autoSync)
    }

    override suspend fun connectSpotifyWithCookie(spDc: String): SpotifyAccount = withContext(Dispatchers.IO) {
        session.webCookie.signInWithCookie(spDc)
        store.update { it.copy(spotify = SpotifyAccount(PENDING_ID, "Spotify", experimental = true)) }
        describeSpotify(experimental = true)
    }

    /** Completa nombre y avatar; si `me` falla la cuenta queda conectada con un nombre genérico. */
    private suspend fun describeSpotify(experimental: Boolean): SpotifyAccount {
        val me = runCatching { spotify.me() }.getOrNull()
        val account = SpotifyAccount(me?.id ?: PENDING_ID, me?.displayName?.ifBlank { null } ?: "Spotify", me?.imageUrl, experimental)
        store.update { it.copy(spotify = account) }
        return account
    }

    override suspend fun disconnectSpotify() {
        runCatching { session.pkce.signOut() }
        runCatching { session.webCookie.signOut() }
        store.update { it.copy(spotify = null) }
        spotifyData.clearSpotify()
    }

    private companion object {
        const val LEGACY_ID = "youtube"
        const val PENDING_ID = "spotify"
    }
}
