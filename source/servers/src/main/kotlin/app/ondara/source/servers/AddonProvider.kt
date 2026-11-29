package app.ondara.source.servers

import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind

import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ProviderCapabilities
import app.ondara.core.domain.provider.ProviderSearchResult
import app.ondara.core.domain.provider.StreamCandidate
import app.ondara.core.domain.provider.StreamingTier
import app.ondara.core.model.Album
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.network.array
import app.ondara.core.network.get
import app.ondara.core.network.int
import app.ondara.core.network.string
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Extensión HTTP de terceros con el protocolo de addons (compatible con el formato de Echo Music, GPL-3.0; API
 * reimplementada, sin código copiado):
 *
 * - `GET {base}/manifest.json` → `{ "id", "name", "version" }`
 * - `GET {base}/search?q=…` → `{ "tracks": [{ "id", "title", "artist", "duration", "artworkURL" }] }`
 * - `GET {base}/stream?id=…&quality=LOSSLESS|HIGH|MEDIUM|LOW` → `{ "url", "format", "codec", "quality",
 *   "bitDepth", "sampleRate" }`
 *
 * **Seguridad**: una extensión es solo un servicio JSON; Ondara **no descarga ni ejecuta código** de terceros.
 * Se aceptan únicamente URLs `http(s)`, el JSON se limita a [MAX_BODY_CHARS] y la URL de audio devuelta también
 * debe ser `http(s)` (nunca `file://` ni `content://`). El secreto opcional viaja como `Authorization: Bearer`.
 * Ondara no incluye ni sugiere extensiones: el usuario es responsable de usar solo servicios a cuyo contenido
 * tenga derecho.
 */
class AddonProvider(
    private val config: ServerConfig,
    private val secret: () -> String?,
    private val http: HttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : MusicProvider {
    override val id: String = config.providerId
    override val displayName: String = config.name
    override val capabilities = ProviderCapabilities(albums = false, artists = false, playlists = false, cacheAllowed = false)
    private val _ready = MutableStateFlow(config.serverVersion != null)
    override val ready: StateFlow<Boolean> = _ready
    private val base = normalizeBaseUrl(config.baseUrl)

    override suspend fun testConnection(): Result<String> = runCatching {
        val manifest = get("/manifest.json")
        val name = manifest["name"].string ?: throw ServerException("La extensión no tiene manifest.json válido")
        "$name ${manifest["version"].string.orEmpty()}".trim().also { _ready.value = true }
    }.onFailure { _ready.value = false }

    override suspend fun search(query: String, limit: Int): ProviderSearchResult =
        ProviderSearchResult(songs = get("/search", "q" to query)["tracks"].array.take(limit).map { t ->
            Song(
                id = "$id:${t["id"].string.orEmpty()}",
                title = t["title"].string.orEmpty(),
                artists = listOfNotNull(t["artist"].string?.let { ArtistRef(null, it) }),
                durationSec = t["duration"].int ?: 0,
                thumbnailUrl = (t["artworkURL"].string ?: t["albumArtworkURL"].string)?.takeIf(::isHttp),
            )
        })

    override suspend fun album(albumId: String): Pair<Album, List<Song>> = throw ServerException("La extensión no ofrece álbumes")
    override suspend fun artistAlbums(artistId: String): List<Album> = emptyList()
    override suspend fun playlists(): List<Playlist> = emptyList()
    override suspend fun playlistSongs(playlistId: String): List<Song> = emptyList()

    /** Una petición por calidad pedida, en orden de mejor a peor; las que fallan se omiten. O(4). */
    override suspend fun streamCandidates(songId: String): List<StreamCandidate> = StreamingTier.entries.mapNotNull { tier ->
        runCatching {
            val r = get("/stream", "id" to songId.removePrefix("$id:"), "quality" to tier.name)
            val url = r["url"].string?.takeIf(::isHttp) ?: return@runCatching null
            val codec = codecName(r["codec"].string ?: r["format"].string)
            val declared = r["quality"].string.orEmpty()
            val quality = AudioQualityInfo(
                codec = codec,
                bitrate = r["bitrate"].int ?: 0,
                sampleRateHz = r["sampleRate"].int ?: parseKhz(declared),
                lossless = codecIsLossless(codec),
                bitDepth = r["bitDepth"].int ?: parseBits(declared),
                sourceName = config.name,
                providerId = id,
            )
            StreamCandidate(if (quality.lossless) StreamingTier.LOSSLESS else tier, url, quality, cacheKey = null)
        }.getOrNull()
    }.distinctBy { it.url }

    private suspend fun get(path: String, vararg params: Pair<String, String>): JsonElement {
        val url = URLBuilder(base + path).apply { params.forEach { (k, v) -> parameters.append(k, v) } }.buildString()
        val response = try {
            http.get(url) { secret()?.takeIf(String::isNotBlank)?.let { header("Authorization", "Bearer $it") } }
        } catch (e: Exception) {
            throw ServerException("No se pudo conectar con ${config.name}: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (!response.status.isSuccess()) throw ServerException("${config.name} respondió HTTP ${response.status.value}")
        val text = response.bodyAsText()
        if (text.length > MAX_BODY_CHARS) throw ServerException("La respuesta de ${config.name} es demasiado grande")
        return runCatching { json.parseToJsonElement(text) }.getOrElse { throw ServerException("La respuesta de ${config.name} no es JSON", it) }
    }

    companion object {
        const val MAX_BODY_CHARS = 2_000_000

        fun isHttp(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

        /** "24bit/96kHz" → 24. O(l). */
        fun parseBits(text: String): Int? = Regex("""(\d{2})\s*-?\s*bit""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)?.toIntOrNull()

        /** "24bit/96kHz" → 96000; "44.1 kHz" → 44100. O(l). */
        fun parseKhz(text: String): Int? = Regex("""(\d{2,3}(?:[.,]\d)?)\s*kHz""", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.replace(',', '.')?.toDoubleOrNull()?.let { (it * 1000).toInt() }
    }
}
