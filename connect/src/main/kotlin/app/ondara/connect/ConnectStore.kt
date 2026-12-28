package app.ondara.connect

import android.content.Context
import android.os.Build
import android.provider.Settings
import app.ondara.core.connect.crypto.Kdf
import app.ondara.core.connect.protocol.PublicIds
import app.ondara.core.connect.protocol.cleanDeviceName
import app.ondara.core.data.SecretRead
import app.ondara.core.data.SecretStore
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Identidad de este aparato en Ondara Connect: un id aleatorio de 16 bytes (no es el del hardware ni sirve para
 * rastrear fuera de la red de casa) y el nombre que el sistema le da al aparato. El id no es secreto.
 */
@Singleton
class ConnectIdentity @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs by lazy { context.getSharedPreferences("ondara_connect", Context.MODE_PRIVATE) }

    val id: String by lazy {
        prefs.getString(KEY_ID, null)?.takeIf(PublicIds::isDeviceId)
            ?: Kdf.random(16).joinToString("") { "%02x".format(it) }.also { prefs.edit().putString(KEY_ID, it).apply() }
    }

    /** Nombre del aparato (Ajustes › Acerca de) o el modelo. */
    fun name(fallback: String): String {
        val system = runCatching { Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
        return cleanDeviceName(system ?: Build.MODEL.orEmpty(), fallback)
    }

    private companion object {
        const val KEY_ID = "device_id"
    }
}

/** Un aparato emparejado. [key] es el secreto de 32 bytes: solo vive aquí (cifrado) y en la memoria de la sesión. */
class PairedDevice(val id: String, val name: String, val key: ByteArray, val pairedAtMs: Long)

@Serializable
private data class StoredPairing(val name: String, val key: String, val pairedAtMs: Long)

/**
 * Secretos de emparejamiento guardados en el [SecretStore] (AES-256-GCM con clave del Android Keystore), nunca en
 * preferencias ni en copias de seguridad. La TV guarda los teléfonos; el teléfono, los televisores. Lectura en memoria
 * tras la primera carga.
 */
open class PairingStore(private val secrets: SecretStore, private val slot: String) {
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), StoredPairing.serializer())
    private val _devices = MutableStateFlow<List<PairedDevice>>(emptyList())
    private var loaded = false

    /** Emparejados, del más reciente al más antiguo. */
    val devices: StateFlow<List<PairedDevice>> = _devices.asStateFlow()

    suspend fun load(): List<PairedDevice> = mutex.withLock { ensureLoaded() }

    suspend fun key(id: String): ByteArray? = load().firstOrNull { it.id == id }?.key

    /** @throws app.ondara.core.data.SecretStoreException si no se pudo guardar. */
    suspend fun save(id: String, name: String, key: ByteArray, now: Long = System.currentTimeMillis()) = mutex.withLock {
        val next = ensureLoaded().filterNot { it.id == id } + PairedDevice(id, name, key.copyOf(), now)
        persist(next.sortedByDescending { it.pairedAtMs }.take(MAX_DEVICES))
    }

    suspend fun forget(id: String) = mutex.withLock { persist(ensureLoaded().filterNot { it.id == id }) }

    private suspend fun ensureLoaded(): List<PairedDevice> {
        if (loaded) return _devices.value
        val read = secrets.read(slot)
        val devices = when (read) {
            is SecretRead.Value -> runCatching { json.decodeFromString(serializer, read.text) }.getOrDefault(emptyMap())
                .mapNotNull { (id, stored) ->
                    val key = runCatching { Base64.getDecoder().decode(stored.key) }.getOrNull()
                    if (!PublicIds.isDeviceId(id) || key?.size != KEY_SIZE) null else PairedDevice(id, stored.name, key, stored.pairedAtMs)
                }
                .sortedByDescending { it.pairedAtMs }
            SecretRead.Absent -> emptyList()
            // Keystore ocupado: no se cachea, se reintenta en la siguiente lectura.
            is SecretRead.Unavailable -> return emptyList()
        }
        loaded = true
        _devices.value = devices
        return devices
    }

    private suspend fun persist(devices: List<PairedDevice>) {
        val map = devices.associate { it.id to StoredPairing(it.name, Base64.getEncoder().encodeToString(it.key), it.pairedAtMs) }
        secrets.save(slot, if (map.isEmpty()) null else json.encodeToString(serializer, map))
        _devices.value = devices
        loaded = true
    }

    companion object {
        const val KEY_SIZE = 32
        const val MAX_DEVICES = 16
    }
}

/** En la TV: los teléfonos que pueden controlarla. */
@Singleton
class PairedPhones @Inject constructor(secrets: SecretStore) : PairingStore(secrets, "connect.phones.v1")

/** En el teléfono: los televisores que puede controlar. */
@Singleton
class PairedTvs @Inject constructor(secrets: SecretStore) : PairingStore(secrets, "connect.tvs.v1")
