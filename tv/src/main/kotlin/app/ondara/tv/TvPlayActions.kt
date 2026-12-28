package app.ondara.tv

import android.os.SystemClock
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PersonalRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.Resource
import app.ondara.core.domain.playSelectedSong
import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.tv.player.TV_WATCH_CONTEXT
import app.ondara.tv.player.TvVideoBackground
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first

/**
 * Reproducir desde una tarjeta: una canción inicia la cola extensible de siempre (`playSelectedSong`); un álbum, una
 * playlist o un artista cargan sus canciones y las reproducen. `PendingPlayback` descarta una carga anterior si se
 * pulsa otra tarjeta antes de que termine. La TV reproduce directamente desde internet con el mismo reproductor.
 */
@Singleton
class TvPlayActions @Inject constructor(
    private val catalog: CatalogRepository,
    private val player: PlayerController,
    private val background: TvVideoBackground,
    private val library: LibraryRepository,
    private val personal: PersonalRepository,
) {
    private val _started = MutableSharedFlow<Long>(extraBufferCapacity = 1)

    /**
     * Emite cuándo se pidió (reloj `uptimeMillis`) cada reproducción que llegó a empezar: la raíz abre «Reproduciendo»
     * salvo que el usuario haya pulsado algo desde entonces (una playlist lenta no le quita la pantalla en la que está).
     */
    val started: SharedFlow<Long> = _started.asSharedFlow()

    /** `false` si no se pudo cargar nada que reproducir (se muestra un aviso). */
    suspend fun play(item: MusicItem): Boolean {
        val requestedAt = SystemClock.uptimeMillis()
        if (item is MusicItem.SongItem) {
            player.playSelectedSong(item.song)
        } else {
            val songs = player.pendingPlayback.load { songsOf(item) }
            if (songs.isEmpty()) return false
            player.play(songs)
        }
        _started.tryEmit(requestedAt)
        return true
    }

    /**
     * Reproduce [songs] desde [index] en **modo vídeo** (pantalla Videos): la cola es la fila entera y el contexto
     * ([TV_WATCH_CONTEXT], con el título de la fila) hace que «Reproduciendo» se abra a pantalla completa.
     */
    fun playVideos(songs: List<Song>, index: Int, title: String) {
        if (songs.isEmpty()) return
        val requestedAt = SystemClock.uptimeMillis()
        background.startWatching()
        player.play(songs, index.coerceIn(0, songs.lastIndex), context = PlaybackContext(TV_WATCH_CONTEXT, title))
        _started.tryEmit(requestedAt)
    }

    /**
     * Reproduce una lista ya cargada (detalle, Biblioteca) desde [startIndex] y abre «Reproduciendo» igual que [play].
     * [requestedAt] es cuándo se pulsó (una lista que tardó en cargar no quita la pantalla si el usuario siguió).
     */
    fun playList(
        songs: List<Song>,
        startIndex: Int = 0,
        shuffle: Boolean = false,
        context: PlaybackContext? = null,
        requestedAt: Long = SystemClock.uptimeMillis(),
    ) {
        if (songs.isEmpty()) return
        player.pendingPlayback.cancel()
        player.play(songs, startIndex.coerceIn(0, songs.lastIndex), shuffle, context)
        _started.tryEmit(requestedAt)
    }

    private suspend fun songsOf(item: MusicItem): List<Song> = when (item) {
        is MusicItem.SongItem -> listOf(item.song)
        is MusicItem.AlbumItem -> settled(catalog.album(item.album.id))?.songs.orEmpty()
        is MusicItem.PlaylistItem -> playlistSongs(item.playlist)
        is MusicItem.ArtistItem -> settled(catalog.artist(item.artist.id))?.topSongs.orEmpty()
    }

    /**
     * Las playlists de la biblioteca (propias y espejos de YouTube Music y Spotify) viven en Room y las virtuales
     * (`mix_*`, «Tus me gusta», estaciones) las calcula [PersonalRepository]: ninguna existe en YouTube con ese id.
     */
    private suspend fun playlistSongs(playlist: Playlist): List<Song> = when {
        playlist.isLocal -> library.playlistSongs(playlist.id).first()
        MixIds.isVirtual(playlist.id) -> personal.virtualPlaylist(playlist.id)?.songs.orEmpty()
        else -> settled(catalog.playlist(playlist.id))?.songs.orEmpty()
    }

    /** Primer resultado definitivo (lo guardado sirve si la red falla). */
    private suspend fun <T> settled(flow: Flow<Resource<T>>): T? = when (val r = flow.first { it !is Resource.Loading }) {
        is Resource.Success -> r.data
        is Resource.Error -> r.cached
        Resource.Loading -> null
    }
}
