package app.ondara.tv.browse

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.PlaylistSource
import app.ondara.tv.home.artworkUrl
import app.ondara.tv.home.subtitle
import app.ondara.tv.home.title

/**
 * Tarjeta de una fila de Buscar, Biblioteca o un detalle: el elemento y el texto ya resuelto (la Biblioteca cambia el
 * subtítulo de las playlists por su origen). [wide] = vídeo, tarjeta 16:9.
 */
@Immutable
data class TvTile(
    val item: MusicItem,
    val title: String,
    val subtitle: String?,
    val artworkUrl: String?,
    val wide: Boolean = false,
) {
    val key: String get() = item.key
    val round: Boolean get() = item is MusicItem.ArtistItem
}

fun MusicItem.toTile(subtitle: String? = this.subtitle, wide: Boolean = false) = TvTile(this, title, subtitle, artworkUrl, wide)

/** Fila de tarjetas con clave estable. */
@Immutable
data class TvTileShelf(val key: String, val title: String, val tiles: List<TvTile>, val subtitle: String? = null)

val MusicItem.isVideo: Boolean
    get() = this is MusicItem.SongItem && (song.videoType == MusicVideoType.OFFICIAL_VIDEO || song.videoType == MusicVideoType.USER_VIDEO)

/** Origen legible de una playlist de la biblioteca. */
val PlaylistSource.label: String
    get() = when (this) {
        PlaylistSource.ONDARA -> "Ondara"
        PlaylistSource.YOUTUBE -> "YouTube Music"
        PlaylistSource.SPOTIFY -> "Spotify"
    }

enum class TvDetailKind(val label: String) { ALBUM("Álbum"), PLAYLIST("Playlist"), ARTIST("Artista") }

/**
 * Lo que se abre al pulsar OK en un álbum, una playlist o un artista. Lleva título y portada para pintar la cabecera
 * al instante, antes de que llegue el resto. [local] = playlist guardada en este televisor (también los espejos de
 * YouTube Music y Spotify): se lee de la base de datos, no del catálogo.
 */
@Immutable
data class TvDetailRef(
    val kind: TvDetailKind,
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val local: Boolean = false,
    val source: PlaylistSource? = null,
) {
    val key: String get() = kind.name + ":" + id
}

/** `null` para canciones y vídeos: esos se reproducen, no se abren. */
fun MusicItem.detailRef(): TvDetailRef? = when (this) {
    is MusicItem.SongItem -> null
    is MusicItem.AlbumItem -> TvDetailRef(TvDetailKind.ALBUM, album.id, album.title, subtitle, album.thumbnailUrl)
    is MusicItem.ArtistItem -> TvDetailRef(TvDetailKind.ARTIST, artist.id, artist.name, artist.subscribers, artist.thumbnailUrl)
    is MusicItem.PlaylistItem -> TvDetailRef(
        TvDetailKind.PLAYLIST,
        playlist.id,
        playlist.title,
        playlist.author,
        playlist.thumbnailUrl ?: playlist.artworkUrls.firstOrNull(),
        local = playlist.isLocal,
        source = playlist.source.takeIf { playlist.isLocal },
    )
}

/**
 * Pila de detalles abiertos dentro de una pantalla (Buscar o Biblioteca): un artista puede abrir un álbum, y Atrás
 * vuelve al anterior. Se guarda con `rememberSaveable` (sobrevive al cambiar de destino en la barra) y tiene un tope:
 * al pasar de [MAX_DEPTH] se olvida el más antiguo. Push y pop son O(1).
 */
@Stable
class TvBrowseStack internal constructor(initial: List<TvDetailRef>) {
    val entries = mutableStateListOf<TvDetailRef>().apply { addAll(initial) }

    val top: TvDetailRef? get() = entries.lastOrNull()

    /** Clave del nivel visible: cada nivel guarda su propio estado (lista, foco). */
    val levelKey: String get() = top?.let { "d${entries.size}:${it.key}" } ?: ROOT

    fun push(ref: TvDetailRef) {
        if (top?.key == ref.key) return
        if (entries.size >= MAX_DEPTH) entries.removeAt(0)
        entries.add(ref)
    }

    /** @return la clave del nivel que se cerró, o `null` si ya estaba en la raíz. */
    fun pop(): String? {
        if (entries.isEmpty()) return null
        val key = levelKey
        entries.removeAt(entries.lastIndex)
        return key
    }

    companion object {
        const val ROOT = "root"
        const val MAX_DEPTH = 6
        private const val FIELDS = 7

        val Saver: Saver<TvBrowseStack, ArrayList<String>> = Saver(
            save = { stack ->
                ArrayList<String>(stack.entries.size * FIELDS).apply {
                    stack.entries.forEach { r ->
                        add(r.kind.name)
                        add(r.id)
                        add(r.title)
                        add(r.subtitle.orEmpty())
                        add(r.artworkUrl.orEmpty())
                        add(r.local.toString())
                        add(r.source?.name.orEmpty())
                    }
                }
            },
            restore = { flat ->
                TvBrowseStack(
                    flat.chunked(FIELDS).mapNotNull { f ->
                        if (f.size < FIELDS) return@mapNotNull null
                        TvDetailRef(
                            kind = TvDetailKind.valueOf(f[0]),
                            id = f[1],
                            title = f[2],
                            subtitle = f[3].ifEmpty { null },
                            artworkUrl = f[4].ifEmpty { null },
                            local = f[5].toBoolean(),
                            source = f[6].ifEmpty { null }?.let(PlaylistSource::valueOf),
                        )
                    },
                )
            },
        )
    }
}
