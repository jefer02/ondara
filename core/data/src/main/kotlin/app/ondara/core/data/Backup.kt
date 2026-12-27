package app.ondara.core.data

import androidx.room.withTransaction
import app.ondara.core.database.CacheDao
import app.ondara.core.database.FavoriteEntity
import app.ondara.core.database.HistoryEntity
import app.ondara.core.database.LibraryDao
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.database.PageCacheEntity
import app.ondara.core.database.PinEntity
import app.ondara.core.database.PlaylistEntity
import app.ondara.core.database.SavedItemEntity
import app.ondara.core.database.toEntity
import app.ondara.core.domain.BackupRepository
import app.ondara.core.domain.CustomThemeArchive
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.domain.taste.TasteRepository
import app.ondara.core.model.ArtworkRef
import app.ondara.core.model.Song
import app.ondara.core.model.TasteFeedback
import app.ondara.core.model.UserSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
internal data class BackupPlaylist(
    val id: String,
    val name: String,
    val createdAt: Long,
    val songIds: List<String>,
    // --- v2 ---
    val source: String = "ONDARA",
    val remoteId: String? = null,
    val thumbnailUrl: String? = null,
    val author: String? = null,
)

@Serializable
internal data class BackupFavorite(val songId: String, val addedAt: Long)

@Serializable
internal data class BackupPlay(val songId: String, val playedAt: Long)

/** Fila de fijados o guardados (álbumes y artistas seguidos): el JSON del elemento tal cual lo guarda la app. */
@Serializable
internal data class BackupItem(val key: String, val json: String, val at: Long)

/**
 * Formato del backup. v1: ajustes, canciones, favoritos, playlists (sin origen) e historial. v2 añade origen, id
 * remoto, portada y autor de cada playlist; fijados, álbumes guardados y artistas seguidos; señales de recomendación
 * y temas propios. Un archivo v1 se lee con los valores por defecto de lo nuevo.
 */
@Serializable
internal data class BackupData(
    val version: Int = 1,
    val settings: UserSettings,
    val songs: List<Song>,
    val favorites: List<BackupFavorite>,
    val playlists: List<BackupPlaylist>,
    val history: List<BackupPlay>,
    // --- v2 ---
    val pins: List<BackupItem> = emptyList(),
    val saved: List<BackupItem> = emptyList(),
    val taste: TasteFeedback? = null,
    val themes: List<String> = emptyList(),
)

/**
 * Cifrado opcional del backup: PBKDF2-HMAC-SHA256 + AES-256-GCM. `ONDARA2` usa 600 000 iteraciones (recomendación
 * actual de OWASP); los archivos `ONDARA1` (120 000) se siguen abriendo.
 */
internal object BackupCrypto {
    enum class Header(val magic: ByteArray, val iterations: Int) {
        V1("ONDARA1".toByteArray(), 120_000),
        V2("ONDARA2".toByteArray(), 600_000),
    }

    private const val SALT = 16
    private const val IV = 12

    private fun header(bytes: ByteArray): Header? = Header.entries.firstOrNull { h ->
        bytes.size > h.magic.size && bytes.copyOfRange(0, h.magic.size).contentEquals(h.magic)
    }

    fun isEncrypted(bytes: ByteArray) = header(bytes) != null

    fun encrypt(plain: ByteArray, password: String, header: Header = Header.V2): ByteArray {
        val random = SecureRandom()
        val salt = ByteArray(SALT).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val key = key(password, salt, header.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        return header.magic + salt + iv + cipher.doFinal(plain)
    }

    fun decrypt(bytes: ByteArray, password: String): ByteArray {
        val header = header(bytes) ?: throw IllegalArgumentException("El archivo no es un backup cifrado de Ondara")
        val start = header.magic.size
        require(bytes.size > start + SALT + IV) { "El archivo está incompleto" }
        val salt = bytes.copyOfRange(start, start + SALT)
        val iv = bytes.copyOfRange(start + SALT, start + SALT + IV)
        val key = key(password, salt, header.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv)) }
        return try {
            cipher.doFinal(bytes, start + SALT + IV, bytes.size - start - SALT - IV)
        } catch (e: java.security.GeneralSecurityException) {
            throw IllegalArgumentException("Contraseña incorrecta o archivo dañado", e)
        }
    }

    private fun key(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }
}

/**
 * Exporta y restaura la biblioteca. Restaurar es todo o nada para la base de datos: primero se valida el archivo
 * entero (formato, versión, temas) sin tocar nada, y después se escribe en Room dentro de una sola transacción. Los
 * ajustes y los temas se aplican solo si la transacción terminó. Nunca salen ni se pisan datos de este dispositivo:
 * cookie de sesión, ruta de la foto de perfil, rutas de portadas descargadas y mediciones de rendimiento.
 */
@Singleton
class BackupRepositoryImpl @Inject constructor(
    private val database: OndaraDatabase,
    private val dao: LibraryDao,
    private val cache: CacheDao,
    private val settings: SettingsRepository,
    private val servers: ServerRepository,
    private val themes: CustomThemeArchive,
    private val taste: TasteRepository,
) : BackupRepository {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    override suspend fun export(password: String?): ByteArray = withContext(Dispatchers.IO) {
        val data = BackupData(
            version = VERSION,
            settings = settings.settings.first().withoutDeviceData(),
            // Las portadas de Subsonic no pueden llevar credenciales (u, t, s, p) fuera del dispositivo.
            songs = portable(dao.librarySongs().map { it.toModel() }),
            favorites = dao.allFavorites().map { BackupFavorite(it.songId, it.addedAt) },
            playlists = dao.allPlaylists().map { p ->
                BackupPlaylist(
                    p.id, p.name, p.createdAt, dao.playlistRows(p.id).map { it.songId },
                    p.source, p.remoteId, portableArtwork(p.thumbnailUrl, null), p.author,
                )
            },
            history = dao.allHistory().map { BackupPlay(it.songId, it.playedAt) },
            pins = dao.allPins().map { BackupItem(it.key, cleanJson(it.json), it.pinnedAt) },
            saved = dao.allSaved().map { BackupItem(it.key, cleanJson(it.json), it.addedAt) },
            taste = cache.page(TASTE_FEEDBACK_KEY)?.let { runCatching { json.decodeFromString(TasteFeedback.serializer(), it.json) }.getOrNull() },
            themes = themes.exportThemes(),
        )
        val plain = json.encodeToString(BackupData.serializer(), data).toByteArray()
        if (password.isNullOrEmpty()) plain else BackupCrypto.encrypt(plain, password)
    }

    override suspend fun import(bytes: ByteArray, password: String?): Unit = withContext(Dispatchers.IO) {
        val data = read(bytes, password)
        validate(data)
        servers.awaitLoaded()
        val owners = servers.artworkOwners()
        val current = settings.settings.first()
        database.withTransaction {
            restoreLibrary(data, owners)
            data.pins.forEach { dao.addPin(PinEntity(it.key, ArtworkRef.sanitizeText(it.json, owners), it.at)) }
            if (data.saved.isNotEmpty()) dao.addSavedAll(data.saved.map { SavedItemEntity(it.key, ArtworkRef.sanitizeText(it.json, owners), it.at) })
            data.taste?.let { restored ->
                // Versión por encima de la actual: el repositorio de gustos la acepta al recargar.
                val version = maxOf(restored.version, storedTasteVersion()) + 1
                cache.putPage(PageCacheEntity(TASTE_FEEDBACK_KEY, json.encodeToString(TasteFeedback.serializer(), restored.copy(version = version)), System.currentTimeMillis()))
            }
        }
        settings.update { data.settings.keepingDeviceData(current) }
        if (data.themes.isNotEmpty()) themes.importThemes(data.themes)
        if (data.taste != null) taste.reload()
    }

    private fun read(bytes: ByteArray, password: String?): BackupData {
        val plain = if (BackupCrypto.isEncrypted(bytes)) {
            require(!password.isNullOrEmpty()) { "El backup está cifrado: escribe la contraseña" }
            BackupCrypto.decrypt(bytes, password)
        } else {
            bytes
        }
        return try {
            json.decodeFromString(BackupData.serializer(), plain.decodeToString())
        } catch (e: Exception) {
            throw IllegalArgumentException("El archivo no es un backup de Ondara", e)
        }
    }

    /** Todo lo que puede fallar al restaurar se comprueba aquí, antes de escribir nada. O(n). */
    private fun validate(data: BackupData) {
        require(data.version in 1..VERSION) { "Este backup es de una versión más nueva de Ondara: actualiza la app" }
        require(data.songs.all { it.id.isNotBlank() }) { "El backup tiene canciones sin id" }
        require(data.playlists.all { it.id.isNotBlank() && it.name.isNotBlank() }) { "El backup tiene playlists sin id o sin nombre" }
        require((data.favorites.map { it.songId } + data.history.map { it.songId } + data.playlists.flatMap { it.songIds }).all(String::isNotBlank)) {
            "El backup tiene referencias a canciones vacías"
        }
        (data.pins + data.saved).forEach { item ->
            require(item.key.isNotBlank()) { "El backup tiene elementos guardados sin clave" }
            try {
                json.parseToJsonElement(item.json)
            } catch (e: Exception) {
                throw IllegalArgumentException("El backup tiene un elemento guardado dañado", e)
            }
        }
        themes.check(data.themes)
    }

    private suspend fun restoreLibrary(data: BackupData, owners: Map<String, String>) {
        val songs = data.songs.map { song ->
            val artwork = portableArtwork(song.thumbnailUrl, providerOf(song.id), owners)
            // Sin portada portátil (p. ej. la de una descarga en otro teléfono) se conserva la que ya hubiera aquí.
            song.copy(thumbnailUrl = artwork ?: dao.song(song.id)?.thumbnailUrl)
        }
        dao.upsertSongs(songs.map { it.toEntity() })
        data.favorites.forEach { dao.addFavorite(FavoriteEntity(it.songId, it.addedAt)) }
        val existing = dao.allPlaylists().associateBy { it.id }
        data.playlists.forEach { p ->
            val here = existing[p.id]
            dao.upsertPlaylist(
                PlaylistEntity(
                    p.id, p.name, p.createdAt,
                    // Si la playlist ya existe, manda su origen: así no se rompe su sincronización con YouTube o Spotify.
                    source = here?.source ?: p.source,
                    remoteId = if (here != null) here.remoteId else p.remoteId,
                    thumbnailUrl = portableArtwork(p.thumbnailUrl, null, owners) ?: here?.thumbnailUrl,
                    author = p.author ?: here?.author,
                ),
            )
            dao.replacePlaylistSongs(p.id, p.songIds)
        }
        dao.clearHistory()
        dao.addHistoryAll(data.history.map { HistoryEntity(songId = it.songId, playedAt = it.playedAt) })
    }

    private suspend fun storedTasteVersion(): Long =
        cache.page(TASTE_FEEDBACK_KEY)?.let { runCatching { json.decodeFromString(TasteFeedback.serializer(), it.json).version }.getOrNull() } ?: 0

    private suspend fun portable(songs: List<Song>): List<Song> {
        servers.awaitLoaded()
        val owners = servers.artworkOwners()
        return songs.map { song ->
            val clean = portableArtwork(song.thumbnailUrl, providerOf(song.id), owners)
            if (clean == song.thumbnailUrl) song else song.copy(thumbnailUrl = clean)
        }
    }

    private fun cleanJson(text: String) = ArtworkRef.sanitizeText(text, servers.artworkOwners())

    /** Portada que sirve en otro teléfono: sin credenciales y nunca un archivo local de este. O(l). */
    private fun portableArtwork(url: String?, provider: String?, owners: Map<String, String> = servers.artworkOwners()): String? {
        if (url == null || url.startsWith("file:", ignoreCase = true) || url.startsWith("content:", ignoreCase = true) || url.startsWith("/")) return null
        return ArtworkRef.sanitize(url, owners, provider)
    }

    private companion object {
        const val VERSION = 2
    }
}

/** Ajustes sin lo que solo vale en este teléfono: cookie de sesión, ruta de la foto y mediciones de rendimiento. */
internal fun UserSettings.withoutDeviceData(): UserSettings = keepingDeviceData(UserSettings())

/** Ajustes restaurados conservando los datos propios de este teléfono ([device]). */
internal fun UserSettings.keepingDeviceData(device: UserSettings): UserSettings = copy(
    youtubeCookie = device.youtubeCookie,
    avatarPath = device.avatarPath,
    avatarRevision = device.avatarRevision,
    perfLastTier = device.perfLastTier,
    perfLastJankPercent = device.perfLastJankPercent,
    blurProbeJankPercent = device.blurProbeJankPercent,
)
