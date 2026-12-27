package app.ondara.core.domain.provider

import app.ondara.core.model.Album
import app.ondara.core.model.Artist
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import kotlinx.coroutines.flow.StateFlow

/**
 * Arquitectura de proveedores de música (v6), inspirada en las extensiones de Echo Music (GPL-3.0) pero con API
 * propia. Cada fuente —archivos del dispositivo, YouTube Music, un servidor OpenSubsonic/Jellyfin, una extensión
 * de terceros— implementa [MusicProvider] y se registra en [ProviderRegistry].
 *
 * Los ids de canción de un proveedor van prefijados con `"<providerId>:"` (p. ej. `local:`, `subsonic:3f…:`) para
 * que la cola, la caché y Room distingan el origen sin columnas extra. YouTube Music conserva ids sin prefijo
 * (compatibilidad con todo lo guardado en v1–v5).
 *
 * Reglas:
 * - Solo se reproduce contenido con acceso autorizado (archivos del usuario, servidores propios, APIs con
 *   credenciales del usuario). Ningún adaptador elude DRM ni usa endpoints privados de catálogos de pago.
 * - [StreamCandidate.quality] describe lo que el servidor **declara**; la insignia final sale del `Format` real
 *   que decodifica Media3, nunca solo de lo declarado.
 */
interface MusicProvider {
    val id: String
    val displayName: String
    val capabilities: ProviderCapabilities

    /** `true` si el proveedor está configurado y su última prueba de conexión fue bien. */
    val ready: StateFlow<Boolean>

    suspend fun search(query: String, limit: Int = 30): ProviderSearchResult

    suspend fun album(albumId: String): Pair<Album, List<Song>>

    suspend fun artistAlbums(artistId: String): List<Album>

    suspend fun playlists(): List<Playlist>

    suspend fun playlistSongs(playlistId: String): List<Song>

    /** Versiones/calidades disponibles de una canción (p. ej. FLAC original y transcodificado a Opus). */
    suspend fun streamCandidates(songId: String): List<StreamCandidate>

    /** Prueba la conexión con la configuración actual. */
    suspend fun testConnection(): Result<String>

    /**
     * URL descargable de la portada [coverId] de una [app.ondara.core.model.ArtworkRef]. Puede llevar credenciales: se
     * usa solo para descargar y nunca se guarda. `null` si el proveedor no firma portadas.
     */
    fun artworkUrl(coverId: String): String? = null
}

/**
 * El servidor (`http://`) no admite token y solo aceptaría la contraseña tal cual, sin cifrar. No se envía hasta que el
 * usuario lo confirme ([app.ondara.core.model.ServerConfig.plainPasswordOverHttp]).
 */
class PlainPasswordOverHttpException(message: String) : Exception(message)

/** Qué sabe hacer un proveedor. */
data class ProviderCapabilities(
    val search: Boolean = true,
    val albums: Boolean = true,
    val artists: Boolean = true,
    val playlists: Boolean = true,
    /** Puede entregar el archivo original sin transcodificar. */
    val originalFiles: Boolean = false,
    /** Códecs que puede entregar ("FLAC", "ALAC", "Opus"…). */
    val codecs: Set<String> = emptySet(),
    /** Máximos declarados (o `null` si no los publica). */
    val maxBitDepth: Int? = null,
    val maxSampleRateHz: Int? = null,
    /** Permite guardar en la caché de Media3 (algunos proveedores lo prohíben). */
    val cacheAllowed: Boolean = true,
)

data class ProviderSearchResult(
    val songs: List<Song> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
)

/** Preferencia del usuario para streaming (Ajustes > Audio > Calidad de streaming). */
enum class StreamingTier {
    /** FLAC/ALAC original cuando exista. */
    LOSSLESS,

    /** La mejor pista con pérdida (≈ 256–320 kbps). */
    HIGH,

    /** ≈ 128–160 kbps. */
    MEDIUM,

    /** Ahorro de datos, ≈ 64 kbps. */
    LOW,
}

/** Ajuste de calidad de Ondara → nivel de proveedor. O(1). */
fun app.ondara.core.model.AudioQuality.toStreamingTier(): StreamingTier = when (this) {
    app.ondara.core.model.AudioQuality.LOSSLESS -> StreamingTier.LOSSLESS
    app.ondara.core.model.AudioQuality.HIGH -> StreamingTier.HIGH
    app.ondara.core.model.AudioQuality.ALTA, app.ondara.core.model.AudioQuality.NORMAL -> StreamingTier.MEDIUM
    app.ondara.core.model.AudioQuality.LOW -> StreamingTier.LOW
}

/**
 * Una forma concreta de obtener el audio. [url] puede ser `http(s)` o `content://`. [headers] lleva la
 * autenticación cuando el servidor no la admite en la URL. [quality] es lo **declarado** por el servidor.
 */
data class StreamCandidate(
    val tier: StreamingTier,
    val url: String,
    val quality: AudioQualityInfo,
    val headers: Map<String, String> = emptyMap(),
    /** Clave estable para la caché de Media3 (`null` = no cachear). */
    val cacheKey: String? = null,
    /** El servidor transcodifica al vuelo (la duración/seek pueden ser aproximados). */
    val transcoded: Boolean = false,
)

/**
 * Elige la versión a reproducir según [wanted] (O(c)): la del nivel pedido si existe; si no, la mejor de
 * calidad **inferior** (nunca gasta más datos de lo pedido) y, si tampoco, la más cercana por encima.
 * Devuelve también el nivel efectivo para informar al usuario ("Pediste Lossless, suena High").
 */
fun pickCandidate(candidates: List<StreamCandidate>, wanted: StreamingTier): StreamCandidate? =
    candidates.firstOrNull { it.tier == wanted }
        ?: candidates.filter { it.tier.ordinal > wanted.ordinal }.minByOrNull { it.tier.ordinal }
        ?: candidates.filter { it.tier.ordinal < wanted.ordinal }.maxByOrNull { it.tier.ordinal }

/** Registro de proveedores activos. Lo implementa `:core:data`. */
interface ProviderRegistry {
    val providers: StateFlow<List<MusicProvider>>

    /** El proveedor dueño de un id de canción prefijado, o `null` (YouTube Music). O(p). */
    fun forSongId(songId: String): MusicProvider? = providers.value.firstOrNull { songId.startsWith(it.id + ":") }
}

/**
 * Servidores personales y extensiones configurados (Ajustes > Servidores y extensiones). Las credenciales se
 * guardan cifradas (Android Keystore) y nunca salen en [servers].
 */
interface ServerRepository {
    val servers: StateFlow<List<app.ondara.core.model.ServerConfig>>

    /** Proveedores construidos a partir de los servidores activos. */
    val providers: StateFlow<List<MusicProvider>>

    /**
     * Guarda [config] (y [secret] si no es `null`) **después** de probar la conexión; devuelve la descripción del
     * servidor o el error legible. Si la prueba falla no se guarda nada.
     */
    suspend fun save(config: app.ondara.core.model.ServerConfig, secret: String?): Result<String>

    suspend fun remove(id: String)

    suspend fun setEnabled(id: String, enabled: Boolean)

    suspend fun test(id: String): Result<String>

    /** Espera a que se hayan leído los servidores guardados y construido sus proveedores. */
    suspend fun awaitLoaded() = Unit

    /** URL firmada para descargar la portada de una referencia `ondara-cover://`, o `null` si su servidor ya no está. O(p). */
    fun artworkUrl(ref: String): String? {
        val (provider, coverId) = app.ondara.core.model.ArtworkRef.parse(ref) ?: return null
        return providers.value.firstOrNull { it.id == provider }?.artworkUrl(coverId)
    }

    /** URL base de cada servidor → id de su proveedor, para limpiar portadas guardadas por versiones anteriores. O(s). */
    fun artworkOwners(): Map<String, String> = servers.value.associate { it.baseUrl.trim().trimEnd('/') to it.providerId }
}
