package app.ondara.feature.library

import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.likesPlaylist
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** «Tus me gusta» y las playlists fijadas en la biblioteca de Spotify. */
class LibrarySpotifyTest {
    private fun song(id: String) = Song(id = id, title = id, thumbnailUrl = "https://img/$id.jpg")

    private fun List<MusicItem>.likes(): MusicItem.PlaylistItem =
        first { it.key == MixIds.FAVORITES_KEY } as MusicItem.PlaylistItem

    @Test
    fun `sin fijados, Ondara Flow y Tus me gusta encabezan Recientes y Playlists`() {
        val state = LibraryUiState(favorites = listOf(song("a")))
        listOf(SpotifyShelf.RECENT, SpotifyShelf.PLAYLISTS).forEach { shelf ->
            assertEquals(
                listOf("p:${MixIds.FLOW}", MixIds.FAVORITES_KEY),
                libraryItems(state, shelf).take(2).map { it.key },
            )
        }
    }

    @Test
    fun `Tus me gusta aparece aunque no haya favoritos`() {
        val likes = libraryItems(LibraryUiState(), SpotifyShelf.PLAYLISTS).likes()
        assertEquals("Tus me gusta", likes.playlist.title)
        assertEquals(0, likes.playlist.songCount)
    }

    @Test
    fun `el contador y la portada salen de los favoritos`() {
        val likes = libraryItems(LibraryUiState(favorites = listOf(song("a"), song("b"))), SpotifyShelf.RECENT).likes()
        assertEquals(2, likes.playlist.songCount)
        assertEquals(listOf("https://img/a.jpg", "https://img/b.jpg"), likes.playlist.artworkUrls)
    }

    @Test
    fun `las playlists fijadas encabezan la biblioteca de la mas reciente a la mas antigua`() {
        val first = Playlist("primera", "Primera")
        val second = Playlist("segunda", "Segunda")
        val state = LibraryUiState(
            playlists = listOf(first, second),
            pins = listOf(MusicItem.PlaylistItem(second), MusicItem.PlaylistItem(first)),
        )
        listOf(SpotifyShelf.RECENT, SpotifyShelf.PLAYLISTS).forEach { shelf ->
            assertEquals(
                listOf("p:segunda", "p:primera"),
                libraryItems(state, shelf).take(2).map { it.key },
            )
        }
    }

    @Test
    fun `Tus me gusta fijada va la primera`() {
        val favorites = listOf(song("a"))
        val state = LibraryUiState(
            favorites = favorites,
            pins = listOf(MusicItem.PlaylistItem(likesPlaylist(favorites))),
        )
        listOf(SpotifyShelf.RECENT, SpotifyShelf.PLAYLISTS).forEach { shelf ->
            assertEquals(MixIds.FAVORITES_KEY, libraryItems(state, shelf).first().key)
        }
    }

    @Test
    fun `la ultima playlist fijada va por delante de Tus me gusta`() {
        val favorites = listOf(song("a"))
        val other = Playlist("otra", "Otra")
        val state = LibraryUiState(
            favorites = favorites,
            playlists = listOf(other),
            pins = listOf(MusicItem.PlaylistItem(other), MusicItem.PlaylistItem(likesPlaylist(favorites))),
        )
        listOf(SpotifyShelf.RECENT, SpotifyShelf.PLAYLISTS).forEach { shelf ->
            assertEquals(
                listOf("p:otra", MixIds.FAVORITES_KEY),
                libraryItems(state, shelf).take(2).map { it.key },
            )
        }
    }

    @Test
    fun `Tus me gusta desfijada sigue en la biblioteca pero no encabeza`() {
        val other = Playlist("otra", "Otra")
        val state = LibraryUiState(
            favorites = listOf(song("a")),
            pins = listOf(MusicItem.PlaylistItem(other)),
        )
        val keys = libraryItems(state, SpotifyShelf.PLAYLISTS).map { it.key }
        assertEquals("p:otra", keys.first())
        assertTrue(MixIds.FAVORITES_KEY in keys)
        assertNotEquals(MixIds.FAVORITES_KEY, keys.first())
    }

    @Test
    fun `el subtitulo de Tus me gusta usa el singular con una cancion`() {
        assertEquals("Playlist · 0 canciones", playlistSubtitle(Playlist(MixIds.FAVORITES, "Tus me gusta", songCount = 0)))
        assertEquals("Playlist · 1 canción", playlistSubtitle(Playlist(MixIds.FAVORITES, "Tus me gusta", songCount = 1)))
        assertEquals("Playlist · 2 canciones", playlistSubtitle(Playlist(MixIds.FAVORITES, "Tus me gusta", songCount = 2)))
    }
}
