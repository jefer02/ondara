package app.ondara.tv.browse

import app.ondara.core.domain.Resource
import app.ondara.core.model.Album
import app.ondara.core.model.AlbumPage
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistPage
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.SavedItem
import app.ondara.core.model.Song
import app.ondara.tv.library.TvLibraryState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TvBrowseLogicTest {
    private fun song(i: Int, video: Boolean = false) = Song(
        "s$i", "Canción $i", listOf(ArtistRef("a", "Aurora")), durationSec = 200,
        videoType = if (video) MusicVideoType.OFFICIAL_VIDEO else MusicVideoType.SONG,
    )

    private val album = Album("al1", "Mar abierto", listOf(ArtistRef("a", "Aurora")), year = 2024, thumbnailUrl = "https://x/a.jpg")
    private val artist = Artist("ar1", "Aurora", "https://x/r.jpg", subscribers = "1,2 M suscriptores")

    // ---- Pila de detalles ----

    @Test fun laPilaAbreCierraYTieneTope() {
        val stack = TvBrowseStack(emptyList())
        assertEquals(TvBrowseStack.ROOT, stack.levelKey)
        assertNull(stack.pop())
        val a = MusicItem.ArtistItem(artist).detailRef()!!
        val b = MusicItem.AlbumItem(album).detailRef()!!
        stack.push(a)
        stack.push(a)
        assertEquals(1, stack.entries.size, "abrir dos veces lo mismo no apila")
        stack.push(b)
        assertEquals(b, stack.top)
        val closed = stack.pop()
        assertEquals("d2:" + b.key, closed)
        assertEquals(a, stack.top)
        repeat(TvBrowseStack.MAX_DEPTH + 3) { stack.push(b.copy(id = "al$it")) }
        assertEquals(TvBrowseStack.MAX_DEPTH, stack.entries.size, "se olvida el más antiguo")
    }

    @Test fun laPilaSeGuardaYSeRestaura() {
        val refs = listOf(
            MusicItem.PlaylistItem(Playlist("p1", "Mía", isLocal = true, source = PlaylistSource.SPOTIFY)).detailRef()!!,
            MusicItem.AlbumItem(album).detailRef()!!,
            MusicItem.ArtistItem(Artist("ar2", "Sin foto")).detailRef()!!,
        )
        val stack = TvBrowseStack(refs)
        val saved = with(TvBrowseStack.Saver) { androidx.compose.runtime.saveable.SaverScope { true }.save(stack) }!!
        val restored = TvBrowseStack.Saver.restore(saved)!!
        assertEquals(refs, restored.entries.toList())
    }

    @Test fun cancionesSeReproducenYElRestoSeAbre() {
        assertNull(MusicItem.SongItem(song(1)).detailRef())
        val playlist = MusicItem.PlaylistItem(Playlist("p", "Mix", isLocal = true, source = PlaylistSource.YOUTUBE)).detailRef()!!
        assertTrue(playlist.local)
        assertEquals(PlaylistSource.YOUTUBE, playlist.source)
        val remote = MusicItem.PlaylistItem(Playlist("VL1", "Éxitos")).detailRef()!!
        assertFalse(remote.local)
        assertNull(remote.source)
    }

    // ---- Estados del detalle ----

    @Test fun detalleDeAlbumNumeradoConDatos() {
        val ref = MusicItem.AlbumItem(album).detailRef()!!
        val state = TvDetailState.album(ref, AlbumPage(album, List(12) { song(it) }))
        assertTrue(state.numbered)
        assertEquals("Aurora · 2024 · 12 canciones", state.subtitle)
        assertEquals("ÁLBUM", state.label)
        assertTrue(state.canPlay)
        assertFalse(state.empty)
    }

    @Test fun detalleDeArtistaConPopularesYFilas() {
        val ref = MusicItem.ArtistItem(artist).detailRef()!!
        val page = ArtistPage(
            artist,
            topSongs = List(15) { song(it % 12) },
            shelves = listOf(
                HomeShelf("Álbumes", items = listOf(MusicItem.AlbumItem(album))),
                HomeShelf("Vacía", items = emptyList()),
                HomeShelf("Videos", items = listOf(MusicItem.SongItem(song(40, video = true)))),
            ),
        )
        val state = TvDetailState.artist(ref, page)
        assertEquals(TvDetailState.ARTIST_TOP_SONGS, state.songs.size)
        assertEquals(state.songs.map { it.id }.distinct(), state.songs.map { it.id }, "sin repetidas")
        assertEquals("Canciones populares", state.songsTitle)
        assertEquals(listOf("Álbumes", "Videos"), state.shelves.map { it.title })
        assertFalse(state.shelves[0].tiles.single().wide)
        assertTrue(state.shelves[1].tiles.single().wide)
        assertEquals("1,2 M suscriptores", state.subtitle)
    }

    @Test fun detalleCargandoFalloYVacio() {
        val ref = MusicItem.PlaylistItem(Playlist("p", "Vacía", isLocal = true)).detailRef()!!
        val loading = TvDetailState(ref)
        assertTrue(loading.canPlay, "Reproducir se puede pulsar mientras carga: empieza al llegar")
        assertFalse(loading.empty)
        val failed = TvDetailState.from(ref, Resource.Error<AlbumPage>("sin red")) { error("no hay datos") }
        assertTrue(failed.error)
        assertFalse(failed.canPlay)
        val cached = TvDetailState.from(ref, Resource.Error("sin red", AlbumPage(album, listOf(song(1))))) { TvDetailState.album(ref, it) }
        assertFalse(cached.error, "lo guardado sirve si la red falla")
        val empty = TvDetailState.localPlaylist(ref, Playlist("p", "Vacía", isLocal = true), emptyList())
        assertTrue(empty.empty)
        assertFalse(empty.canPlay)
        assertTrue(TvDetailState.localPlaylist(ref, null, emptyList()).error, "borrada mientras estaba abierta")
        assertEquals("PLAYLIST", empty.label)
        val mirror = MusicItem.PlaylistItem(Playlist("p2", "De Spotify", isLocal = true, source = PlaylistSource.SPOTIFY)).detailRef()!!
        assertEquals("PLAYLIST · SPOTIFY", TvDetailState(mirror).label)
    }

    @Test fun duraciones() {
        assertEquals("0:05", formatDuration(5))
        assertEquals("3:20", formatDuration(200))
        assertEquals("1:01:01", formatDuration(3661))
    }

    // ---- Biblioteca ----

    @Test fun bibliotecaEnElOrdenDelEncargoConOrigenDeLasPlaylists() {
        val state = TvLibraryState.build(
            favorites = List(3) { song(it) },
            playlists = listOf(
                Playlist("p1", "Mía", songCount = 4, isLocal = true),
                Playlist("p2", "De YouTube", songCount = 1, isLocal = true, source = PlaylistSource.YOUTUBE),
            ),
            saved = listOf(
                SavedItem(MusicItem.AlbumItem(album), addedAtMs = 1),
                SavedItem(MusicItem.ArtistItem(artist), addedAtMs = 2),
            ),
            history = listOf(song(1), song(1), song(2)),
            downloads = listOf(
                DownloadInfo(song(7), DownloadStatus.COMPLETED, 1f, AudioQuality.entries.first(), 10),
                DownloadInfo(song(8), DownloadStatus.DOWNLOADING, 0.5f, AudioQuality.entries.first(), 5),
            ),
        )
        assertEquals(
            listOf("Favoritas", "Tus playlists", "Álbumes guardados", "Artistas guardados", "Escuchado recientemente", "Descargas"),
            state.shelves.map { it.shelf.title },
        )
        val playlists = state.shelves[1].shelf
        assertEquals(listOf("Ondara · 4 canciones", "YouTube Music · 1 canción"), playlists.tiles.map { it.subtitle })
        assertNull(playlists.subtitle, "con una playlist de cuenta no hace falta la pista de Ajustes")
        assertEquals(List(3) { song(it) }, state.shelves[0].queue, "Favoritas suena como lista")
        assertNull(state.shelves[4].queue, "lo escuchado suena canción a canción")
        assertEquals(2, state.shelves[4].shelf.tiles.size, "sin repetidas")
        assertEquals(listOf("s:s7"), state.shelves[5].shelf.tiles.map { it.key }, "solo descargas terminadas")
    }

    @Test fun bibliotecaVaciaYSinCuentas() {
        val empty = TvLibraryState.build(emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        assertTrue(empty.empty)
        assertFalse(TvLibraryState().empty, "cargando no es vacía")
        val ondaraOnly = TvLibraryState.build(emptyList(), listOf(Playlist("p", "Mía", isLocal = true)), emptyList(), emptyList(), emptyList())
        assertEquals("Las de tu cuenta, en Ajustes › Cuentas", ondaraOnly.shelves.single().shelf.subtitle)
    }
}
