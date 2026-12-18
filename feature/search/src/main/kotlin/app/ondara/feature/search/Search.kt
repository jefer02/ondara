package app.ondara.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.compose.collectAsLazyPagingItems
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.GlassSurface
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.SpotifyChip
import app.ondara.core.designsystem.component.SpotifySectionTitle
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.LocalOndaraColors
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.LruMap
import app.ondara.core.domain.SearchQuery
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.playSelectedSong
import app.ondara.core.domain.Resource
import app.ondara.core.model.MoodCategory
import app.ondara.core.model.LiveSuggestions
import app.ondara.core.model.MusicItem
import app.ondara.core.model.SearchCorrection
import app.ondara.core.model.SearchFilter
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.MusicCard
import app.ondara.core.ui.MusicItemRow
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import app.ondara.core.ui.SongMenuSheet
import app.ondara.core.ui.SongRowSkeleton
import app.ondara.core.ui.SpotifySongRow
import app.ondara.core.ui.toNav
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@androidx.compose.runtime.Immutable
data class SearchUiState(
    val query: String = "",
    /** Consulta enviada; vacía = se muestran historial y sugerencias. */
    val submitted: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val suggestions: List<String> = emptyList(),
    /** "Mejor resultado" mientras se escribe: canciones, artistas y álbumes de las sugerencias. */
    val liveItems: List<MusicItem> = emptyList(),
    val history: List<String> = emptyList(),
    /** Elementos abiertos desde la búsqueda (REF 8‑H). */
    val recentItems: List<MusicItem> = emptyList(),
    /** "Mostrando resultados para…" de la búsqueda enviada. */
    val correction: SearchCorrection? = null,
    val moods: List<MoodCategory> = emptyList(),
    /** Canciones de otras fuentes (dispositivo, servidores, extensiones): (nombre de la fuente, canciones). */
    val providerSongs: List<Pair<String, List<Song>>> = emptyList(),
    val moodsLoading: Boolean = true,
    val moodsError: String? = null,
    val artwork: Map<MoodCategory, String?> = emptyMap(),
)

sealed interface SearchEvent {
    data class QueryChanged(val query: String) : SearchEvent
    data class Submit(val query: String) : SearchEvent
    data class FilterChanged(val filter: SearchFilter) : SearchEvent
    data class RemoveHistory(val query: String) : SearchEvent
    data class Open(val item: MusicItem, val songEquivalent: Song? = null) : SearchEvent
    data class LoadArtwork(val mood: MoodCategory) : SearchEvent
    data object ClearHistory : SearchEvent

    /** ▶ sobre una canción del mejor resultado: suena sin salir de la búsqueda. */
    data class PlayLive(val song: Song) : SearchEvent
    data class QueueNext(val song: Song) : SearchEvent
    data class RemoveRecent(val key: String) : SearchEvent
    data object SearchInstead : SearchEvent
    data object RetryMoods : SearchEvent
    data object Clear : SearchEvent
}

sealed interface SearchEffect {
    data class Navigate(val nav: Nav) : SearchEffect
}

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val player: PlayerController,
    private val providers: app.ondara.core.domain.provider.ProviderRegistry,
) : MviViewModel<SearchUiState, SearchEvent, SearchEffect>(SearchUiState()) {
    private val artworkRequests = mutableSetOf<MoodCategory>()
    private val artworkSemaphore = Semaphore(3)
    private val query = MutableStateFlow("")
    private val request = MutableStateFlow(SearchRequest("", SearchFilter.ALL))

    /** Últimas 50 consultas de sugerencias, por clave normalizada: O(1) por consulta. */
    private val liveCache = LruMap<String, LiveSuggestions>(LIVE_CACHE_SIZE)

    /** Resultados paginados (Paging 3) de la consulta enviada. */
    val results: Flow<PagingData<MusicItem>> = request
        .flatMapLatest { r ->
            flow {
                emit(PagingData.empty<MusicItem>())
                if (r.query.isNotBlank()) {
                    emitAll(catalog.search(r.query, r.filter, r.exactParams) { correction -> setState { copy(correction = correction) } })
                }
            }
        }
        .buffer(0)
        .cachedIn(viewModelScope)

    init {
        viewModelScope.launch {
            request.collectLatest { r ->
                val found = if (r.query.isNotBlank() && r.filter == SearchFilter.ALL) searchProviders(r.query) else emptyList()
                setState { copy(providerSongs = found) }
            }
        }
        loadMoods()
        // Resultados en vivo: 200 ms de debounce, sin repetir la consulta normalizada y cancelando la anterior.
        viewModelScope.launch {
            liveSuggestions(query).collect { setState { copy(suggestions = it.queries, liveItems = it.items) } }
        }
        viewModelScope.launch { library.searchHistory().collect { setState { copy(history = it) } } }
        viewModelScope.launch { library.recentSearchItems().collect { setState { copy(recentItems = it) } } }
    }

    override fun onEvent(event: SearchEvent) {
        when (event) {
            is SearchEvent.LoadArtwork -> loadArtwork(event.mood)
            SearchEvent.ClearHistory -> viewModelScope.launch { library.clearSearchHistory() }
            is SearchEvent.PlayLive, is SearchEvent.QueueNext, is SearchEvent.RemoveRecent -> onItemAction(event)
            SearchEvent.SearchInstead -> searchInstead()
            SearchEvent.RetryMoods -> loadMoods()
            is SearchEvent.QueryChanged -> {
                query.value = event.query
                request.value = SearchRequest("", state.value.filter)
                setState { copy(query = event.query, submitted = "", correction = null) }
            }
            is SearchEvent.Submit -> submit(event.query)
            is SearchEvent.FilterChanged -> {
                setState { copy(filter = event.filter) }
                request.value = SearchRequest(state.value.submitted, event.filter)
            }
            is SearchEvent.RemoveHistory -> viewModelScope.launch { library.removeSearch(event.query) }
            is SearchEvent.Open -> {
                viewModelScope.launch { library.addRecentSearchItem(event.songEquivalent?.let(MusicItem::SongItem) ?: event.item) }
                event.item.toNav()?.let { emit(SearchEffect.Navigate(it)) }
                    ?: player.playSelectedSong(event.songEquivalent ?: (event.item as MusicItem.SongItem).song)
            }
            SearchEvent.Clear -> {
                query.value = ""
                request.value = SearchRequest("", state.value.filter)
                setState { copy(query = "", submitted = "", suggestions = emptyList(), liveItems = emptyList(), correction = null) }
            }
        }
    }

    /**
     * Consulta en paralelo las fuentes activas (archivos y servidores); una que falle o tarde más de 4 s se omite
     * sin afectar a YouTube Music. Tiempo de pared ≈ la más lenta, acotado. O(p) peticiones.
     */
    private suspend fun searchProviders(query: String): List<Pair<String, List<Song>>> = kotlinx.coroutines.coroutineScope {
        providers.providers.value.map { provider ->
            async {
                kotlinx.coroutines.withTimeoutOrNull(PROVIDER_TIMEOUT_MS) {
                    runCatching { provider.search(query, PROVIDER_LIMIT).songs }.getOrNull()
                }?.takeIf { it.isNotEmpty() }?.let { provider.displayName to it }
            }
        }.awaitAll().filterNotNull()
    }

    private fun loadMoods() {
        viewModelScope.launch {
            catalog.moods().collect { resource ->
                when (resource) {
                    Resource.Loading -> setState { copy(moodsLoading = true, moodsError = null) }
                    is Resource.Success -> setState { copy(moods = resource.data, moodsLoading = false, moodsError = null) }
                    is Resource.Error -> setState {
                        copy(moods = resource.cached.orEmpty(), moodsLoading = false, moodsError = resource.message)
                    }
                }
            }
        }
    }

    private fun loadArtwork(mood: MoodCategory) {
        if (!artworkRequests.add(mood)) return
        viewModelScope.launch {
            val url = try {
                artworkSemaphore.withPermit { catalog.moodArtwork(mood) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            setState { copy(artwork = artwork + (mood to url)) }
        }
    }

    private fun onItemAction(event: SearchEvent) {
        when (event) {
            is SearchEvent.PlayLive -> player.playSelectedSong(event.song)
            is SearchEvent.QueueNext -> player.playNext(event.song)
            is SearchEvent.RemoveRecent -> viewModelScope.launch { library.removeRecentSearchItem(event.key) }
            else -> Unit
        }
    }

    private fun searchInstead() {
        val c = state.value.correction ?: return
        setState { copy(query = c.original, submitted = c.original, correction = null) }
        request.value = SearchRequest(c.original, state.value.filter, c.originalParams)
    }

    private fun submit(text: String) {
        val q = SearchQuery.collapse(text)
        if (q.isEmpty()) return
        query.value = q
        setState { copy(query = q, submitted = q, correction = null) }
        request.value = SearchRequest(q, state.value.filter)
        viewModelScope.launch { library.addSearch(q) }
    }

    /**
     * `debounce(200)` → clave normalizada → `distinctUntilChanged` → `mapLatest` (cancela la petición anterior),
     * con LRU de 50 consultas: una consulta repetida no toca la red. Un fallo deja la lista vacía.
     */
    internal fun liveSuggestions(source: Flow<String>): Flow<LiveSuggestions> = source
        .debounce(LIVE_DEBOUNCE_MS)
        .map { SearchQuery.collapse(it) }
        .distinctUntilChanged { a, b -> SearchQuery.normalize(a) == SearchQuery.normalize(b) }
        .mapLatest { q ->
            if (q.isBlank()) return@mapLatest LiveSuggestions()
            val key = SearchQuery.normalize(q)
            liveCache[key] ?: try {
                catalog.liveSuggestions(q).also { liveCache[key] = it }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LiveSuggestions()
            }
        }

    internal data class SearchRequest(val query: String, val filter: SearchFilter, val exactParams: String? = null)

    internal companion object {
        const val LIVE_DEBOUNCE_MS = 200L
        const val LIVE_CACHE_SIZE = 50
    }
}

private const val RECENT_ITEMS = 8
private const val PROVIDER_TIMEOUT_MS = 4_000L
private const val PROVIDER_LIMIT = 8
private const val RECENT_TERMS = 4

private val FILTERS = listOf(
    SearchFilter.ALL to "Todo", SearchFilter.SONGS to "Canciones", SearchFilter.ALBUMS to "Álbumes",
    SearchFilter.ARTISTS to "Artistas", SearchFilter.PLAYLISTS to "Playlists",
)

@Composable
fun SearchScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: SearchViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    CollectEffects(viewModel.effects) { if (it is SearchEffect.Navigate) onNavigate(it.nav) }
    SearchContent(state, viewModel::onEvent, onNavigate, viewModel.results, modifier)
}

@Composable
internal fun SearchContent(
    state: SearchUiState, onEvent: (SearchEvent) -> Unit, onNavigate: (Nav) -> Unit,
    resultsFlow: Flow<PagingData<MusicItem>>, modifier: Modifier = Modifier,
) {
    val results = resultsFlow.collectAsLazyPagingItems()
    val snapshot = results.itemSnapshotList
    val loaded = remember(snapshot) { snapshot.items.toList() }
    // Tema Ondara (v8): barra, chips y resultados con la interfaz de Mochy.
    val mochy = OndaraTheme.mochyChrome
    val spotify = OndaraTheme.spotifyChrome
    val grouped = remember(loaded, state.filter, state.submitted, mochy) { searchResults(loaded, state.filter, state.submitted, mochy) }
    val resultRows = grouped.rows
    val focus = LocalFocusManager.current
    var menu by remember { mutableStateOf<Song?>(null) }
    ScreenScaffold("Buscar", modifier, actions = { AvatarButton(onClick = { onNavigate(Nav.Account) }) }) {
        item(key = "field", contentType = "field") {
            val submit = {
                focus.clearFocus()
                onEvent(SearchEvent.Submit(state.query))
            }
            if (spotify) SpotifySearchField(state, onEvent, submit) else if (mochy) MochySearchField(state, onEvent, submit) else SearchField(state, onEvent, submit)
        }
        if (state.submitted.isEmpty()) {
            val typing = state.query.isNotBlank()
            val live = if (typing) state.liveItems else emptyList()
            if (live.isNotEmpty()) {
                item(key = "live-title", contentType = "heading") { SectionTitle("Mejor resultado") }
                items(live.size, key = { "live-${live[it].key}-$it" }, contentType = { "live" }) { i ->
                    val item = live[i]
                    val song = (item as? MusicItem.SongItem)?.song
                    LiveResultRow(
                        item,
                        onOpen = { focus.clearFocus(); onEvent(SearchEvent.Open(item)) },
                        onPlay = song?.let { { onEvent(SearchEvent.PlayLive(it)) } },
                        onMore = song?.let { { menu = it } },
                    )
                }
            }
            val suggestions = if (typing) state.suggestions else emptyList()
            items(suggestions.size, key = { "sug-${suggestions[it]}-$it" }, contentType = { "suggestion" }) { i ->
                TermRow(suggestions[i], OndaraIcons.Search, { focus.clearFocus(); onEvent(SearchEvent.Submit(suggestions[i])) })
            }
            if (!typing && (state.recentItems.isNotEmpty() || state.history.isNotEmpty())) {
                item(key = "history-title", contentType = "heading") {
                    SectionTitle("Búsquedas recientes", Modifier.padding(top = OndaraTheme.spacing.lg))
                }
                val recent = state.recentItems.take(RECENT_ITEMS)
                items(recent.size, key = { "recent-${recent[it].key}-$it" }, contentType = { "recent" }) { i ->
                    val item = recent[i]
                    val song = (item as? MusicItem.SongItem)?.song
                    RecentItemRow(
                        item,
                        onOpen = { focus.clearFocus(); onEvent(SearchEvent.Open(item)) },
                        onQueue = song?.let { { onEvent(SearchEvent.QueueNext(it)) } },
                        onRemove = { onEvent(SearchEvent.RemoveRecent(item.key)) },
                    )
                }
                items(state.history.take(RECENT_TERMS).size, key = { "his-${state.history[it]}-$it" }, contentType = { "history" }) { i ->
                    val term = state.history[i]
                    TermRow(term, OndaraIcons.History, { focus.clearFocus(); onEvent(SearchEvent.Submit(term)) }) {
                        OndaraIconButton(OndaraIcons.Close, "Quitar $term del historial", { onEvent(SearchEvent.RemoveHistory(term)) }, size = 16.dp)
                    }
                }
                item(key = "history-clear", contentType = "action") {
                    Box(Modifier.fillMaxWidth().padding(vertical = OndaraTheme.spacing.md), contentAlignment = Alignment.Center) {
                        OndaraButton("Eliminar búsquedas recientes", { onEvent(SearchEvent.ClearHistory) }, style = ButtonStyle.TONAL)
                    }
                }
            }
            if (state.query.isBlank()) {
                if (state.moodsLoading && state.moods.isEmpty()) {
                    items(3, key = { "mood-skeleton-$it" }, contentType = { "mood-skeleton" }) {
                        Row(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                            horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md)) {
                            repeat(2) { Skeleton(Modifier.weight(1f).aspectRatio(1.45f), shape = OndaraTheme.shapes.medium) }
                        }
                    }
                }
                if (state.moodsError != null && state.moods.isEmpty()) item(key = "moods-error", contentType = "empty") {
                    EmptyState(OndaraIcons.Search, "No se pudieron cargar las categorías", message = state.moodsError,
                        action = "Reintentar", onAction = { onEvent(SearchEvent.RetryMoods) })
                }
                items(
                    state.moods.withIndex().toList().chunked(2),
                    key = { "moods-${it.first().value.browseId}-${it.first().index}" }, contentType = { "mood-row" },
                ) { row ->
                    Row(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                        horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md)) {
                        row.forEach { (_, mood) ->
                            if (spotify) {
                                SpotifyMoodCard(mood, state.artwork[mood], Modifier.weight(1f),
                                    onLoad = { onEvent(SearchEvent.LoadArtwork(mood)) },
                                    onClick = { onNavigate(Nav.Mood(mood.title, mood.browseId, mood.params)) })
                            } else {
                                MoodCard(mood, state.artwork[mood], Modifier.weight(1f),
                                    onLoad = { onEvent(SearchEvent.LoadArtwork(mood)) },
                                    onClick = { onNavigate(Nav.Mood(mood.title, mood.browseId, mood.params)) })
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (spotify && state.recentItems.isNotEmpty()) item(key = "spotify-recent", contentType = "shelf") {
                    val recent = state.recentItems.distinctBy { it.key }.take(12)
                    Column(Modifier.padding(top = OndaraTheme.spacing.md)) {
                        SpotifySectionTitle("Para seguir escuchando")
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen),
                            horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md),
                        ) {
                            items(recent, key = { it.key }, contentType = { it::class }) { item ->
                                MusicCard(item, { onEvent(SearchEvent.Open(item)) }, size = 132.dp)
                            }
                        }
                    }
                }
            }
        } else {
            if (mochy) item(key = "filters", contentType = "filters") {
                MochyFilterChips(state.filter) { onEvent(SearchEvent.FilterChanged(it)) }
            } else item(key = "filters", contentType = "filters") {
                LazyRow(
                    Modifier.padding(vertical = OndaraTheme.spacing.md),
                    contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
                ) {
                    items(FILTERS, key = { it.first }, contentType = { "filter" }) { (filter, label) ->
                        if (spotify) SpotifyChip(label, state.filter == filter, { onEvent(SearchEvent.FilterChanged(filter)) })
                        else OndaraChip(label, state.filter == filter, { onEvent(SearchEvent.FilterChanged(filter)) })
                    }
                }
            }
            if (state.filter == SearchFilter.ALL) state.providerSongs.forEach { (source, songs) ->
                item(key = "provider-heading-$source") { SectionTitle(source) }
                items(songs, key = { "provider_${it.id}" }) { song ->
                    if (spotify) SpotifySongRow(song, onClick = { onEvent(SearchEvent.PlayLive(song)) }, onMore = { menu = song })
                    else MusicItemRow(MusicItem.SongItem(song), { onEvent(SearchEvent.PlayLive(song)) }, onMore = { menu = song })
                }
            }
            state.correction?.let { correction ->
                item(key = "correction", contentType = "correction") { CorrectionBanner(correction) { onEvent(SearchEvent.SearchInstead) } }
            }
            when (val refresh = results.loadState.refresh) {
                is LoadState.Loading -> items(8, key = { "sk$it" }, contentType = { "skeleton" }) { SongRowSkeleton() }
                is LoadState.Error -> item(key = "error", contentType = "empty") {
                    EmptyState(OndaraIcons.Wave, "No se pudo buscar", message = refresh.error.message, action = "Reintentar", onAction = { results.retry() })
                }
                else -> {
                    if (loaded.isEmpty() && state.providerSongs.isEmpty()) item(key = "none", contentType = "empty") {
                        EmptyState(OndaraIcons.Search, "Sin resultados", message = "Prueba con otras palabras.")
                    }
                    items(resultRows.size, key = { index ->
                        resultRows[index].key
                    }, contentType = { if (resultRows[it].heading != null) "heading" else "result" }) { i ->
                        val row = resultRows[i]
                        val heroArtist = row.item as? MusicItem.ArtistItem
                        val heroItem = row.item
                        if (row.heading != null) {
                            if (mochy) MochySectionHeader(row.heading, ruleAbove = row.heading != MOCHY_TOP) else SectionTitle(row.heading)
                        } else if (mochy && row.hero && heroItem != null) {
                            val song = (heroItem as? MusicItem.SongItem)?.song
                            MochyTopResultCard(heroItem, onClick = { onEvent(SearchEvent.Open(heroItem)) },
                                onPlay = song?.let { { onEvent(SearchEvent.PlayLive(it)) } })
                        } else if (row.hero && heroArtist != null) ArtistHeroCard(heroArtist) { onEvent(SearchEvent.Open(heroArtist)) }
                        else {
                            val item = row.item
                            LaunchedEffect(snapshot, row.index) {
                                // Solo señala precarga: claves y contenido pertenecen al snapshot capturado.
                                val pagingIndex = snapshot.placeholdersBefore + row.index
                                if (results.itemSnapshotList === snapshot && pagingIndex in 0 until results.itemCount) {
                                    results[pagingIndex]
                                }
                            }
                            if (item != null) {
                                if (spotify && item is MusicItem.SongItem) {
                                    SpotifySongRow(
                                        item.song,
                                        onClick = {
                                            val equivalent = item.song.id.let(grouped.equivalents::get)
                                            onEvent(SearchEvent.Open(item, equivalent))
                                        },
                                        onMore = { menu = item.song },
                                    )
                                } else MusicItemRow(item, {
                                    val equivalent = (item as? MusicItem.SongItem)?.song?.id?.let(grouped.equivalents::get)
                                    onEvent(SearchEvent.Open(item, equivalent))
                                },
                                    onMore = (item as? MusicItem.SongItem)?.let { song -> { menu = song.song } })
                            }
                        }
                    }
                    if (results.loadState.append is LoadState.Loading) items(2, key = { "more$it" }, contentType = { "skeleton" }) { SongRowSkeleton() }
                }
            }
        }
    }
    menu?.let { song -> SongMenuSheet(song, { menu = null }, { onNavigate(Nav.Artist(it)) }, { onNavigate(Nav.Album(it)) }) }
}

@Composable
private fun TermRow(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onClick)
            .padding(start = OndaraTheme.spacing.screen, end = OndaraTheme.spacing.xs, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = OndaraTheme.colors.onMuted, size = 18.dp)
        Spacer(Modifier.width(OndaraTheme.spacing.lg))
        Text(text, Modifier.weight(1f).padding(vertical = 10.dp), style = OndaraTheme.type.headline, maxLines = 1)
        trailing()
    }
}

@Composable
private fun MoodCard(mood: MoodCategory, artwork: String?, modifier: Modifier, onLoad: () -> Unit, onClick: () -> Unit) {
    LaunchedEffect(mood) { onLoad() }
    val colors = OndaraTheme.colors
    val background = colors.background.copy(alpha = 0.9f)
    val foreground = colors.onBackground
    Box(modifier.aspectRatio(1.45f).clip(OndaraTheme.shapes.medium).background(background).pressable(onClick = onClick)) {
        if (artwork == null) Skeleton(Modifier.fillMaxSize())
        else Artwork(artwork,
            Modifier.align(Alignment.BottomEnd).fillMaxHeight(0.85f).aspectRatio(1f).graphicsLayer {
                rotationZ = 18f
                translationX = size.width * 0.24f
                translationY = size.height * 0.2f
            }, shape = OndaraTheme.shapes.small)
        // La base sólida mantiene el contraste del rótulo incluso sobre portadas muy claras.
        Text(mood.title, Modifier.align(Alignment.BottomStart).fillMaxWidth().background(background)
            .padding(OndaraTheme.spacing.md), style = OndaraTheme.type.headline.copy(fontWeight = FontWeight.Bold),
            color = foreground, maxLines = 2)
    }
}

@Composable
private fun SearchField(state: SearchUiState, onEvent: (SearchEvent) -> Unit, onSubmit: () -> Unit) {
    GlassSurface(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen), shape = OndaraTheme.shapes.control) {
        // El campo hereda el vidrio sin taparlo con su superficie opaca habitual.
        CompositionLocalProvider(LocalOndaraColors provides OndaraTheme.colors.copy(surfaceHigh = Color.Transparent)) {
            OndaraTextField(
                value = state.query,
                onValueChange = { onEvent(SearchEvent.QueryChanged(it)) },
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Artistas, canciones, letras y más",
                leading = OndaraIcons.Search,
                imeAction = ImeAction.Search,
                onImeAction = onSubmit,
                trailing = {
                    if (state.query.isNotEmpty()) {
                        OndaraIconButton(OndaraIcons.Close, "Borrar búsqueda", { onEvent(SearchEvent.Clear) }, size = 18.dp)
                    }
                },
            )
        }
    }
}

/** Campo blanco de Spotify: texto oscuro sobre fondo claro, sin vidrio. */
@Composable
private fun SpotifySearchField(state: SearchUiState, onEvent: (SearchEvent) -> Unit, onSubmit: () -> Unit) {
    val base = OndaraTheme.colors
    CompositionLocalProvider(
        LocalOndaraColors provides base.copy(
            surfaceHigh = Color.White,
            onBackground = Color(0xFF121212),
            onMuted = Color(0xFF5A5A5A),
            accent = Color(0xFF121212),
            outline = Color.Transparent,
        ),
    ) {
        OndaraTextField(
            value = state.query,
            onValueChange = { onEvent(SearchEvent.QueryChanged(it)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen),
            placeholder = "¿Qué quieres escuchar?",
            leading = OndaraIcons.Search,
            imeAction = ImeAction.Search,
            onImeAction = onSubmit,
            trailing = {
                if (state.query.isNotEmpty()) {
                    OndaraIconButton(OndaraIcons.Close, "Borrar búsqueda", { onEvent(SearchEvent.Clear) }, size = 18.dp)
                }
            },
        )
    }
}

/** Categoría de colores de Spotify, con la portada real inclinada en la esquina. */
@Composable
private fun SpotifyMoodCard(mood: MoodCategory, artwork: String?, modifier: Modifier, onLoad: () -> Unit, onClick: () -> Unit) {
    LaunchedEffect(mood) { onLoad() }
    Box(
        modifier.aspectRatio(1.45f).clip(OndaraTheme.shapes.medium)
            .background(Color(mood.color)).pressable(haptic = true, onClick = onClick),
    ) {
        Text(
            mood.title,
            Modifier.align(Alignment.TopStart).padding(OndaraTheme.spacing.md).fillMaxWidth(0.72f),
            style = OndaraTheme.type.headline.copy(fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 2,
        )
        if (artwork != null) {
            Artwork(
                artwork,
                Modifier.align(Alignment.BottomEnd).fillMaxHeight(0.72f).aspectRatio(1f).graphicsLayer {
                    rotationZ = 22f
                    translationX = size.width * 0.18f
                    translationY = size.height * 0.14f
                },
                shape = OndaraTheme.shapes.small,
            )
        }
    }
}
