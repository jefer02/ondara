package app.ondara.tv.videos

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.Resource
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import app.ondara.tv.TvPlayActions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn

/**
 * Pantalla Videos de la TV. Todo sale del catálogo real (Inicio, Novedades, «conciertos en vivo») y del historial de
 * este televisor; las páginas se cachean en Room un día (`CatalogRepositoryImpl.cached`), así que volver a la pantalla
 * no repite peticiones.
 *
 * «Videos de tus artistas»: como mucho [ARTISTS_MAX] artistas (los más escuchados y los guardados). De cada uno se
 * abre su página (cacheada) y se toman sus vídeos; si no tiene id o la página no trae vídeos, una búsqueda de vídeos
 * con su nombre (también cacheada). Solo se vuelve a pedir si cambia la lista de artistas.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TvVideosViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    library: LibraryRepository,
    private val actions: TvPlayActions,
) : ViewModel() {
    private val refresh = MutableStateFlow(0)

    private val artistVideos: Flow<ArtistVideos> = combine(library.history(HISTORY), library.saved()) { history, saved ->
        val savedArtists = saved.mapNotNull { (it.item as? MusicItem.ArtistItem)?.artist?.let { a -> ArtistRef(a.id, a.name) } }
        favoriteArtists(history, savedArtists, ARTISTS_MAX)
    }
        .distinctUntilChanged()
        .flatMapLatest { artists ->
            if (artists.isEmpty()) {
                flowOf(ArtistVideos.None)
            } else {
                flow {
                    emit(ArtistVideos(loading = true, artists = artists.map { it.name }))
                    val lists = coroutineScope { artists.map { async { videosOf(it) } }.awaitAll() }
                    val found = artists.zip(lists).filter { it.second.isNotEmpty() }
                    emit(ArtistVideos(artists = found.map { it.first.name }, videos = interleave(found.map { it.second })))
                }
            }
        }

    val state: StateFlow<TvVideosState> = refresh.flatMapLatest { n ->
        combine(
            catalog.home(forceRefresh = n > 0).onStart { emit(Resource.Loading) },
            catalog.news(forceRefresh = n > 0).onStart { emit(Resource.Loading) },
            artistVideos.onStart { emit(ArtistVideos(loading = true)) },
            catalog.livePerformances().onStart { emit(Resource.Loading) },
        ) { home, news, artists, live -> TvVideoRows.build(home, news, artists, live) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), TvVideosState())

    fun retry() {
        refresh.value++
    }

    /** Reproduce [index] con el resto de la fila en la cola y abre «Reproduciendo» en modo vídeo. */
    fun play(row: TvVideoRow, index: Int) = actions.playVideos(row.videos, index, row.title)

    private suspend fun videosOf(artist: ArtistRef): List<Song> {
        val fromPage = artist.id?.takeIf { it.startsWith(CHANNEL_PREFIX) }?.let { id ->
            settled(catalog.artist(id))?.let { page ->
                (page.shelves.flatMap { it.items }.mapNotNull { (it as? MusicItem.SongItem)?.song } + page.topSongs)
                    .filter { it.isMusicVideo() }
                    .distinctBy { it.id }
            }
        }.orEmpty()
        val videos = fromPage.ifEmpty { settled(catalog.videos(artist.name))?.let { videosByArtist(it, artist.name) }.orEmpty() }
        return videos.take(PER_ARTIST)
    }

    /** Primer resultado definitivo (lo cacheado sirve si la red falla); un fallo de un artista no tumba la fila. */
    private suspend fun <T> settled(flow: Flow<Resource<T>>): T? = try {
        when (val r = flow.firstOrNull { it !is Resource.Loading }) {
            is Resource.Success -> r.data
            is Resource.Error -> r.cached
            else -> null
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    companion object {
        const val HISTORY = 200
        const val ARTISTS_MAX = 4
        const val PER_ARTIST = 4
        const val STOP_MS = 5_000L

        /** Los ids de artista de YouTube Music son canales (`UC…`); los de servidores o locales no tienen vídeos. */
        private const val CHANNEL_PREFIX = "UC"
    }
}
