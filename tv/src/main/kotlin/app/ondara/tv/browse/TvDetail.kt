package app.ondara.tv.browse

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.LruMap
import app.ondara.core.domain.Resource
import app.ondara.core.model.AlbumPage
import app.ondara.core.model.ArtistPage
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistPage
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.Song
import app.ondara.core.domain.SearchQuery
import app.ondara.tv.TvPlayActions
import android.os.SystemClock
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Detalle de un álbum, una playlist o un artista. La cabecera sale de [TvDetailRef] desde el primer fotograma; las
 * canciones y las filas llegan después. [numbered] = álbum: número de pista en lugar de miniatura.
 */
@Immutable
data class TvDetailState(
    val ref: TvDetailRef,
    val title: String = ref.title,
    val subtitle: String? = ref.subtitle,
    val artworkUrl: String? = ref.artworkUrl,
    val loading: Boolean = true,
    val error: Boolean = false,
    val songs: List<Song> = emptyList(),
    val songsTitle: String? = null,
    val numbered: Boolean = false,
    val shelves: List<TvTileShelf> = emptyList(),
) {
    val label: String
        get() = when {
            // Solo las que vienen de una cuenta dicen su origen; las creadas aquí son «Playlist» a secas.
            ref.kind == TvDetailKind.PLAYLIST && ref.source != null && ref.source != PlaylistSource.ONDARA ->
                "PLAYLIST · ${ref.source.label.uppercase()}"
            else -> ref.kind.label.uppercase()
        }

    /** Cargado y sin nada que mostrar ni reproducir. */
    val empty: Boolean get() = !loading && !error && songs.isEmpty() && shelves.isEmpty()

    /** Reproducir y Aleatorio: mientras carga también (empiezan al llegar las canciones), nunca sin canciones. */
    val canPlay: Boolean get() = !error && (loading || songs.isNotEmpty())

    val context: PlaybackContext get() = PlaybackContext(ref.kind.label, title, ref.id)

    companion object {
        const val ARTIST_TOP_SONGS = 10
        const val SHELVES_MAX = 6
        const val SHELF_MAX = 20

        /** Construcción pura (se prueba en la JVM). O(n) en canciones y tarjetas. */
        fun album(ref: TvDetailRef, page: AlbumPage) = TvDetailState(
            ref = ref,
            title = page.album.title,
            subtitle = listOfNotNull(
                page.album.artists.joinToString(", ") { it.name }.ifBlank { null },
                page.album.year?.toString(),
                songCount(page.songs.size),
            ).joinToString(" · "),
            artworkUrl = page.album.thumbnailUrl ?: ref.artworkUrl,
            loading = false,
            songs = page.songs,
            numbered = true,
            shelves = listOfNotNull(
                page.otherVersions.takeIf { it.isNotEmpty() }?.let { versions ->
                    TvTileShelf("versions", "Otras versiones", versions.take(SHELF_MAX).map { MusicItem.AlbumItem(it).toTile() })
                },
            ),
        )

        fun playlist(ref: TvDetailRef, page: PlaylistPage) = TvDetailState(
            ref = ref,
            title = page.playlist.title,
            subtitle = playlistSubtitle(page.playlist, page.songs.size),
            artworkUrl = page.playlist.thumbnailUrl ?: ref.artworkUrl ?: page.songs.firstNotNullOfOrNull { it.thumbnailUrl },
            loading = false,
            songs = page.songs,
        )

        /** Playlist de este televisor: [playlist] `null` = se borró mientras estaba abierta. */
        fun localPlaylist(ref: TvDetailRef, playlist: Playlist?, songs: List<Song>) =
            if (playlist == null) {
                TvDetailState(ref, loading = false, error = true)
            } else {
                playlist(ref, PlaylistPage(playlist, songs))
            }

        fun artist(ref: TvDetailRef, page: ArtistPage): TvDetailState {
            val shelves = page.shelves.asSequence()
                .filter { it.items.isNotEmpty() }
                .take(SHELVES_MAX)
                .mapIndexed { index, shelf ->
                    val items = shelf.items.distinctBy { it.key }.take(SHELF_MAX)
                    val wide = items.all { it.isVideo } || SearchQuery.normalize(shelf.title).contains("video")
                    TvTileShelf("artist-$index", shelf.title, items.map { it.toTile(wide = wide && it is MusicItem.SongItem) })
                }
                .toList()
            return TvDetailState(
                ref = ref,
                title = page.artist.name,
                subtitle = page.artist.subscribers ?: ref.subtitle,
                artworkUrl = page.artist.thumbnailUrl ?: ref.artworkUrl,
                loading = false,
                songs = page.topSongs.distinctBy { it.id }.take(ARTIST_TOP_SONGS),
                songsTitle = "Canciones populares",
                shelves = shelves,
            )
        }

        private fun playlistSubtitle(playlist: Playlist, count: Int) = listOfNotNull(
            playlist.author?.ifBlank { null },
            songCount(count),
        ).joinToString(" · ")

        fun songCount(n: Int): String? = when (n) {
            0 -> null
            1 -> "1 canción"
            else -> "$n canciones"
        }

        /** Del recurso offline-first al estado: lo guardado sirve si la red falla. */
        fun <T> from(ref: TvDetailRef, resource: Resource<T>, build: (T) -> TvDetailState): TvDetailState = when (resource) {
            Resource.Loading -> TvDetailState(ref)
            is Resource.Success -> build(resource.data)
            is Resource.Error -> resource.cached?.let(build) ?: TvDetailState(ref, loading = false, error = true)
        }
    }
}

/**
 * Datos de los detalles abiertos. Un único ViewModel para Buscar y Biblioteca: guarda el estado de los últimos
 * [MAX_ENTRIES] detalles (LRU, O(1)) para que volver a uno no lo recargue ni parpadee.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TvDetailViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val actions: TvPlayActions,
) : ViewModel() {
    private class Entry(val retry: MutableStateFlow<Int>, val state: StateFlow<TvDetailState>)

    private val entries = LruMap<String, Entry>(MAX_ENTRIES)
    private var pendingPlay: Job? = null
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun state(ref: TvDetailRef): StateFlow<TvDetailState> = entry(ref).state

    fun retry(ref: TvDetailRef) {
        entry(ref).retry.value++
    }

    /** Reproducir desde [index]. Si aún carga, empieza en cuanto lleguen las canciones (a menos que se pida otra cosa). */
    fun play(ref: TvDetailRef, index: Int, shuffle: Boolean) {
        val requestedAt = SystemClock.uptimeMillis()
        pendingPlay?.cancel()
        pendingPlay = viewModelScope.launch {
            val state = state(ref).first { !it.loading }
            if (state.songs.isEmpty()) {
                _messages.tryEmit("No hay canciones que reproducir.")
            } else {
                actions.playList(state.songs, index, shuffle, state.context, requestedAt)
            }
        }
    }

    /** Lo abierto queda en «lo último» de la biblioteca, igual que en el teléfono. */
    fun recordOpened(item: MusicItem) {
        viewModelScope.launch { library.recordOpened(item) }
    }

    /** Una canción o un vídeo de las filas (artista, otras versiones). */
    fun playItem(item: MusicItem) {
        viewModelScope.launch {
            if (!actions.play(item)) _messages.tryEmit("No se pudo cargar. Revisa la conexión e inténtalo de nuevo.")
        }
    }

    private fun entry(ref: TvDetailRef): Entry = entries[ref.key] ?: run {
        val retry = MutableStateFlow(0)
        val state = retry.flatMapLatest { load(ref).catch { emit(TvDetailState(ref, loading = false, error = true)) } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEEP_MS), TvDetailState(ref))
        Entry(retry, state).also { entries[ref.key] = it }
    }

    private fun load(ref: TvDetailRef): Flow<TvDetailState> = when (ref.kind) {
        TvDetailKind.ALBUM -> catalog.album(ref.id).map { r -> TvDetailState.from(ref, r) { TvDetailState.album(ref, it) } }
        TvDetailKind.ARTIST -> catalog.artist(ref.id).map { r -> TvDetailState.from(ref, r) { TvDetailState.artist(ref, it) } }
        // Las playlists de la biblioteca (también los espejos de YouTube Music y Spotify) viven en la base de datos.
        TvDetailKind.PLAYLIST -> if (ref.local) {
            combine(library.playlist(ref.id), library.playlistSongs(ref.id)) { p, s -> TvDetailState.localPlaylist(ref, p, s) }
        } else {
            catalog.playlist(ref.id).map { r -> TvDetailState.from(ref, r) { TvDetailState.playlist(ref, it) } }
        }
    }

    private companion object {
        const val MAX_ENTRIES = 8
        const val KEEP_MS = 5_000L
    }
}
