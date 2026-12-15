package app.ondara.feature.home

import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song

internal sealed interface HomeHeroPage {
    val key: String

    data object Random : HomeHeroPage { override val key = "azar" }
    data object Replay : HomeHeroPage { override val key = "replay" }
}

internal data class HomeFeature(
    val item: MusicItem,
    val shelf: HomeShelf,
    val covers: List<String>,
    val resume: Boolean = false,
) : HomeHeroPage {
    override val key: String get() = item.key
    val cover: String? get() = covers.firstOrNull()
}

private val VideoThumbnail = Regex("""^https?://(?:i\d?\.ytimg\.com|img\.youtube\.com)/vi(?:_webp)?/([^/]+)/""", RegexOption.IGNORE_CASE)
private val GoogleThumbnail = Regex("""^https?://[\w.-]+\.(?:googleusercontent|ggpht)\.com/""", RegexOption.IGNORE_CASE)
private val ThumbnailSize = Regex("""=[wsh]\d+[^/]*$""")

/** Solo para comparar. Coil recibe la URL original, incluidos sus parámetros de acceso. */
internal fun heroArtworkKey(url: String): String {
    VideoThumbnail.find(url)?.let { return "youtube:" + it.groupValues[1] }
    if (!GoogleThumbnail.containsMatchIn(url)) return url
    return url.substringBefore('?').substringBefore('#').replace(ThumbnailSize, "")
}

internal fun replayCovers(songs: List<Song>): List<String> = songs.asSequence()
    .mapNotNull { it.thumbnailUrl?.takeIf(String::isNotBlank) }
    .distinctBy(::heroArtworkKey).take(4).toList()

private fun MusicItem.heroCover(): String? = when (this) {
    is MusicItem.SongItem -> song.thumbnailUrl
    is MusicItem.AlbumItem -> album.thumbnailUrl
    is MusicItem.ArtistItem -> artist.thumbnailUrl
    is MusicItem.PlaylistItem -> playlist.thumbnailUrl?.takeIf(String::isNotBlank)
        ?: playlist.artworkUrls.firstOrNull(String::isNotBlank)
}?.takeIf(String::isNotBlank)

private class Candidate(val item: MusicItem, val shelf: HomeShelf, val cover: String) {
    val imageKey = heroArtworkKey(cover)
    val albumId = when (item) {
        is MusicItem.SongItem -> item.song.album?.id
        is MusicItem.AlbumItem -> item.album.id
        else -> null
    }
    val artists = when (item) {
        is MusicItem.SongItem -> item.song.artists
        is MusicItem.AlbumItem -> item.album.artists
        is MusicItem.ArtistItem -> listOf(ArtistRef(item.artist.id, item.artist.name))
        is MusicItem.PlaylistItem -> emptyList()
    }

    fun relatedTo(other: Candidate): Boolean =
        (albumId != null && albumId == other.albumId) || artists.any { artist ->
            other.artists.any {
                if (artist.id != null && it.id != null) artist.id == it.id else artist.name.equals(it.name, ignoreCase = true)
            }
        }
}

/** O(n) por destacado. Las fotos propias de la lista y del álbum o artista tienen prioridad. */
private fun Candidate.mosaic(catalog: List<Candidate>, previous: Set<String>, limit: Int): Map<String, String> {
    val covers = linkedMapOf(imageKey to cover)
    val playlist = (item as? MusicItem.PlaylistItem)?.playlist
    val tracks = playlist?.artworkUrls.orEmpty().asSequence().filter(String::isNotBlank).map { heroArtworkKey(it) to it }
    val start = item.key.hashCode().mod(catalog.size)
    val rotated = catalog.indices.asSequence().map { catalog[(start + it) % catalog.size] }
    val fresh = rotated.filter { it.imageKey !in previous }
    val candidates = fresh.filter { relatedTo(it) } + rotated.filter { relatedTo(it) } + fresh + rotated
    for ((key, url) in tracks + candidates.map { it.imageKey to it.cover }) {
        if (key in covers) continue
        // Si ya estaba completo pero era idéntico al anterior, sustituye la última secundaria.
        if (covers.size == limit) covers.remove(covers.keys.last())
        covers[key] = url
        if (covers.size == limit && covers.keys != previous) break
    }
    // Con pocos recursos, omitir la última secundaria evita repetir el conjunto en otro orden.
    if (covers.size > 1 && covers.keys == previous) covers.remove(covers.keys.last())
    return covers
}

/** O(n) en tiempo y espacio para un máximo de doce páginas. Se calcula al cambiar los datos de Inicio. */
internal fun featuredSelections(state: HomeUiState, minimal: Boolean = false): List<HomeFeature> {
    val shelves = state.shelves + listOf(
        HomeShelf("Novedades", items = state.catalogReleases),
        HomeShelf("Escuchado recientemente", items = state.recent),
        HomeShelf("Hecho para ti", items = state.personal.mixes.map(MusicItem::PlaylistItem)),
    )
    val catalog = shelves.flatMap { shelf ->
        shelf.items.mapNotNull { item -> item.heroCover()?.let { Candidate(item, shelf, it) } }
    }.distinctBy { it.item.key }
    val current = state.heroSong?.let { song ->
        val item = MusicItem.SongItem(song)
        val cover = item.heroCover() ?: catalog.firstOrNull { it.item.key == item.key }?.cover
        HomeFeature(item, HomeShelf("Escuchado recientemente", items = listOf(item)), listOfNotNull(cover), resume = true)
    }
    val varied = catalog.distinctBy { it.item::class }
    val selected = (varied + catalog).distinctBy { it.item.key }.filterNot { it.item.key == current?.key }
    var previous = emptySet<String>()
    return listOfNotNull(current) + selected.take(if (current == null) 12 else 11).map { candidate ->
        val covers = candidate.mosaic(catalog, previous, limit = if (minimal) 6 else 8)
        previous = covers.keys
        HomeFeature(candidate.item, candidate.shelf, covers.values.toList())
    }
}
