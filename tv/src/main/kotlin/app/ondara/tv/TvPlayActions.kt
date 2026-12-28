package app.ondara.tv

import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.Resource
import app.ondara.core.domain.playSelectedSong
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

/**
 * Reproducir desde una tarjeta: una canción inicia la cola extensible de siempre (`playSelectedSong`); un álbum, una
 * playlist o un artista cargan sus canciones y las reproducen. `PendingPlayback` descarta una carga anterior si se
 * pulsa otra tarjeta antes de que termine. La TV reproduce directamente desde internet con el mismo reproductor.
 */
class TvPlayActions @Inject constructor(
    private val catalog: CatalogRepository,
    private val player: PlayerController,
) {
    /** `false` si no se pudo cargar nada que reproducir (se muestra un aviso). */
    suspend fun play(item: MusicItem): Boolean {
        if (item is MusicItem.SongItem) {
            player.playSelectedSong(item.song)
            return true
        }
        val songs = player.pendingPlayback.load { songsOf(item) }
        if (songs.isEmpty()) return false
        player.play(songs)
        return true
    }

    private suspend fun songsOf(item: MusicItem): List<Song> = when (item) {
        is MusicItem.SongItem -> listOf(item.song)
        is MusicItem.AlbumItem -> settled(catalog.album(item.album.id))?.songs.orEmpty()
        is MusicItem.PlaylistItem -> settled(catalog.playlist(item.playlist.id))?.songs.orEmpty()
        is MusicItem.ArtistItem -> settled(catalog.artist(item.artist.id))?.topSongs.orEmpty()
    }

    /** Primer resultado definitivo (lo guardado sirve si la red falla). */
    private suspend fun <T> settled(flow: Flow<Resource<T>>): T? = when (val r = flow.first { it !is Resource.Loading }) {
        is Resource.Success -> r.data
        is Resource.Error -> r.cached
        Resource.Loading -> null
    }
}
