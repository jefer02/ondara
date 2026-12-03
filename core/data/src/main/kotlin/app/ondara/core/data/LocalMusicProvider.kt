package app.ondara.core.data

import app.ondara.core.database.LocalTrack
import app.ondara.core.database.LocalTrackDao
import app.ondara.core.domain.SearchQuery
import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ProviderCapabilities
import app.ondara.core.domain.provider.ProviderRegistry
import app.ondara.core.domain.provider.ProviderSearchResult
import app.ondara.core.domain.provider.StreamCandidate
import app.ondara.core.domain.provider.StreamingTier
import app.ondara.core.model.orderedProviders
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import app.ondara.core.model.Album
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.isLosslessCodec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

internal fun LocalTrack.quality(): AudioQualityInfo = AudioQualityInfo(
    codec = codec.orEmpty(), bitrate = bitrate ?: 0, sampleRateHz = frequency, channels = channels,
    bitDepth = bits, lossless = isLosslessCodec(codec.orEmpty()), sourceName = "En este dispositivo", providerId = "local",
)

@Singleton
class LocalMusicProvider @Inject constructor(private val dao: LocalTrackDao) : MusicProvider {
    override val id = "local"
    override val displayName = "En este dispositivo"
    override val capabilities = ProviderCapabilities(playlists = false, originalFiles = true, cacheAllowed = false)
    override val ready: StateFlow<Boolean> = MutableStateFlow(true)

    /** Filtra por título, artista y álbum. O(n) sobre el texto de las pistas. */
    override suspend fun search(query: String, limit: Int) = withContext(Dispatchers.Default) {
        val key = SearchQuery.normalize(query)
        ProviderSearchResult(songs = dao.playableTracks().first().asSequence().filter {
            key in SearchQuery.normalize("${it.title} ${it.artist.orEmpty()} ${it.album.orEmpty()}")
        }.take(limit.coerceAtLeast(0)).map(LocalTrack::song).toList())
    }

    override suspend fun album(albumId: String): Pair<Album, List<Song>> {
        val songs = dao.playableTracks().first().filter { it.song().album?.id == albumId }
            .sortedWith(compareBy(LocalTrack::disc, LocalTrack::track)).map(LocalTrack::song)
        val first = songs.firstOrNull() ?: throw NoSuchElementException("Álbum desconocido")
        return Album(albumId, first.album!!.title, first.artists, thumbnailUrl = first.thumbnailUrl) to songs
    }

    override suspend fun artistAlbums(artistId: String): List<Album> = dao.playableTracks().first()
        .filter { "local:artist:${it.artist}" == artistId || "local:artist:${it.albumArtist}" == artistId }.map(LocalTrack::song)
        .mapNotNull { song -> song.album?.let { Album(it.id, it.title, song.artists, thumbnailUrl = song.thumbnailUrl) } }
        .distinctBy(Album::id)

    override suspend fun playlists() = emptyList<Playlist>()
    override suspend fun playlistSongs(playlistId: String) = emptyList<Song>()
    override suspend fun streamCandidates(songId: String) = listOfNotNull(dao.get(songId)?.let {
        val quality = it.quality()
        StreamCandidate(if (quality.lossless) StreamingTier.LOSSLESS else StreamingTier.HIGH, it.uri, quality)
    })
    override suspend fun testConnection() = Result.success(displayName)
}

/** Todas las fuentes activas: archivos del dispositivo primero y después servidores/extensiones. O(s) al cambiar. */
@Singleton
class ProviderRegistryImpl @Inject constructor(
    local: LocalMusicProvider,
    servers: app.ondara.core.domain.provider.ServerRepository,
    settings: app.ondara.core.domain.SettingsRepository,
    @ApplicationScope scope: kotlinx.coroutines.CoroutineScope,
) : ProviderRegistry {
    override val providers: StateFlow<List<MusicProvider>> = servers.providers
        .combine(settings.settings.map { it.audioProviderOrder }.distinctUntilChanged()) { servers, order ->
            val all = (listOf<MusicProvider>(local) + servers).associateBy { it.id }
            (order + all.keys).distinct().mapNotNull(all::get)
        }
        .stateIn(scope, SharingStarted.Eagerly, listOf(local))
}
