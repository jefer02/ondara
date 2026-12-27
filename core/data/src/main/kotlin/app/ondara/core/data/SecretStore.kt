package app.ondara.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.ondara.source.spotify.SpotifyTokenStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.KeyStoreException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** No se pudo leer o guardar el almacén cifrado ahora mismo; lo guardado no se ha tocado. */
class SecretStoreException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Resultado de leer una clave sin confundir «no hay nada» con «ahora no se puede leer». */
sealed interface SecretRead {
    data class Value(val text: String) : SecretRead
    data object Absent : SecretRead
    data class Unavailable(val cause: Throwable) : SecretRead
}

/** Clave del almacén. Separada para poder probar los fallos del Keystore sin un teléfono. */
interface VaultKeys {
    /** Clave existente, o `null` si no hay ninguna. Nunca crea una. @throws KeyStoreUnavailable si no hay Keystore. */
    fun existing(): SecretKey?

    fun create(): SecretKey
}

/** Este entorno no tiene Android Keystore (pruebas en JVM): los secretos viven solo en memoria. */
class KeyStoreUnavailable(cause: Throwable) : Exception(cause)

private class AndroidVaultKeys : VaultKeys {
    private fun store(): KeyStore = try {
        KeyStore.getInstance(KEYSTORE).apply { load(null) }
    } catch (e: KeyStoreException) {
        throw KeyStoreUnavailable(e)
    }

    override fun existing(): SecretKey? = store().getKey(ALIAS, null) as? SecretKey

    override fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
    }.generateKey()

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "ondara_secrets_v1"
    }
}

/**
 * Almacén cifrado de secretos (cookies de sesión, tokens y contraseñas de servidores): un mapa clave → valor en JSON
 * cifrado con **AES-256-GCM**, con la clave en el **Android Keystore** (no exportable).
 *
 * Distingue tres casos al leer:
 * - **sin archivo**: almacén vacío;
 * - **fallo pasajero** (Keystore o disco ocupados): no se guarda nada en memoria ni se sobrescribe el archivo; se
 *   vuelve a intentar en la siguiente lectura y las escrituras fallan con [SecretStoreException];
 * - **archivo dañado** o cifrado con una clave que ya no existe: se aparta como copia (`vault-danado-<fecha>.bin`, no
 *   se borra), se empieza vacío y [sessionsLost] pide volver a iniciar sesión.
 *
 * Nunca se crea una clave nueva si ya existe un archivo cifrado. Sin Keystore (pruebas en JVM) todo vive en memoria y
 * nunca se escribe nada en claro. Lecturas O(1) tras la primera carga; cada escritura reescribe el archivo.
 */
@Singleton
class SecretStore internal constructor(dir: File, private val keys: VaultKeys) : SpotifyTokenStore {
    @Inject constructor(@ApplicationContext context: Context) : this(File(context.filesDir, "secrets"), AndroidVaultKeys())

    private val file = File(dir, "vault.bin")
    private val mutex = Mutex()
    private var cache: Map<String, String>? = null
    private var memoryOnly = false
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), String.serializer())
    private val _sessionsLost = MutableStateFlow(false)

    /** `true` si se apartó un almacén ilegible: hay que volver a iniciar sesión. */
    val sessionsLost: StateFlow<Boolean> = _sessionsLost.asStateFlow()

    /** Valor de [key], o `null` si no hay o si ahora no se puede leer (ver [read] para distinguirlo). */
    override suspend fun load(key: String): String? = (read(key) as? SecretRead.Value)?.text

    suspend fun read(key: String): SecretRead = mutex.withLock {
        try {
            entries()[key]?.let(SecretRead::Value) ?: SecretRead.Absent
        } catch (e: SecretStoreException) {
            SecretRead.Unavailable(e)
        }
    }

    /** @throws SecretStoreException si no se pudo guardar; entonces el archivo y la memoria quedan como estaban. */
    override suspend fun save(key: String, value: String?) = mutex.withLock {
        val next = entries().toMutableMap()
        if (value == null) next.remove(key) else next[key] = value
        persist(next)
        cache = next
    }

    /** El usuario ya vio el aviso de sesiones perdidas (o volvió a entrar). */
    fun acknowledgeLostSessions() {
        _sessionsLost.value = false
    }

    private suspend fun entries(): Map<String, String> = cache ?: withContext(Dispatchers.IO) { readFile() }.also { cache = it }

    @Suppress("ThrowsCount", "ReturnCount") // cada tipo de fallo se trata distinto: pasajero, dañado o sin Keystore
    private fun readFile(): Map<String, String> {
        val key = try {
            keys.existing()
        } catch (e: KeyStoreUnavailable) {
            memoryOnly = true
            return emptyMap()
        } catch (e: Exception) {
            if (!file.exists()) return emptyMap()
            throw SecretStoreException("El almacén seguro no responde", e)
        }
        if (!file.exists()) return emptyMap()
        // Hay archivo pero su clave ya no existe (p. ej. datos restaurados en otro teléfono): no se puede recuperar.
        if (key == null) return quarantine(null)
        val bytes = try {
            file.readBytes()
        } catch (e: IOException) {
            throw SecretStoreException("No se pudo leer el almacén seguro", e)
        }
        if (bytes.size <= IV_SIZE) return quarantine(null)
        val plain = try {
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_SIZE)) }
            cipher.doFinal(bytes, IV_SIZE, bytes.size - IV_SIZE)
        } catch (e: AEADBadTagException) {
            return quarantine(e)
        } catch (e: GeneralSecurityException) {
            throw SecretStoreException("El almacén seguro no responde", e)
        } catch (e: java.security.ProviderException) {
            throw SecretStoreException("El almacén seguro no responde", e)
        }
        return try {
            json.decodeFromString(serializer, plain.decodeToString())
        } catch (e: Exception) {
            quarantine(e)
        }
    }

    /** Aparta el archivo ilegible como copia y empieza vacío. Si no se puede apartar, no se toca nada. */
    private fun quarantine(cause: Throwable?): Map<String, String> {
        val copy = File(file.parentFile, "vault-danado-${System.currentTimeMillis()}.bin")
        if (!file.renameTo(copy)) throw SecretStoreException("No se pudo apartar el almacén dañado", cause)
        android.util.Log.w(TAG, "Almacén de secretos ilegible: apartado como ${copy.name}")
        _sessionsLost.value = true
        return emptyMap()
    }

    private suspend fun persist(map: Map<String, String>) = withContext(Dispatchers.IO) {
        if (memoryOnly) return@withContext
        try {
            val key = keys.existing() ?: run {
                // Solo se crea una clave nueva si no queda ningún archivo cifrado con la anterior.
                if (file.exists()) throw SecretStoreException("La clave del almacén seguro no está disponible")
                keys.create()
            }
            val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key) }
            val body = cipher.doFinal(json.encodeToString(serializer, map).toByteArray())
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeBytes(cipher.iv + body)
            if (!tmp.renameTo(file)) {
                tmp.delete()
                throw SecretStoreException("No se pudo guardar el almacén seguro")
            }
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: KeyStoreUnavailable) {
            memoryOnly = true
        } catch (e: Exception) {
            throw SecretStoreException("No se pudo guardar el almacén seguro", e)
        }
    }

    private companion object {
        const val TAG = "OndaraSecrets"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
    }
}
