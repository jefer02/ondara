package app.ondara.tv.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.Resource
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.MusicItem
import app.ondara.tv.TvPlayActions
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class TvShelf(val key: String, val title: String, val items: List<MusicItem>)

@Immutable
data class TvHomeState(
    val loading: Boolean = true,
    /** Sin datos y sin red: estado "sin internet" con reintento. */
    val error: String? = null,
    val featured: MusicItem? = null,
    val shelves: List<TvShelf> = emptyList(),
)

/**
 * Inicio de la TV: un destacado y pocas filas. Fase 1: "Continuar escuchando" (historial local de la TV) y las primeras
 * filas del inicio de YouTube Music. El orden final (Para ti, Videos musicales, Novedades, Playlists) llega en la fase 2.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TvHomeViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    library: LibraryRepository,
    private val actions: TvPlayActions,
) : ViewModel() {
    private val refresh = MutableStateFlow(0)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val state: StateFlow<TvHomeState> = combine(
        refresh.flatMapLatest { n -> catalog.home(forceRefresh = n > 0) },
        library.history(HISTORY).map { songs -> songs.distinctBy { it.id }.take(ROW_MAX).map(MusicItem::SongItem) },
    ) { feed, recent -> build(feed, recent) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvHomeState())

    fun retry() {
        refresh.value++
    }

    fun play(item: MusicItem) {
        viewModelScope.launch {
            if (!actions.play(item)) _messages.tryEmit("No se pudo cargar. Revisa la conexión e inténtalo de nuevo.")
        }
    }

    companion object {
        const val HISTORY = 60
        const val ROW_MAX = 20
        const val FEED_ROWS = 5

        /** Construye el estado sin depender de Android (se prueba en la JVM). O(s·i). */
        fun build(feed: Resource<HomeFeed>, recent: List<MusicItem>): TvHomeState {
            val home = when (feed) {
                is Resource.Success -> feed.data
                is Resource.Error -> feed.cached
                Resource.Loading -> null
            }
            val shelves = buildList {
                if (recent.isNotEmpty()) add(TvShelf("recent", "Continuar escuchando", recent))
                home?.shelves.orEmpty().filter { it.items.isNotEmpty() }.take(FEED_ROWS).forEachIndexed { index, shelf ->
                    add(TvShelf("feed-$index-${shelf.title}", shelf.title, shelf.items.distinctBy { it.key }.take(ROW_MAX)))
                }
            }
            val featured = recent.firstOrNull() ?: home?.shelves?.firstNotNullOfOrNull { shelf ->
                shelf.items.firstOrNull { it is MusicItem.SongItem }
            }
            val loading = feed is Resource.Loading && shelves.isEmpty()
            val error = (feed as? Resource.Error)?.message?.takeIf { shelves.isEmpty() }
            return TvHomeState(loading = loading, error = error, featured = featured, shelves = shelves)
        }
    }
}
