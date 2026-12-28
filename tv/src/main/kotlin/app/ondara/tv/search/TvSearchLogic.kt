package app.ondara.tv.search

import androidx.compose.runtime.Immutable
import androidx.paging.LoadState
import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import app.ondara.core.domain.SearchQuery
import app.ondara.core.model.LiveSuggestions
import app.ondara.core.model.MusicItem
import app.ondara.core.model.SearchFilter
import app.ondara.tv.browse.TvTile
import app.ondara.tv.browse.TvTileShelf
import app.ondara.tv.browse.toTile
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

/** Tecla del teclado en pantalla. [span] = columnas que ocupa. */
@Immutable
sealed interface TvKey {
    val id: String
    val label: String
    val span: Int

    data class Char(val char: kotlin.Char) : TvKey {
        override val id get() = "key/$char"
        override val label get() = char.toString()
        override val span get() = 1
    }

    data object Space : TvKey {
        override val id = "key/space"
        override val label = "Espacio"
        override val span = 3
    }

    data object Delete : TvKey {
        override val id = "key/delete"
        override val label = "Borrar"
        override val span = 2
    }

    data object Clear : TvKey {
        override val id = "key/clear"
        override val label = "Limpiar"
        override val span = 2
    }

    data object Submit : TvKey {
        override val id = "key/submit"
        override val label = "Buscar"
        override val span = 3
    }
}

/** Posición de una tecla: fila y orden dentro de la fila. */
@Immutable
data class TvKeyPos(val row: Int, val index: Int)

enum class TvKeyMove { UP, DOWN, LEFT, RIGHT }

/**
 * Teclado de 10 columnas en orden alfabético (con Ñ), números y una fila de acciones. Moverse por él se resuelve por
 * índice (O(columnas) como mucho), no con la búsqueda geométrica de foco: mantener una flecha recorre la rejilla a
 * ritmo constante y nunca salta a otro sitio. `null` = la flecha sale del teclado (barra, sugerencias o resultados).
 */
object TvKeyboard {
    const val COLUMNS = 10

    val rows: List<List<TvKey>> = listOf("ABCDEFGHIJ", "KLMNÑOPQRS", "TUVWXYZ&'-", "1234567890").map { line ->
        line.map { TvKey.Char(it) }
    } + listOf(listOf(TvKey.Space, TvKey.Delete, TvKey.Clear, TvKey.Submit))

    val first = TvKeyPos(0, 0)

    fun key(pos: TvKeyPos): TvKey = rows[pos.row][pos.index]

    fun posOf(id: String): TvKeyPos? {
        rows.forEachIndexed { r, row -> row.forEachIndexed { i, key -> if (key.id == id) return TvKeyPos(r, i) } }
        return null
    }

    /** Columna en la que empieza la tecla. */
    fun column(pos: TvKeyPos): Int = rows[pos.row].take(pos.index).sumOf { it.span }

    /** Tecla de [row] que cubre [column] (la última si la fila es más corta). */
    fun at(row: Int, column: Int): TvKeyPos {
        var start = 0
        rows[row].forEachIndexed { i, key ->
            if (column < start + key.span) return TvKeyPos(row, i)
            start += key.span
        }
        return TvKeyPos(row, rows[row].lastIndex)
    }

    fun move(pos: TvKeyPos, move: TvKeyMove): TvKeyPos? = when (move) {
        TvKeyMove.LEFT -> if (pos.index > 0) pos.copy(index = pos.index - 1) else null
        TvKeyMove.RIGHT -> if (pos.index < rows[pos.row].lastIndex) pos.copy(index = pos.index + 1) else null
        TvKeyMove.UP -> if (pos.row > 0) at(pos.row - 1, column(pos)) else null
        TvKeyMove.DOWN -> if (pos.row < rows.lastIndex) at(pos.row + 1, column(pos)) else null
    }
}

/** Edición de la consulta. Pura (se prueba en la JVM). */
object TvQueryEditor {
    const val MAX_LENGTH = 80

    /** Aplica una tecla de texto; [TvKey.Submit] no cambia el texto. */
    fun apply(query: String, key: TvKey): String = when (key) {
        is TvKey.Char -> type(query, key.char)
        TvKey.Space -> space(query)
        TvKey.Delete -> query.dropLast(1)
        TvKey.Clear -> ""
        TvKey.Submit -> query
    }

    fun type(query: String, char: Char): String =
        if (query.length >= MAX_LENGTH) query else query + char.lowercaseChar()

    /** Sin espacio inicial ni dos seguidos. */
    fun space(query: String): String =
        if (query.isEmpty() || query.endsWith(' ') || query.length >= MAX_LENGTH) query else "$query "

    /** Texto que llega de fuera (teléfono, voz): una línea, espacios colapsados y con tope. */
    fun external(text: String): String = SearchQuery.collapse(text.replace('\n', ' ')).take(MAX_LENGTH)
}

/** Las filas de resultados, en el orden en que se muestran, con el filtro de búsqueda de cada una. */
enum class TvResultKind(val title: String, val filter: SearchFilter, val wide: Boolean = false) {
    SONGS("Canciones", SearchFilter.SONGS),
    VIDEOS("Videos", SearchFilter.VIDEOS, wide = true),
    ALBUMS("Álbumes", SearchFilter.ALBUMS),
    ARTISTS("Artistas", SearchFilter.ARTISTS),
    PLAYLISTS("Playlists", SearchFilter.PLAYLISTS),
    ;

    fun accepts(item: MusicItem): Boolean = when (this) {
        SONGS, VIDEOS -> item is MusicItem.SongItem
        ALBUMS -> item is MusicItem.AlbumItem
        ARTISTS -> item is MusicItem.ArtistItem
        PLAYLISTS -> item is MusicItem.PlaylistItem
    }
}

/** Estado de carga de una fila. */
sealed interface TvRowLoad {
    data object Loading : TvRowLoad
    data class Done(val items: List<MusicItem>) : TvRowLoad
    data object Failed : TvRowLoad
}

/** Hueco de la lista de resultados: una fila lista o su esqueleto mientras llega. */
@Immutable
sealed interface TvResultSlot {
    val key: String

    data class Ready(val shelf: TvTileShelf) : TvResultSlot {
        override val key get() = shelf.key
    }

    data class Pending(val kind: TvResultKind) : TvResultSlot {
        override val key get() = "pending-" + kind.name
    }
}

@Immutable
data class TvSearchResults(
    val slots: List<TvResultSlot> = emptyList(),
    /** Todas las filas fallaron: error con Reintentar. */
    val failed: Boolean = false,
    /** Todo terminó y no hay nada. */
    val empty: Boolean = false,
) {
    val loading: Boolean get() = slots.any { it is TvResultSlot.Pending }

    companion object {
        const val ROW_MAX = 20

        /**
         * Agrupa las cargas por fila, en el orden de [TvResultKind]: sin repetidos, solo el tipo de cada fila y con
         * tope. Las filas vacías o fallidas no se muestran. O(n) en el total de resultados.
         */
        fun build(loads: Map<TvResultKind, TvRowLoad>): TvSearchResults {
            val slots = TvResultKind.entries.mapNotNull { kind ->
                when (val load = loads[kind]) {
                    null, TvRowLoad.Failed -> null
                    TvRowLoad.Loading -> TvResultSlot.Pending(kind)
                    is TvRowLoad.Done -> load.items.asSequence()
                        .filter(kind::accepts)
                        .distinctBy { it.key }
                        .take(ROW_MAX)
                        .map { it.toTile(wide = kind.wide) }
                        .toList()
                        .takeIf { it.isNotEmpty() }
                        ?.let { TvResultSlot.Ready(TvTileShelf("result-" + kind.name, kind.title, it)) }
                }
            }
            val finished = loads.isNotEmpty() && loads.values.none { it is TvRowLoad.Loading }
            val failed = finished && loads.values.all { it is TvRowLoad.Failed }
            return TvSearchResults(slots, failed = failed, empty = finished && !failed && slots.isEmpty())
        }
    }
}

/** Lo que muestra Buscar además del teclado. Cambia al llegar datos, no con cada tecla. */
@Immutable
data class TvSearchPanel(
    /** Consulta (normalizada) a la que corresponden [suggestions] y [matches]; vacía = no se está escribiendo. */
    val typed: String = "",
    val suggestions: List<String> = emptyList(),
    val matches: List<TvTile> = emptyList(),
    val history: List<String> = emptyList(),
    val recent: List<TvTile> = emptyList(),
    /** Consulta enviada; `null` = todavía no se buscó (se ven sugerencias o lo reciente). */
    val submitted: String? = null,
    val results: TvSearchResults = TvSearchResults(),
) {
    val showingHistory: Boolean get() = typed.isEmpty()
    val sideList: List<String> get() = if (showingHistory) history else suggestions

    companion object {
        const val SIDE_MAX = 6
        const val MATCHES_MAX = 10
    }
}

/** Sugerencias en vivo de una consulta escrita. */
@Immutable
data class TvLive(val query: String = "", val suggestions: LiveSuggestions = LiveSuggestions())

const val LIVE_DEBOUNCE_MS = 250L

/**
 * Sugerencias mientras se escribe: espacios colapsados → sin repetir la consulta normalizada → espera [debounceMs] sin
 * teclas (vaciar es inmediato) → `mapLatest` cancela la petición anterior. Una tecla no toca la red; un fallo deja la
 * lista vacía. O(n) por consulta en su longitud.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
fun liveSuggestions(
    queries: Flow<String>,
    debounceMs: Long = LIVE_DEBOUNCE_MS,
    fetch: suspend (String) -> LiveSuggestions,
): Flow<TvLive> = queries
    .map(SearchQuery::collapse)
    .distinctUntilChanged { a, b -> SearchQuery.normalize(a) == SearchQuery.normalize(b) }
    .debounce { if (it.isEmpty()) 0L else debounceMs }
    .mapLatest { q ->
        if (q.isEmpty()) {
            TvLive()
        } else {
            val found = try {
                fetch(q)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                LiveSuggestions()
            }
            TvLive(q, found)
        }
    }

/**
 * Primera página de una búsqueda paginada, sin `paging-compose`: un `PagingDataPresenter` mínimo recibe la primera
 * carga y se cancela. Lanza la excepción de la fuente si la carga falla. Una sola petición a la red por llamada.
 */
suspend fun <T : Any> firstPage(source: Flow<PagingData<T>>, timeoutMs: Long = FIRST_PAGE_TIMEOUT_MS): List<T> = withTimeout(timeoutMs) {
    coroutineScope {
        val page = CompletableDeferred<List<T>>()
        val presenter = object : PagingDataPresenter<T>(EmptyCoroutineContext) {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<T>) {
                if (event is PagingDataEvent.Refresh) {
                    // `getItem` cuenta solo los datos cargados (sin los huecos de marcador de posición).
                    val list = event.newList
                    page.complete(List(list.dataCount) { list.getItem(it) })
                }
            }
        }
        val collector = launch { presenter.collectFrom(source.first()) }
        val errors = launch {
            val error = presenter.loadStateFlow.filterNotNull().first { it.refresh is LoadState.Error }.refresh as LoadState.Error
            page.completeExceptionally(error.error)
        }
        try {
            page.await()
        } finally {
            collector.cancel()
            errors.cancel()
        }
    }
}

private const val FIRST_PAGE_TIMEOUT_MS = 20_000L
