package app.ondara.tv.library

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.SavedItem
import app.ondara.core.model.Song
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvButton
import app.ondara.core.tvui.TvCardSize
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvSkeletonRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.tv.LocalTvNavigate
import app.ondara.tv.TvPlayActions
import app.ondara.tv.TvRoutes
import app.ondara.tv.browse.TvBrowseHost
import app.ondara.tv.browse.TvDetailRoute
import app.ondara.tv.browse.TvDetailState
import app.ondara.tv.browse.TvDetailViewModel
import app.ondara.tv.browse.TvTile
import app.ondara.tv.browse.TvTileRow
import app.ondara.tv.browse.TvTileShelf
import app.ondara.tv.browse.detailRef
import app.ondara.tv.browse.label
import app.ondara.tv.browse.rememberTvBrowseStack
import app.ondara.tv.browse.tileFocusKey
import app.ondara.tv.browse.toTile
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Fila de la Biblioteca. [queue] = OK reproduce esa lista desde la canción elegida; `null` = cada tarjeta por sí sola. */
@Immutable
data class TvLibraryShelf(val shelf: TvTileShelf, val queue: List<Song>? = null) {
    val key: String get() = shelf.key
}

@Immutable
data class TvLibraryState(
    val loading: Boolean = true,
    val shelves: List<TvLibraryShelf> = emptyList(),
) {
    val empty: Boolean get() = !loading && shelves.isEmpty()

    companion object {
        const val ROW_MAX = 30
        const val HISTORY = 80

        /**
         * Filas de la Biblioteca en el orden del encargo; las vacías no se muestran. Las playlists llevan su origen
         * (Ondara, YouTube Music, Spotify); si ninguna viene de una cuenta, la fila explica dónde iniciar sesión.
         * Pura (se prueba en la JVM). O(n) en el total de elementos.
         */
        fun build(
            favorites: List<Song>,
            playlists: List<Playlist>,
            saved: List<SavedItem>,
            history: List<Song>,
            downloads: List<DownloadInfo>,
        ): TvLibraryState {
            val shelves = buildList {
                songShelf("favorites", "Favoritas", favorites.distinctBy { it.id }, queue = true)?.let(::add)
                if (playlists.isNotEmpty()) {
                    val fromAccount = playlists.any { it.source != PlaylistSource.ONDARA }
                    add(
                        TvLibraryShelf(
                            TvTileShelf(
                                "playlists",
                                "Tus playlists",
                                playlists.take(ROW_MAX).map { MusicItem.PlaylistItem(it).toTile(subtitle = playlistLine(it)) },
                                subtitle = if (fromAccount) null else "Las de tu cuenta, en Ajustes › Cuentas",
                            ),
                        ),
                    )
                }
                val items = saved.sortedByDescending { it.addedAtMs }.map { it.item }
                itemShelf("albums", "Álbumes guardados", items.filterIsInstance<MusicItem.AlbumItem>())?.let(::add)
                itemShelf("artists", "Artistas guardados", items.filterIsInstance<MusicItem.ArtistItem>())?.let(::add)
                songShelf("history", "Escuchado recientemente", history.distinctBy { it.id }, queue = false)?.let(::add)
                val done = downloads.filter { it.status == DownloadStatus.COMPLETED }.map { it.song }.distinctBy { it.id }
                songShelf("downloads", "Descargas", done, queue = true)?.let(::add)
            }
            return TvLibraryState(loading = false, shelves = shelves)
        }

        fun playlistLine(playlist: Playlist): String =
            listOfNotNull(playlist.source.label, TvDetailState.songCount(playlist.songCount ?: 0)).joinToString(" · ")

        private fun songShelf(key: String, title: String, songs: List<Song>, queue: Boolean): TvLibraryShelf? {
            if (songs.isEmpty()) return null
            val tiles = songs.take(ROW_MAX).map { MusicItem.SongItem(it).toTile() }
            return TvLibraryShelf(TvTileShelf(key, title, tiles), queue = if (queue) songs else null)
        }

        private fun itemShelf(key: String, title: String, items: List<MusicItem>): TvLibraryShelf? =
            items.distinctBy { it.key }.takeIf { it.isNotEmpty() }?.let { list ->
                TvLibraryShelf(TvTileShelf(key, title, list.take(ROW_MAX).map { it.toTile() }))
            }
    }
}

/**
 * Biblioteca de este televisor: lo que se marcó como favorito, las playlists (también los espejos de las cuentas
 * conectadas), lo guardado, lo escuchado y lo descargado. Room avisa de cada cambio; las filas se rehacen enteras
 * (O(n), n pequeño) y las claves estables evitan recomponer las tarjetas que no cambian.
 */
@HiltViewModel
class TvLibraryViewModel @Inject constructor(
    library: LibraryRepository,
    downloads: DownloadRepository,
    private val actions: TvPlayActions,
) : ViewModel() {
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val state: StateFlow<TvLibraryState> = combine(
        library.favorites(),
        library.playlists(),
        library.saved(),
        library.history(TvLibraryState.HISTORY),
        downloads.downloads(),
    ) { favorites, playlists, saved, history, done -> TvLibraryState.build(favorites, playlists, saved, history, done) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TvLibraryState())

    /** Una canción de una fila con cola (Favoritas, Descargas) suena con el resto detrás; las demás, sola. */
    fun play(shelf: TvLibraryShelf, tile: TvTile) {
        val queue = shelf.queue
        val song = (tile.item as? MusicItem.SongItem)?.song
        if (queue != null && song != null) {
            actions.playList(queue, queue.indexOfFirst { it.id == song.id }.coerceAtLeast(0), context = PlaybackContext("Biblioteca", shelf.shelf.title))
        } else {
            viewModelScope.launch {
                if (!actions.play(tile.item)) _messages.tryEmit("No se pudo reproducir. Revisa la conexión e inténtalo de nuevo.")
            }
        }
    }
}

@Composable
fun TvLibraryScreen(
    onContentReady: () -> Unit,
    onMessage: (String) -> Unit,
    viewModel: TvLibraryViewModel = hiltViewModel(),
    details: TvDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val stack = rememberTvBrowseStack()
    val navigate = LocalTvNavigate.current
    LaunchedEffect(viewModel) { viewModel.messages.collect(onMessage) }
    LaunchedEffect(details) { details.messages.collect(onMessage) }
    val actions = remember(viewModel, details, stack, navigate) {
        TvLibraryActions(
            tile = { shelf, tile ->
                val ref = tile.item.detailRef()
                if (ref == null) {
                    viewModel.play(shelf, tile)
                } else {
                    details.recordOpened(tile.item)
                    stack.push(ref)
                }
            },
            navigate = navigate,
        )
    }
    TvBrowseHost(
        stack,
        root = { TvLibraryContent(state, actions, onContentReady) },
        detail = { ref, back -> TvDetailRoute(ref, details, open = stack::push, back = back) },
    )
}

/** Acciones de la Biblioteca. [navigate] lleva a otro destino de la barra (Buscar, Ajustes). */
@Immutable
class TvLibraryActions(
    val tile: (TvLibraryShelf, TvTile) -> Unit = { _, _ -> },
    val navigate: (String) -> Unit = {},
)

private const val EMPTY_SEARCH_KEY = "library/search"

/** Biblioteca sin ViewModel (también la usan las pruebas). Al volver, el foco regresa a la misma tarjeta. */
@Composable
fun TvLibraryContent(state: TvLibraryState, actions: TvLibraryActions, onContentReady: () -> Unit) {
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
    LaunchedEffect(state.loading) { if (!state.loading) onContentReady() }
    val first = state.shelves.firstOrNull()?.shelf
    TvBackdrop(tint = null) {
        ProvideColumnPivot(0.32f) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .focusProperties {
                        onEnter = {
                            memory.restore() || memory.focus(EMPTY_SEARCH_KEY) ||
                                (first != null && memory.focus(tileFocusKey(first.key, first.tiles.first().key)))
                        }
                    }
                    .focusGroup(),
                contentPadding = PaddingValues(top = TvSpacing.safeVertical, bottom = TvSpacing.safeVertical + 40.dp),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap),
            ) {
                item(key = "title", contentType = "title") {
                    Text(
                        "Biblioteca",
                        style = TvTheme.type.display,
                        color = OndaraTheme.colors.onBackground,
                        maxLines = 1,
                        modifier = Modifier.padding(start = TvSpacing.contentStart),
                    )
                }
                when {
                    state.loading -> items(2) { TvSkeletonRow(cardWidth = TvCardSize.Square.width) }
                    state.empty -> item(key = "empty") { EmptyLibrary(actions, memory) }
                    else -> items(state.shelves, key = { it.key }, contentType = { "shelf" }) { shelf ->
                        TvTileRow(shelf.shelf, memory, onClick = { actions.tile(shelf, it) })
                    }
                }
            }
        }
    }
}

/** Biblioteca vacía: qué aparecerá aquí y dónde iniciar sesión para ver las playlists de una cuenta. */
@Composable
private fun EmptyLibrary(actions: TvLibraryActions, memory: TvFocusMemory) {
    val colors = OndaraTheme.colors
    Box(Modifier.fillMaxWidth().padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal, top = 24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 620.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(88.dp).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
                Icon(OndaraIcons.Library, contentDescription = null, tint = colors.accent, size = 40.dp)
            }
            Spacer(Modifier.height(24.dp))
            Text("Tu biblioteca está vacía", style = TvTheme.type.title, color = colors.onBackground, textAlign = TextAlign.Center)
            Spacer(Modifier.height(10.dp))
            Text(
                "Aquí verás tus favoritas, lo que guardes y lo que escuches en este televisor. Para ver las playlists de " +
                    "tu cuenta de YouTube Music o Spotify, inicia sesión en Ajustes › Cuentas.",
                style = TvTheme.type.body,
                color = colors.onMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(28.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvButton(
                    "Buscar música",
                    { actions.navigate(TvRoutes.SEARCH) },
                    Modifier.rememberFocus(memory, EMPTY_SEARCH_KEY),
                    icon = OndaraIcons.Search,
                )
                TvButton("Abrir Ajustes", { actions.navigate(TvRoutes.SETTINGS) }, Modifier.rememberFocus(memory, "library/settings"), icon = OndaraIcons.Settings)
            }
        }
    }
}
