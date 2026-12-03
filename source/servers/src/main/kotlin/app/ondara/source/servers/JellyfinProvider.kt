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
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.network.array
import app.ondara.core.network.get
import app.ondara.core.network.int
import app.ondara.core.network.long
import app.ondara.core.network.string
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Proveedor Jellyfin. Inicia sesión con `/Users/AuthenticateByName` (usuario + contraseña) y guarda el
 * `AccessToken` en memoria; si el usuario pega un **token de API** en lugar de contraseña (prefijo `token:`), se
 * usa directamente sin iniciar sesión.
 *
 * Calidades: **Lossless** = `/Audio/{id}/stream?static=true` (archivo original, sin transcodificar) si el códec
 * original es sin pérdida; High/Medium/Low = `/Audio/{id}/universal` con Opus a 256/160/64 kbps.
 */
class JellyfinProvider(
    private val config: ServerConfig,
    private val secret: () -> String?,
    private val http: HttpClient,
    private val deviceId: String,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
) : MusicProvider {
    override val id: String = config.providerId
    override val displayName: String = config.name
    override val capabilities = ProviderCapabilities(originalFiles = true, codecs = setOf("FLAC", "ALAC", "WAV", "MP3", "AAC", "Opus", "Vorbis"))
    private val _ready = MutableStateFlow(config.serverVersion != null)
    override val ready: StateFlow<Boolean> = _ready
    private val base = normalizeBaseUrl(config.baseUrl)
    private val sessionLock = Mutex()

    @Volatile private var session: Pair<String, String>? = null // token, userId

    private val authorization: String
        get() = "MediaBrowser Client=\"Ondara\", Device=\"Android\", DeviceId=\"$deviceId\", Version=\"1\"" +
            (session?.first?.let { ", Token=\"$it\"" } ?: "")

    override suspend fun testConnection(): Result<String> = runCatching {
        session = null
        val (_, userId) = session()
        val info = getJson("/System/Info/Public")
        "Jellyfin ${info["Version"].string ?: "?"} · usuario ${userId.take(8)}".also { _ready.value = true }
    }.onFailure { _ready.value = false }

    override suspend fun search(query: String, limit: Int): ProviderSearchResult {
        val (_, user) = session()
        val items = getJson(
            "/Users/$user/Items", "searchTerm" to query, "IncludeItemTypes" to "Audio,MusicAlbum,MusicArtist",
            "Recursive" to "true", "Limit" to "${limit + 30}", "Fields" to "MediaSources",
        )["Items"].array
        return ProviderSearchResult(
            songs = items.filter { it["Type"].string == "Audio" }.take(limit).map(::toSong),
            albums = items.filter { it["Type"].string == "MusicAlbum" }.map(::toAlbum),
            artists = items.filter { it["Type"].string == "MusicArtist" }.map { Artist(prefixed(it["Id"].string.orEmpty()), it["Name"].string.orEmpty(), imageUrl(it)) },
        )
    }

    override suspend fun album(albumId: String): Pair<Album, List<Song>> {
        val (_, user) = session()
        val album = getJson("/Users/$user/Items/${raw(albumId)}")
        val songs = getJson("/Users/$user/Items", "ParentId" to raw(albumId), "IncludeItemTypes" to "Audio", "SortBy" to "ParentIndexNumber,IndexNumber")["Items"].array
        return toAlbum(album) to songs.map(::toSong)
    }

    override suspend fun artistAlbums(artistId: String): List<Album> {
        val (_, user) = session()
        return getJson("/Users/$user/Items", "ArtistIds" to raw(artistId), "IncludeItemTypes" to "MusicAlbum", "Recursive" to "true")["Items"].array.map(::toAlbum)
    }

    override suspend fun playlists(): List<Playlist> {
        val (_, user) = session()
        return getJson("/Users/$user/Items", "IncludeItemTypes" to "Playlist", "Recursive" to "true")["Items"].array.map {
            Playlist(id = prefixed(it["Id"].string.orEmpty()), title = it["Name"].string.orEmpty(), thumbnailUrl = imageUrl(it))
        }
    }

    override suspend fun playlistSongs(playlistId: String): List<Song> {
        val (_, user) = session()
        return getJson("/Playlists/${raw(playlistId)}/Items", "UserId" to user)["Items"].array.map(::toSong)
    }

    override suspend fun streamCandidates(songId: String): List<StreamCandidate> {
        val (token, user) = session()
        val item = getJson("/Users/$user/Items/${raw(songId)}", "Fields" to "MediaSources")
        val original = qualityOf(item)
        val itemId = raw(songId)
        val originalTier = if (original.lossless) StreamingTier.LOSSLESS else StreamingTier.HIGH
        val header = mapOf("Authorization" to authorization)
        val direct = StreamCandidate(originalTier, url("/Audio/$itemId/stream", "static" to "true", "api_key" to token), original, header, "$id:$itemId@ORIGINAL")
        val transcodes = listOf(StreamingTier.HIGH to 256, StreamingTier.MEDIUM to 160, StreamingTier.LOW to 64).filter { it.first != originalTier }.map { (tier, kbps) ->
            StreamCandidate(
                tier,
                url(
                    "/Audio/$itemId/universal", "UserId" to user, "DeviceId" to deviceId, "api_key" to token,
                    "Container" to "opus,ogg", "AudioCodec" to "opus", "TranscodingContainer" to "ogg", "TranscodingProtocol" to "http",
                    "MaxStreamingBitrate" to "${kbps * 1000}", "AudioBitRate" to "${kbps * 1000}",
                ),
                AudioQualityInfo("Opus", kbps * 1000, 48_000, channels = original.channels, sourceName = config.name, providerId = id),
                header, "$id:$itemId@$tier", transcoded = true,
            )
        }
        return listOf(direct) + transcodes
    }

    private fun qualityOf(item: JsonElement?): AudioQualityInfo {
        val source = item["MediaSources"][0]
        val stream = source["MediaStreams"].array.firstOrNull { it["Type"].string == "Audio" }
        val codec = codecName(stream["Codec"].string ?: source["Container"].string)
        return AudioQualityInfo(
            codec = codec,
            bitrate = stream["BitRate"].int ?: source["Bitrate"].int ?: 0,
            sampleRateHz = stream["SampleRate"].int?.takeIf { it > 0 },
            lossless = codecIsLossless(codec),
            bitDepth = stream["BitDepth"].int?.takeIf { it > 0 },
            channels = stream["Channels"].int?.takeIf { it > 0 },
            sourceName = config.name,
            providerId = id,
        )
    }

    private fun toSong(item: JsonElement?): Song = Song(
        id = prefixed(item["Id"].string.orEmpty()),
        title = item["Name"].string.orEmpty(),
        artists = item["ArtistItems"].array.map { ArtistRef(it["Id"].string?.let(::prefixed), it["Name"].string.orEmpty()) },
        album = item["AlbumId"].string?.let { AlbumRef(prefixed(it), item["Album"].string.orEmpty()) },
        durationSec = ((item["RunTimeTicks"].long ?: 0L) / TICKS_PER_SECOND).toInt(),
        thumbnailUrl = item["AlbumId"].string?.let { url("/Items/$it/Images/Primary", "maxHeight" to "600") } ?: imageUrl(item),
    )

    private fun toAlbum(item: JsonElement?): Album = Album(
        id = prefixed(item["Id"].string.orEmpty()),
        title = item["Name"].string.orEmpty(),
        artists = item["AlbumArtists"].array.map { ArtistRef(it["Id"].string?.let(::prefixed), it["Name"].string.orEmpty()) },
        year = item["ProductionYear"].int,
        thumbnailUrl = imageUrl(item),
    )

    private fun imageUrl(item: JsonElement?) = item["Id"].string?.takeIf { item["ImageTags"]["Primary"] != null }?.let { url("/Items/$it/Images/Primary", "maxHeight" to "600") }
    private fun prefixed(raw: String) = "$id:$raw"
    private fun raw(prefixed: String) = prefixed.removePrefix("$id:")

    private fun url(path: String, vararg params: Pair<String, String>): String =
        URLBuilder(base + path).apply { params.forEach { (k, v) -> parameters.append(k, v) } }.buildString()

    /** Token y usuario; inicia sesión una sola vez aunque lleguen varias llamadas a la vez. */
    private suspend fun session(): Pair<String, String> = session ?: sessionLock.withLock {
        session ?: login().also { session = it }
    }

    /** Clave de API: no hay login; se valida pidiendo el usuario dueño de la clave. */
    private suspend fun loginWithToken(token: String): Pair<String, String> {
        session = token to ""
        val me = getJson("/Users/Me")
        return token to (me["Id"].string ?: throw ServerException("El token de ${config.name} no es válido"))
    }

    private suspend fun login(): Pair<String, String> {
        val password = secret() ?: throw ServerException("Falta la contraseña de ${config.name}")
        if (password.startsWith(API_TOKEN_PREFIX)) return loginWithToken(password.removePrefix(API_TOKEN_PREFIX))
        val response = guard {
            http.post("$base/Users/AuthenticateByName") {
                header("Authorization", authorization)
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("Username", config.username); put("Pw", password) }.toString())
            }
        }
        if (response.status.value == HTTP_UNAUTHORIZED) throw ServerException("Usuario o contraseña incorrectos")
        val body = parse(response)
        val token = body["AccessToken"].string ?: throw ServerException("${config.name} no devolvió un token")
        return token to (body["User"]["Id"].string ?: throw ServerException("${config.name} no devolvió el usuario"))
    }

    private suspend fun getJson(path: String, vararg params: Pair<String, String>): JsonElement {
        val response = guard { http.get(url(path, *params)) { header("Authorization", authorization) } }
        if (response.status.value == HTTP_UNAUTHORIZED) {
            session = null
            throw ServerException("La sesión de ${config.name} caducó; vuelve a probar la conexión")
        }
        return parse(response)
    }

    private suspend fun parse(response: HttpResponse): JsonElement {
        if (!response.status.isSuccess()) throw ServerException("${config.name} respondió HTTP ${response.status.value}")
        return runCatching { json.parseToJsonElement(response.bodyAsText()) }.getOrElse { throw ServerException("La respuesta de ${config.name} no es de Jellyfin", it) }
    }

    private suspend fun guard(block: suspend () -> HttpResponse): HttpResponse = try {
        block()
    } catch (e: ServerException) {
        throw e
    } catch (e: Exception) {
        throw ServerException("No se pudo conectar con ${config.name}: ${e.message ?: e.javaClass.simpleName}", e)
    }

    companion object {
        const val API_TOKEN_PREFIX = "token:"
        private const val TICKS_PER_SECOND = 10_000_000L
        private const val HTTP_UNAUTHORIZED = 401
    }
}
