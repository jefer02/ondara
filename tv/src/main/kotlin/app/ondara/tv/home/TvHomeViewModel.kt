package app.ondara.tv.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AccountRepository
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PersonalRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.Resource
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.PlaylistSource
import app.ondara.tv.TvPlayActions
import app.ondara.tv.accounts.TvAccountSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.scan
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
    /** El destacado es lo que suena ahora: el cartel dice «Sonando ahora» y su botón abre «Reproduciendo». */
    val featuredPlaying: Boolean = false,
    /** Lo que suena está en pausa: el cartel dice «En pausa» en vez de «Sonando ahora». */
    val featuredPaused: Boolean = false,
    val shelves: List<TvShelf> = emptyList(),
)

/**
 * Inicio de la TV: un destacado y pocas filas, en este orden (sin filas vacías, como mucho [MAX_ROWS]):
 * Continuar escuchando (historial de este televisor) · Para ti (PersonalRepository) · Tus playlists (espejos de
 * YouTube Music y Spotify, solo con cuenta) · Hecho para ti (mixes) · las filas del Inicio de YouTube Music, que vienen
 * personalizadas si hay sesión (ahí llegan también Videos musicales y Novedades).
 *
 * Al iniciar sesión, cambiar de cuenta o cerrarla ([TvAccountSession.changed]) se recarga todo a la fuerza: la caché
 * del Inicio es por cuenta, así que nunca se ve el de la cuenta anterior. Al terminar una sincronización se recalcula
 * lo personal (los me gusta traídos cambian Para ti y los mixes); las playlists se ven solas porque vienen de Room.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TvHomeViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    library: LibraryRepository,
    personal: PersonalRepository,
    accounts: AccountRepository,
    session: TvAccountSession,
    player: PlayerController,
    private val actions: TvPlayActions,
) : ViewModel() {
    private val refresh = MutableStateFlow(0)
    private val personalRefresh = MutableStateFlow(0)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        viewModelScope.launch { session.changed.collect { retry() } }
        viewModelScope.launch { session.synced.collect { personalRefresh.value++ } }
    }

    private val feed = refresh.flatMapLatest { n -> catalog.home(forceRefresh = n > 0) }
        // Al recargar (otra cuenta) se sigue viendo lo anterior hasta que llega lo nuevo: la pantalla no salta.
        .scan<Resource<HomeFeed>, Resource<HomeFeed>>(Resource.Loading) { previous, next ->
            if (next is Resource.Loading && previous !is Resource.Loading) previous else next
        }

    private val personalHome = personalRefresh.flatMapLatest { n ->
        personal.home(forceRefresh = n > 0).map<PersonalHome, PersonalHome?> { it }.catch { }
    }.onStart { emit(null) }

    private val accountPlaylists = combine(
        accounts.accounts.map { it.anyConnected }.distinctUntilChanged(),
        library.playlists(),
    ) { connected, playlists -> if (connected) playlists.filter { it.source != PlaylistSource.ONDARA } else emptyList() }

    val state: StateFlow<TvHomeState> = combine(
        feed,
        library.history(HISTORY).map { songs -> songs.distinctBy { it.id }.take(ROW_MAX).map(MusicItem::SongItem) },
        personalHome,
        accountPlaylists,
        player.state.map { it.current to it.isPlayingOrBuffering }.distinctUntilChanged(),
    ) { feed, recent, personal, playlists, (current, playing) -> build(feed, recent, personal, playlists, current, playing) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvHomeState())

    fun retry() {
        refresh.value++
        personalRefresh.value++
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

        /** Tope de filas: cada fila es una lista perezosa con portadas; las cajas de 2 GB no necesitan más. */
        const val MAX_ROWS = 8

        /**
         * Construye el estado sin depender de Android (se prueba en la JVM). [playlists] llega ya filtrado (vacío sin
         * cuenta). O(s·i) con s filas e i elementos por fila.
         */
        fun build(
            feed: Resource<HomeFeed>,
            recent: List<MusicItem>,
            personal: PersonalHome? = null,
            playlists: List<Playlist> = emptyList(),
            current: Song? = null,
            currentPlaying: Boolean = true,
        ): TvHomeState {
            val home = when (feed) {
                is Resource.Success -> feed.data
                is Resource.Error -> feed.cached
                Resource.Loading -> null
            }
            val forYou = personal?.forYou.orEmpty().map { MusicItem.SongItem(it.song) }
            val shelves = buildList {
                fun shelf(key: String, title: String, items: List<MusicItem>) {
                    val unique = items.distinctBy { it.key }.take(ROW_MAX)
                    if (unique.isNotEmpty()) add(TvShelf(key, title, unique))
                }
                shelf("recent", "Continuar escuchando", recent)
                shelf("for-you", "Para ti", forYou)
                shelf("playlists", "Tus playlists", playlists.map(MusicItem::PlaylistItem))
                shelf("mixes", "Hecho para ti", personal?.mixes.orEmpty().map(MusicItem::PlaylistItem))
                home?.shelves.orEmpty().filter { it.items.isNotEmpty() }.take(FEED_ROWS).forEachIndexed { index, row ->
                    shelf("feed-$index-${row.title}", row.title, row.items)
                }
            }.take(MAX_ROWS)
            // Lo que suena (puesto aquí, desde el teléfono o desde otra pantalla) manda sobre el historial: el
            // historial solo se apunta tras un rato de escucha y el cartel enseñaría la canción anterior.
            val playing = current?.let(MusicItem::SongItem)
            val featured = playing ?: recent.firstOrNull() ?: forYou.firstOrNull() ?: home?.shelves?.firstNotNullOfOrNull { shelf ->
                shelf.items.firstOrNull { it is MusicItem.SongItem }
            }
            val loading = feed is Resource.Loading && shelves.isEmpty()
            val error = (feed as? Resource.Error)?.message?.takeIf { shelves.isEmpty() }
            return TvHomeState(loading = loading, error = error, featured = featured, featuredPlaying = playing != null, featuredPaused = playing != null && !currentPlaying, shelves = shelves)
        }
    }
}
