package app.ondara.core.data.servers

import android.content.Context
import app.ondara.core.data.SecretRead
import app.ondara.core.data.SecretStore
import app.ondara.core.data.SecretStoreException
import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind
import app.ondara.source.servers.AddonProvider
import app.ondara.source.servers.JellyfinProvider
import app.ondara.source.servers.SubsonicProvider
import app.ondara.source.servers.normalizeBaseUrl
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import app.ondara.core.network.CleartextPolicy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Servidores en `files/servers.json` (sin secretos) + contraseñas/tokens en [SecretStore] (AES‑256‑GCM con clave
 * de Android Keystore). Los secretos se cargan una vez en memoria para que los proveedores firmen URLs de forma
 * síncrona (el hilo de carga de Media3 no puede suspender).
 *
 * Los proveedores se reconstruyen solo cuando cambia la lista de servidores: O(s).
 */
@Singleton
class ServerRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val secrets: SecretStore,
    private val http: HttpClient,
) : ServerRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = File(context.filesDir, "servers.json")
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(ServerConfig.serializer())
    private val mutex = Mutex()
    private val secretCache = ConcurrentHashMap<String, String>()
    private val _servers = MutableStateFlow<List<ServerConfig>>(emptyList())
    override val servers: StateFlow<List<ServerConfig>> = _servers.asStateFlow()

    /** Id de dispositivo estable para Jellyfin (no identifica al usuario fuera de su propio servidor). */
    private val deviceId: String by lazy {
        val idFile = File(context.filesDir, "servers.device")
        idFile.takeIf(File::exists)?.readText()?.trim()?.takeIf(String::isNotEmpty) ?: UUID.randomUUID().toString().also { idFile.writeText(it) }
    }

    override val providers: StateFlow<List<MusicProvider>> = _servers
        .map { list -> list.filter(ServerConfig::enabled).map(::build) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Se completa al terminar la primera lectura de `servers.json` (aunque falle), ver [awaitLoaded]. */
    private val loadedSignal = kotlinx.coroutines.CompletableDeferred<Unit>()

    init {
        scope.launch {
            try {
                val loaded = runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())
                loaded.forEach { config -> loadSecret(config.secretKey) }
                _servers.value = loaded
                allowCleartext()
            } finally {
                loadedSignal.complete(Unit)
            }
        }
    }

    override suspend fun awaitLoaded() {
        loadedSignal.await()
        providers.first { built -> _servers.value.filter(ServerConfig::enabled).all { s -> built.any { it.id == s.providerId } } }
    }

    /** Proveedor para un servidor (también para probar uno aún no guardado). */
    fun build(config: ServerConfig, secretOverride: String? = null): MusicProvider {
        val secret = { secretOverride ?: secretCache[config.secretKey] }
        return when (config.kind) {
            ServerKind.SUBSONIC -> SubsonicProvider(config, secret, http)
            ServerKind.JELLYFIN -> JellyfinProvider(config, secret, http, deviceId)
            ServerKind.ADDON -> AddonProvider(config, secret, http)
        }
    }

    override suspend fun save(config: ServerConfig, secret: String?): Result<String> {
        val normalized = config.copy(id = config.id.ifBlank { UUID.randomUUID().toString().take(8) }, baseUrl = normalizeBaseUrl(config.baseUrl))
        // Un servidor `http://` nuevo se puede probar antes de guardarlo; la interfaz ya pidió confirmación.
        val result = CleartextPolicy.whileTesting(normalized.baseUrl) { build(normalized, secret).testConnection() }
        val description = result.getOrElse { return result }
        return try {
            mutex.withLock {
                if (secret != null) {
                    // Si el almacén cifrado falla, no se guarda el servidor: quedaría sin contraseña.
                    secrets.save(normalized.secretKey, secret)
                    secretCache[normalized.secretKey] = secret
                }
                _servers.update { list -> list.filterNot { it.id == normalized.id } + normalized.copy(serverVersion = description) }
                persist()
            }
            result
        } catch (e: SecretStoreException) {
            Result.failure(e)
        }
    }

    /** Contraseña de un servidor; un fallo pasajero del almacén se reintenta un par de veces. */
    private suspend fun loadSecret(key: String) {
        repeat(SECRET_ATTEMPTS) { attempt ->
            when (val read = secrets.read(key)) {
                is SecretRead.Value -> { secretCache[key] = read.text; return }
                SecretRead.Absent -> return
                is SecretRead.Unavailable -> if (attempt < SECRET_ATTEMPTS - 1) kotlinx.coroutines.delay(SECRET_RETRY_MS)
            }
        }
    }

    override suspend fun remove(id: String): Unit = mutex.withLock {
        _servers.value.firstOrNull { it.id == id }?.let {
            secrets.save(it.secretKey, null)
            secretCache.remove(it.secretKey)
        }
        _servers.update { list -> list.filterNot { it.id == id } }
        persist()
    }

    override suspend fun setEnabled(id: String, enabled: Boolean): Unit = mutex.withLock {
        _servers.update { list -> list.map { if (it.id == id) it.copy(enabled = enabled) else it } }
        persist()
    }

    override suspend fun test(id: String): Result<String> {
        val config = _servers.value.firstOrNull { it.id == id } ?: return Result.failure(IllegalArgumentException("Servidor desconocido"))
        return build(config).testConnection()
    }

    private suspend fun persist() {
        withContext(Dispatchers.IO) {
            val tmp = File(file.parentFile, "servers.json.tmp")
            tmp.writeText(json.encodeToString(serializer, _servers.value))
            tmp.renameTo(file)
        }
        allowCleartext()
    }

    private fun allowCleartext() = CleartextPolicy.configure("servers", _servers.value.map(ServerConfig::baseUrl))
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ServersModule {
    @Binds abstract fun servers(impl: ServerRepositoryImpl): ServerRepository
}

private const val SECRET_ATTEMPTS = 3
private const val SECRET_RETRY_MS = 1_500L
