package app.ondara.tv.videos

import androidx.compose.runtime.Immutable
import app.ondara.core.domain.Resource
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Song

/** Una fila de la pantalla Videos. [key] es estable entre cargas (las filas no cambian de clave al refrescar). */
@Immutable
data class TvVideoRow(val key: String, val title: String, val videos: List<Song>, val subtitle: String? = null)

@Immutable
data class TvVideosState(
    val loading: Boolean = true,
    /** Sin nada que mostrar y sin red: mensaje con «Reintentar». */
    val error: String? = null,
    /** El vídeo del cartel y la fila de la que sale (su cola al reproducirlo). */
    val featured: Song? = null,
    val featuredRow: TvVideoRow? = null,
    val rows: List<TvVideoRow> = emptyList(),
)

/** Vídeos de los artistas que más escuchas: [loading] mientras se piden, [artists] para el subtítulo de la fila. */
@Immutable
data class ArtistVideos(val loading: Boolean = false, val artists: List<String> = emptyList(), val videos: List<Song> = emptyList()) {
    companion object {
        val None = ArtistVideos()
    }
}

/**
 * Construcción de la pantalla Videos sin Android (se prueba en la JVM). Solo usa datos reales del catálogo:
 *
 * 1. «Videos para ti»: los vídeos musicales sueltos del Inicio de YouTube Music (y de Novedades) que no vienen en una
 *    estantería de vídeos.
 * 2. Estanterías de vídeos del Inicio y de Novedades (las que son vídeos en su mayoría: «Nuevos videos musicales»,
 *    tendencias, listas de vídeos…), con el título que da el catálogo.
 * 3. «Videos de tus artistas».
 * 4. «En vivo y conciertos».
 *
 * Un vídeo aparece una sola vez (la primera fila gana) y una fila con menos de [MIN_ROW] vídeos tras quitar repetidos
 * no se muestra. O(n) sobre todos los elementos recibidos.
 */
object TvVideoRows {
    const val ROW_MAX = 20
    const val MIN_ROW = 3
    const val MAX_ROWS = 7

    /** Estanterías del catálogo que pasan a ser filas propias, como mucho. */
    const val CATALOG_ROWS = 4

    /** Una estantería es «de vídeos» si al menos la mitad son vídeos musicales y hay [MIN_SHELF_VIDEOS] o más. */
    const val MIN_SHELF_VIDEOS = 4

    const val FOR_YOU = "Videos para ti"
    const val ARTISTS = "Videos de tus artistas"
    const val LIVE = "En vivo y conciertos"

    fun build(home: Resource<HomeFeed>, news: Resource<List<HomeShelf>>, artists: ArtistVideos, live: Resource<List<Song>>): TvVideosState {
        val homeShelves = home.dataOrCached()?.shelves.orEmpty()
        val newsShelves = news.dataOrCached().orEmpty()
        val loose = mutableListOf<Song>()
        val catalogRows = mutableListOf<TvVideoRow>()
        (homeShelves.map { "home" to it } + newsShelves.map { "news" to it }).forEach { (source, shelf) ->
            val videos = shelf.videos()
            if (isVideoShelf(shelf, videos.size)) {
                if (catalogRows.none { it.title.equals(shelf.title, ignoreCase = true) }) {
                    catalogRows += TvVideoRow("$source/${shelf.title.lowercase()}", shelf.title, videos)
                }
            } else {
                loose += videos
            }
        }
        val candidates = buildList {
            add(TvVideoRow("for-you", FOR_YOU, loose))
            addAll(catalogRows.take(CATALOG_ROWS))
            if (artists.videos.isNotEmpty()) add(TvVideoRow("artists", ARTISTS, artists.videos, artists.artists.joinToString(", ").ifBlank { null }))
            live.dataOrCached()?.let { add(TvVideoRow("live", LIVE, it.mapNotNull(Song::asSearchedVideo))) }
        }
        val rows = dedupe(candidates).take(MAX_ROWS)
        val featuredRow = rows.firstOrNull()
        val featured = featuredRow?.videos?.let { videos -> videos.firstOrNull { it.videoType == MusicVideoType.OFFICIAL_VIDEO } ?: videos.first() }
        val pending = home is Resource.Loading || news is Resource.Loading || live is Resource.Loading || artists.loading
        val failed = home is Resource.Error && news is Resource.Error
        return TvVideosState(
            loading = rows.isEmpty() && pending && !failed,
            error = if (rows.isEmpty() && failed) (home as Resource.Error).message else null,
            featured = featured,
            featuredRow = featuredRow,
            rows = rows,
        )
    }

    /** Quita los vídeos ya vistos en una fila anterior, recorta a [ROW_MAX] y descarta las filas cortas. O(n). */
    fun dedupe(rows: List<TvVideoRow>): List<TvVideoRow> {
        val seen = HashSet<String>()
        return rows.mapNotNull { row ->
            val videos = row.videos.filter { seen.add(it.id) }.take(ROW_MAX)
            // Lo que no se muestra no cuenta como visto: puede ir en una fila posterior.
            if (videos.size < MIN_ROW) {
                videos.forEach { seen.remove(it.id) }
                null
            } else {
                row.copy(videos = videos)
            }
        }
    }

    fun isVideoShelf(shelf: HomeShelf, videos: Int): Boolean =
        shelf.title.isNotBlank() && videos >= MIN_SHELF_VIDEOS && videos * 2 >= shelf.items.size

    private fun HomeShelf.videos(): List<Song> =
        items.mapNotNull { (it as? MusicItem.SongItem)?.song?.takeIf { song -> !song.isLocal && song.isMusicVideo() } }
}

/**
 * Artistas cuyos vídeos se buscan: los más escuchados en el historial (por su primer artista) y los guardados, que suman
 * [SAVED_BONUS] escuchas. Empate: el más reciente primero. Sin locales ni nombres vacíos. O(h + s).
 */
fun favoriteArtists(history: List<Song>, saved: List<ArtistRef>, limit: Int): List<ArtistRef> {
    data class Score(val ref: ArtistRef, var plays: Int, val firstSeen: Int)
    val scores = LinkedHashMap<String, Score>()
    fun add(ref: ArtistRef, weight: Int, order: Int) {
        val name = ref.name.trim()
        if (name.isEmpty()) return
        val score = scores.getOrPut(name.lowercase()) { Score(ref.copy(name = name), 0, order) }
        score.plays += weight
        // Si el historial no traía el id del artista y lo guardado sí, se conserva el id.
        if (score.ref.id == null && ref.id != null) scores[name.lowercase()] = score.copy(ref = score.ref.copy(id = ref.id))
    }
    history.forEachIndexed { i, song -> if (!song.isLocal) song.artists.firstOrNull()?.let { add(it, 1, i) } }
    saved.forEachIndexed { i, ref -> add(ref, SAVED_BONUS, history.size + i) }
    return scores.values.sortedWith(compareByDescending<Score> { it.plays }.thenBy { it.firstSeen }).take(limit).map { it.ref }
}

const val SAVED_BONUS = 3

/** Mezcla las listas por turnos (uno de cada artista) para que la fila no sean cuatro vídeos seguidos del mismo. O(n). */
fun <T> interleave(lists: List<List<T>>): List<T> {
    val out = ArrayList<T>(lists.sumOf { it.size })
    val longest = lists.maxOfOrNull { it.size } ?: 0
    for (i in 0 until longest) lists.forEach { list -> list.getOrNull(i)?.let(out::add) }
    return out
}

/**
 * Vídeos de un artista entre los resultados de la búsqueda de vídeos: solo los que lo nombran como artista (o en el
 * título, para los vídeos subidos por otros). O(n).
 */
fun videosByArtist(results: List<Song>, artist: String): List<Song> {
    val name = artist.trim()
    if (name.isEmpty()) return emptyList()
    return results.mapNotNull(Song::asSearchedVideo).filter { song ->
        song.artists.any { it.name.equals(name, ignoreCase = true) } || song.title.contains(name, ignoreCase = true)
    }
}

/**
 * Un resultado de la búsqueda de **vídeos** es un vídeo aunque el catálogo no diga de qué tipo: se marca como vídeo
 * (de usuario, sin presumir que sea oficial) para que el reproductor muestre ese mismo vídeo en vez de buscar otro.
 * Una pista de solo audio (`SONG`) o un pódcast no es un vídeo y se descarta.
 */
fun Song.asSearchedVideo(): Song? = when (videoType) {
    MusicVideoType.OFFICIAL_VIDEO, MusicVideoType.USER_VIDEO -> this
    MusicVideoType.UNKNOWN -> copy(videoType = MusicVideoType.USER_VIDEO).takeIf { !isLocal }
    MusicVideoType.SONG, MusicVideoType.PODCAST -> null
}

private fun <T> Resource<T>.dataOrCached(): T? = when (this) {
    is Resource.Success -> data
    is Resource.Error -> cached
    Resource.Loading -> null
}
