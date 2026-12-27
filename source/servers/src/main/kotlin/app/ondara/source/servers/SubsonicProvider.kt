package app.ondara.source.servers

import app.ondara.core.model.ServerConfig

import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ProviderCapabilities
import app.ondara.core.domain.provider.ProviderSearchResult
import app.ondara.core.domain.provider.StreamCandidate
import app.ondara.core.domain.provider.StreamingTier
import app.ondara.core.model.Album
import app.ondara.core.model.AlbumRef
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistRef
import app.ondara.core.domain.provider.PlainPasswordOverHttpException
import app.ondara.core.model.ArtworkRef
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.network.array
import app.ondara.core.network.get
import app.ondara.core.network.int
import app.ondara.core.network.path
import app.ondara.core.network.string
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.URLBuilder
import io.ktor.http.isSuccess
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Proveedor Subsonic/OpenSubsonic (Navidrome, Gonic, Airsonic, Subsonic, Ampache…).
 *
 * Autenticación con token + sal (`t = md5(contraseña + sal)`, API ≥ 1.13), sin enviar la contraseña. Si el
 * servidor responde con error 41 ("token no admitido", p. ej. con LDAP), se reintenta una vez con `p=enc:<hex>`
 * y se recuerda el método. Cada petición genera una sal nueva.
 *
 * Calidades: **Lossless** = `format=raw` (el archivo original, sin transcodificar) solo si el códec original es
 * sin pérdida; High/Medium/Low = transcodificación del servidor a Opus 256/160/64 kbps (si el servidor no tiene
 * transcodificador configurado, entrega el original igualmente: lo que suena se lee del `Format` real).
 */
class SubsonicProvider(
    private val config: ServerConfig,
    private val secret: () -> String?,
    private val http: HttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
    private val random: SecureRandom = SecureRandom(),
) : MusicProvider {
    override val id: String = config.providerId
    override val displayName: String = config.name
    override val capabilities = ProviderCapabilities(
        originalFiles = true,
        codecs = setOf("FLAC", "ALAC", "WAV", "MP3", "AAC", "Opus", "Vorbis"),
    )
    private val _ready = MutableStateFlow(config.serverVersion != null)
    override val ready: StateFlow<Boolean> = _ready
    private val base = normalizeBaseUrl(config.baseUrl)

    @Volatile private var plainPassword = false

    /** `p=enc:` es la contraseña en hexadecimal: por HTTP solo viaja si el usuario lo aceptó. */
    private val passwordMayTravel = base.startsWith("https://", ignoreCase = true) || config.plainPasswordOverHttp

    override suspend fun testConnection(): Result<String> = runCatching {
        val response = call("ping")
        val version = response["version"].string ?: "?"
        val type = response["type"].string?.replaceFirstChar(Char::uppercase) ?: "Subsonic"
        "$type $version".also { _ready.value = true }
    }.onFailure { _ready.value = false }

    override suspend fun search(query: String, limit: Int): ProviderSearchResult {
        val r = call("search3", "query" to query, "songCount" to "$limit", "albumCount" to "20", "artistCount" to "10")["searchResult3"]
        return ProviderSearchResult(
            songs = r.path("song").array.map(::toSong),
            albums = r.path("album").array.map(::toAlbum),
            artists = r.path("artist").array.map { Artist(songId(it["id"].string.orEmpty()), it["name"].string.orEmpty(), coverUrl(it["coverArt"].string)) },
        )
    }

    override suspend fun album(albumId: String): Pair<Album, List<Song>> {
        val a = call("getAlbum", "id" to localId(albumId))["album"]
        return toAlbum(a) to a.path("song").array.map(::toSong)
    }

    override suspend fun artistAlbums(artistId: String): List<Album> =
        call("getArtist", "id" to localId(artistId))["artist"].path("album").array.map(::toAlbum)

    override suspend fun playlists(): List<Playlist> = call("getPlaylists")["playlists"].path("playlist").array.map {
        Playlist(id = songId(it["id"].string.orEmpty()), title = it["name"].string.orEmpty(), thumbnailUrl = coverUrl(it["coverArt"].string))
    }

    override suspend fun playlistSongs(playlistId: String): List<Song> =
        call("getPlaylist", "id" to localId(playlistId))["playlist"].path("entry").array.map(::toSong)

    /** Calidad declarada por el servidor para el original + transcodificaciones. O(1) peticiones. */
    override suspend fun streamCandidates(songId: String): List<StreamCandidate> {
        val item = call("getSong", "id" to localId(songId))["song"]
        val original = qualityOf(item)
        val id = localId(songId)
        val originalTier = if (original.lossless) StreamingTier.LOSSLESS else StreamingTier.HIGH
        val transcodes = listOf(StreamingTier.HIGH to 256, StreamingTier.MEDIUM to 160, StreamingTier.LOW to 64)
            .filter { (tier, _) -> tier != originalTier }
            .map { (tier, kbps) ->
                StreamCandidate(
                    tier = tier,
                    url = url("stream", "id" to id, "format" to "opus", "maxBitRate" to "$kbps"),
                    quality = AudioQualityInfo("Opus", kbps * 1000, 48_000, channels = original.channels, sourceName = config.name, providerId = this.id),
                    cacheKey = "${this.id}:$id@$tier",
                    transcoded = true,
                )
            }
        return listOf(
            StreamCandidate(originalTier, url("stream", "id" to id, "format" to "raw"), original, cacheKey = "${this.id}:$id@ORIGINAL"),
        ) + transcodes
    }

    private fun qualityOf(item: JsonElement?): AudioQualityInfo {
        val codec = codecName(item["suffix"].string ?: item["contentType"].string)
        return AudioQualityInfo(
            codec = codec,
            bitrate = (item["bitRate"].int ?: 0) * 1000,
            sampleRateHz = item["samplingRate"].int?.takeIf { it > 0 },
            lossless = codecIsLossless(codec),
            bitDepth = item["bitDepth"].int?.takeIf { it > 0 },
            channels = item["channelCount"].int?.takeIf { it > 0 },
            sourceName = config.name,
            providerId = id,
        )
    }

    private fun toSong(item: JsonElement?): Song = Song(
        id = songId(item["id"].string.orEmpty()),
        title = item["title"].string.orEmpty(),
        artists = listOfNotNull(item["artist"].string?.let { ArtistRef(item["artistId"].string?.let(::songId), it) }),
        album = item["albumId"].string?.let { AlbumRef(songId(it), item["album"].string.orEmpty()) },
        durationSec = item["duration"].int ?: 0,
        thumbnailUrl = coverUrl(item["coverArt"].string),
    )

    private fun toAlbum(item: JsonElement?): Album = Album(
        id = songId(item["id"].string.orEmpty()),
        title = item["name"].string ?: item["title"].string.orEmpty(),
        artists = listOfNotNull(item["artist"].string?.let { ArtistRef(item["artistId"].string?.let(::songId), it) }),
        year = item["year"].int,
        thumbnailUrl = coverUrl(item["coverArt"].string),
    )

    private fun songId(raw: String) = "$id:$raw"
    private fun localId(prefixed: String) = prefixed.removePrefix("$id:")

    /** Referencia estable: la URL firmada se calcula al descargar la imagen ([artworkUrl]) y nunca se guarda. */
    private fun coverUrl(coverArt: String?) = coverArt?.let { ArtworkRef.of(id, it) }

    override fun artworkUrl(coverId: String): String? =
        runCatching { url("getCoverArt", "id" to coverId, "size" to "600") }.getOrNull()

    /** URL firmada para `endpoint` (sal nueva en cada llamada). */
    internal fun url(endpoint: String, vararg params: Pair<String, String>): String {
        val password = secret() ?: throw ServerException("Falta la contraseña de ${config.name}")
        val builder = URLBuilder("$base/rest/$endpoint.view")
        builder.parameters.append("u", config.username)
        if (plainPassword) {
            if (!passwordMayTravel) throw PlainPasswordOverHttpException(PLAIN_OVER_HTTP)
            builder.parameters.append("p", "enc:" + password.toByteArray().joinToString("") { "%02x".format(it) })
        } else {
            val salt = ByteArray(SALT_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }
            builder.parameters.append("t", md5Hex(password + salt))
            builder.parameters.append("s", salt)
        }
        builder.parameters.append("v", API_VERSION)
        builder.parameters.append("c", CLIENT)
        builder.parameters.append("f", "json")
        params.forEach { (k, v) -> builder.parameters.append(k, v) }
        return builder.buildString()
    }

    /** Ejecuta y devuelve `subsonic-response`; errores del protocolo → [ServerException] legible. */
    private suspend fun call(endpoint: String, vararg params: Pair<String, String>): JsonObject {
        val first = request(endpoint, *params)
        if (first.second == ERROR_TOKEN_UNSUPPORTED && !plainPassword) {
            // Sin cifrar, la contraseña tal cual viajaría a la vista de la red: solo con el segundo aviso aceptado.
            if (!passwordMayTravel) throw PlainPasswordOverHttpException(PLAIN_OVER_HTTP)
            plainPassword = true
            return request(endpoint, *params).first ?: throw ServerException(errorText(ERROR_TOKEN_UNSUPPORTED, null))
        }
        return first.first ?: throw ServerException(errorText(first.second, first.third))
    }

    private suspend fun request(endpoint: String, vararg params: Pair<String, String>): Triple<JsonObject?, Int?, String?> {
        // La firma va fuera del try: sus errores (falta la contraseña, contraseña sin cifrar) llegan tal cual.
        val target = url(endpoint, *params)
        val response = try {
            http.get(target)
        } catch (e: Exception) {
            throw ServerException("No se pudo conectar con ${config.name}: ${e.message ?: e.javaClass.simpleName}", e)
        }
        if (!response.status.isSuccess()) throw ServerException("${config.name} respondió HTTP ${response.status.value}")
        val body = subsonicBody(response.bodyAsText())
            ?: throw ServerException("La respuesta de ${config.name} no es de un servidor Subsonic")
        return if (body["status"].string == "ok") Triple(body, null, null) else Triple(null, body.path("error", "code").int, body.path("error", "message").string)
    }

    private fun subsonicBody(text: String): JsonObject? =
        runCatching { json.parseToJsonElement(text) }.getOrNull()?.path("subsonic-response") as? JsonObject

    companion object {
        const val API_VERSION = "1.16.1"
        const val CLIENT = "Ondara"
        private const val SALT_BYTES = 8
        private const val ERROR_TOKEN_UNSUPPORTED = 41
        private const val PLAIN_OVER_HTTP = "Este servidor no admite el inicio de sesión con token: pide la contraseña tal cual, " +
            "y la conexión no está cifrada."

        fun md5Hex(text: String): String = MessageDigest.getInstance("MD5").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

        /** Mensajes de error del protocolo Subsonic en español. */
        fun errorText(code: Int?, message: String?): String = when (code) {
            40 -> "Usuario o contraseña incorrectos"
            41 -> "El servidor no admite autenticación por token"
            50 -> "Este usuario no tiene permiso"
            70 -> "No encontrado"
            20, 30 -> "Versión del protocolo incompatible"
            else -> message?.let { "Error del servidor: $it" } ?: "Error desconocido del servidor"
        }
    }
}
