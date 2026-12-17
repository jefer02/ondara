package app.ondara.feature.home

import app.ondara.core.model.Album
import app.ondara.core.model.AlbumRef
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HomeHeroArtworkTest {
    private val small = "https://lh3.googleusercontent.com/art=w120-h120-l90-rj"
    private val large = "https://lh3.googleusercontent.com/art=w544-h544?token=xyz"
    private val video = "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg?sqp=abc"
    private val webp = "https://i2.ytimg.com/vi_webp/abcdefghijk/maxresdefault.webp"

    private fun state(items: List<MusicItem>) = HomeUiState(shelves = listOf(HomeShelf("Inicio", items = items)))

    private fun song(id: String, cover: String = id) = MusicItem.SongItem(Song(id, id, thumbnailUrl = cover))

    @Test
    fun `cada tipo conserva su portada y prioriza las imagenes relacionadas`() {
        val track = MusicItem.SongItem(Song("s", "Tema", listOf(ArtistRef("r", "Artista")), AlbumRef("a", "Disco"), thumbnailUrl = "tema"))
        val album = MusicItem.AlbumItem(Album("a", "Disco", thumbnailUrl = "disco"))
        val artist = MusicItem.ArtistItem(Artist("r", "Artista", thumbnailUrl = "foto"))
        val playlist = MusicItem.PlaylistItem(Playlist("p", "Lista", thumbnailUrl = "lista", artworkUrls = listOf("uno", "dos")))
        val mix = MusicItem.PlaylistItem(Playlist("m", "Mix", artworkUrls = listOf("", small, large, video, webp)))
        val items = listOf(track, album, artist, playlist, mix) + List(20) { song("otra-$it") }
        val pages = featuredSelections(state(items)).associateBy { it.item }
        assertEquals("tema", pages.getValue(track).cover)
        assertEquals(setOf("disco", "foto"), pages.getValue(track).covers.drop(1).take(2).toSet())
        assertEquals(listOf("disco", "tema"), pages.getValue(album).covers.take(2))
        assertEquals(listOf("foto", "tema"), pages.getValue(artist).covers.take(2))
        assertEquals(listOf("lista", "uno", "dos"), pages.getValue(playlist).covers.take(3))
        assertEquals(listOf(small, video), pages.getValue(mix).covers.take(2))
    }

    @Test
    fun `varian los conjuntos consecutivos aun con pocas portadas y sin cambiar al recomponer`() {
        for (count in listOf(2, 3, 6, 8, 24)) {
            val state = state(List(count) { song("tema-$it") })
            for (minimal in listOf(false, true)) {
                val pages = featuredSelections(state, minimal)
                assertEquals(pages, featuredSelections(state, minimal))
                assertEquals(minOf(count, 12), pages.size)
                for (page in pages) {
                    assertEquals((page.item as MusicItem.SongItem).song.thumbnailUrl, page.cover)
                    assertEquals(page.covers.size, page.covers.map(::heroArtworkKey).toSet().size)
                    assertTrue(page.covers.size <= minOf(count, if (minimal) 6 else 8))
                }
                pages.zipWithNext().forEach { (a, b) ->
                    assertNotEquals(a.covers.toSet(), b.covers.toSet())
                    if (count == 24) assertTrue(b.covers.drop(1).none { it in a.covers })
                }
            }
        }
    }

    @Test
    fun `una unica imagen no se repite aunque cambie la resolucion`() {
        val pages = featuredSelections(state(listOf(song("a", small), song("b", large), song("c", " "))))
        assertEquals(listOf(listOf(small), listOf(large)), pages.map { it.covers })
        assertEquals(heroArtworkKey(video), heroArtworkKey(webp))
        assertNotEquals(heroArtworkKey(video), heroArtworkKey(video.replace("abcdefghijk", "ABCDEFGHIJK")))
        assertNotEquals(heroArtworkKey("content://art?id=1"), heroArtworkKey("content://art?id=2"))
    }

    @Test
    fun `Replay filtra variantes y conserva las URLs originales`() {
        val songs = listOf("", large, small, video, webp, "x", "y", "z").mapIndexed { index, url -> song("$index", url).song }
        assertEquals(listOf(large, video, "x", "y"), replayCovers(songs))
    }

    @Test
    fun `continuar recupera la portada del mismo tema sin duplicar la pagina`() {
        val current = Song("a", "Tema")
        val pages = featuredSelections(state(listOf(song("a", video), song("b"))).copy(nowPlaying = current))
        assertTrue(pages.first().resume)
        assertEquals(listOf(video), pages.first().covers)
        assertEquals(listOf("s:a", "s:b"), pages.map { it.key })
    }
}
