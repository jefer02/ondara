package app.ondara.tv.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.LruMap
import app.ondara.core.domain.SearchQuery
import app.ondara.core.model.LiveSuggestions
import app.ondara.core.model.MusicItem
import app.ondara.tv.TvPlayActions
import app.ondara.tv.browse.toTile
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Texto pendiente para Buscar (del teléfono o de otra pantalla). Se guarda hasta que Buscar lo recoge: si llega antes
 * de abrir Buscar por primera vez, no se pierde. O(1).
 */
@Singleton
class TvSearchRequests @Inject constructor() {
    private val _pending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun post(text: String) {
        val clean = TvQueryEditor.external(text)
        if (clean.isNotEmpty()) _pending.value = clean
    }

    /** Lo recoge una sola vez. */
    fun take(): String? = _pending.value.also { _pending.value = null }
}

/**
 * Escucha el texto que llega de fuera ([TvTextInbox], lo publica la conexión con el teléfono) mientras la app está
 * abierta: lo deja pendiente para Buscar y avisa a la raíz para abrir esa pantalla.
 */
@HiltViewModel
class TvSearchEntryViewModel @Inject constructor(inbox: TvTextInbox, requests: TvSearchRequests) : ViewModel() {
    private val _open = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val open: SharedFlow<Unit> = _open.asSharedFlow()

    init {
        viewModelScope.launch {
            inbox.texts.collect { text ->
                requests.post(text)
                if (requests.pending.value != null) _open.tryEmit(Unit)
            }
        }
    }
}

/**
 * Buscar en la TV. La consulta es su propio flujo (solo la lee el campo de texto); el panel cambia cuando llegan datos.
 * Al buscar se piden en paralelo las primeras páginas de Canciones, Videos, Álbumes, Artistas y Playlists (una
 * petición por fila; cada fila aparece al llegar). Las sugerencias usan debounce y una LRU de 50 consultas.
 */
@HiltViewModel
class TvSearchViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val actions: TvPlayActions,
    private val requests: TvSearchRequests,
) : ViewModel() {
    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val submitted = MutableStateFlow<String?>(null)
    private val loads = MutableStateFlow<Map<TvResultKind, TvRowLoad>>(emptyMap())
    private var searchJob: Job? = null
    private val liveCache = LruMap<String, LiveSuggestions>(LIVE_CACHE)
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val live: Flow<TvLive> = liveSuggestions(_query) { q ->
        val key = SearchQuery.normalize(q)
        liveCache[key] ?: catalog.liveSuggestions(q).also { liveCache[key] = it }
    }

    val panel: StateFlow<TvSearchPanel> = combine(
        live,
        library.searchHistory(),
        library.recentSearchItems(),
        submitted,
        loads,
    ) { live, history, recent, submitted, loads ->
        TvSearchPanel(
            typed = live.query,
            suggestions = live.suggestions.queries.take(TvSearchPanel.SIDE_MAX),
            matches = live.suggestions.items.distinctBy { it.key }.take(TvSearchPanel.MATCHES_MAX).map { it.toTile() },
            history = history.take(TvSearchPanel.SIDE_MAX),
            recent = recent.distinctBy { it.key }.take(TvSearchPanel.MATCHES_MAX).map { it.toTile() },
            submitted = submitted,
            results = if (submitted == null) TvSearchResults() else TvSearchResults.build(loads),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(KEEP_MS), TvSearchPanel())

    init {
        viewModelScope.launch {
            requests.pending.filterNotNull().collect {
                requests.take()?.let { text ->
                    _query.value = text
                    submit()
                }
            }
        }
    }

    /** Una tecla del teclado en pantalla (o del teclado físico). Editar oculta los resultados de la consulta anterior. */
    fun key(key: TvKey) {
        if (key == TvKey.Submit) {
            submit()
            return
        }
        val next = TvQueryEditor.apply(_query.value, key)
        if (next == _query.value) return
        _query.value = next
        if (submitted.value != null) {
            searchJob?.cancel()
            submitted.value = null
            loads.value = emptyMap()
        }
    }

    /** Busca la consulta escrita (o [text]: una sugerencia, una búsqueda reciente, la voz). */
    fun submit(text: String = _query.value) {
        val q = SearchQuery.collapse(text).take(TvQueryEditor.MAX_LENGTH)
        if (q.isEmpty()) return
        _query.value = q
        submitted.value = q
        loads.value = TvResultKind.entries.associateWith { TvRowLoad.Loading }
        viewModelScope.launch { library.addSearch(q) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            TvResultKind.entries.forEach { kind ->
                launch {
                    val result = try {
                        TvRowLoad.Done(firstPage(catalog.search(q, kind.filter)))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        TvRowLoad.Failed
                    }
                    loads.update { it + (kind to result) }
                }
            }
        }
    }

    fun retry() {
        submitted.value?.let(::submit)
    }

    /** Texto dictado o recibido: reemplaza la consulta y busca. */
    fun external(text: String) {
        val clean = TvQueryEditor.external(text)
        if (clean.isNotEmpty()) submit(clean)
    }

    /** Canción o vídeo: suena. El resto lo abre la pantalla (detalle). Todo queda en «abiertos hace poco». */
    fun opened(item: MusicItem) {
        viewModelScope.launch { library.addRecentSearchItem(item) }
        if (item is MusicItem.SongItem) {
            viewModelScope.launch {
                if (!actions.play(item)) _messages.tryEmit("No se pudo reproducir. Revisa la conexión e inténtalo de nuevo.")
            }
        }
    }

    private companion object {
        const val LIVE_CACHE = 50
        const val KEEP_MS = 5_000L
    }
}
