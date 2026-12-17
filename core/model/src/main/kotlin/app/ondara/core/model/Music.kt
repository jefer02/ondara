package app.ondara.core.model

import kotlinx.serialization.Serializable

/** Referencia ligera a un artista (el nombre siempre existe; el id puede faltar en resultados de YouTube). */
@Serializable
data class ArtistRef(val id: String?, val name: String)

@Serializable
data class AlbumRef(val id: String, val title: String)

/** Texto para compartir una playlist local o virtual. O(n) en las canciones. */
fun playlistShareText(title: String, songs: List<Song>): String =
    songs.joinToString(separator = "\n", prefix = "$title\n") { "${it.title} · ${it.artistLine}" }

@Serializable
enum class MusicVideoType { SONG, OFFICIAL_VIDEO, USER_VIDEO, PODCAST, UNKNOWN }

/** Una pista reproducible. [id] es un `videoId` de YouTube o una URI de documento codificada con prefijo local. */
@Serializable
data class Song(
    val id: String,
    val title: String,
    val artists: List<ArtistRef> = emptyList(),
    val album: AlbumRef? = null,
    val durationSec: Int = 0,
    val thumbnailUrl: String? = null,
    val explicit: Boolean = false,
    val videoType: MusicVideoType = MusicVideoType.UNKNOWN,
    val hasLocalLyrics: Boolean = false,
) {
    val artistLine: String get() = artists.joinToString(", ") { it.name }
    val isLocal: Boolean get() = id.startsWith(LOCAL_PREFIX)
    val canShowLyrics: Boolean get() = !isLocal || hasLocalLyrics

    companion object {
        const val LOCAL_PREFIX = "local:"
    }
}

@Serializable
data class Album(
    val id: String,
    val title: String,
    val artists: List<ArtistRef> = emptyList(),
    val year: Int? = null,
    val thumbnailUrl: String? = null,
    val playlistId: String? = null,
    val explicit: Boolean = false,
)

@Serializable
data class Artist(
    val id: String,
    val name: String,
    val thumbnailUrl: String? = null,
    val subscribers: String? = null,
)

@Serializable
data class Playlist(
    val id: String,
    val title: String,
    val author: String? = null,
    val songCount: Int? = null,
    val thumbnailUrl: String? = null,
    /** `true` si la playlist vive en la base de datos local (creada o importada por el usuario). */
    val isLocal: Boolean = false,
    /** De dónde viene: creada en Ondara o traída de una cuenta conectada. */
    val source: PlaylistSource = PlaylistSource.ONDARA,
    val artworkUrls: List<String> = emptyList(),
)

enum class PlaylistSource { ONDARA, YOUTUBE, SPOTIFY }

/** Cualquier cosa que puede aparecer en una estantería o en la búsqueda. */
@Serializable
sealed interface MusicItem {
    val key: String

    @Serializable
    data class SongItem(val song: Song) : MusicItem {
        override val key get() = "s:" + song.id
    }

    @Serializable
    data class AlbumItem(val album: Album) : MusicItem {
        override val key get() = "a:" + album.id
    }

    @Serializable
    data class ArtistItem(val artist: Artist) : MusicItem {
        override val key get() = "r:" + artist.id
    }

    @Serializable
    data class PlaylistItem(val playlist: Playlist) : MusicItem {
        override val key get() = "p:" + playlist.id
    }
}

/** Fila horizontal del inicio ("Quick picks", "Charts"…). */
@Serializable
data class HomeShelf(val title: String, val subtitle: String? = null, val items: List<MusicItem>)

@Serializable
data class MoodCategory(val title: String, val browseId: String, val params: String?, val color: Long)

@Serializable
data class HomeFeed(val shelves: List<HomeShelf>, val moods: List<MoodCategory> = emptyList())

@Serializable
data class AlbumPage(val album: Album, val songs: List<Song>, val description: String? = null, val otherVersions: List<Album> = emptyList())

@Serializable
data class ArtistPage(
    val artist: Artist,
    val description: String? = null,
    val topSongs: List<Song> = emptyList(),
    val shelves: List<HomeShelf> = emptyList(),
    /** Playlist de radio del artista, si YouTube la expone. */
    val radioPlaylistId: String? = null,
)

@Serializable
data class PlaylistPage(val playlist: Playlist, val songs: List<Song>, val continuation: String? = null)

/** `VIDEOS` (v8) va al final para no alterar el orden de los anteriores. */
enum class SearchFilter { ALL, SONGS, ALBUMS, ARTISTS, PLAYLISTS, VIDEOS }

data class SearchPage(val items: List<MusicItem>, val continuation: String?, val correction: SearchCorrection? = null)

/**
 * "Mostrando resultados para [corrected]" de YouTube Music. [originalParams] son los parámetros que el servidor
 * da para "Buscar en su lugar [original]" sin corrección.
 */
data class SearchCorrection(val corrected: String, val original: String, val originalParams: String?)

/** Sugerencias mientras se escribe: texto y entidades (canciones, artistas, álbumes) del endpoint de sugerencias. */
data class LiveSuggestions(val queries: List<String> = emptyList(), val items: List<MusicItem> = emptyList())
