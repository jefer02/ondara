package app.ondara.feature.library

import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** «Tus me gusta» siempre está arriba en la biblioteca de Spotify, con contador y portada. */
class LibrarySpotifyTest {
    private fun song(id: String) = Song(id = id, title = id, thumbnailUrl = "https://img/$id.jpg")

    private fun List<MusicItem>.likes(): MusicItem.PlaylistItem =
        first { it.key == MixIds.FAVORITES_KEY } as MusicItem.PlaylistItem

    @Test
    fun `Tus me gusta va arriba en Recientes y en Playlists`() {
        val state = LibraryUiState(favorites = listOf(song("a")))
        listOf(SpotifyShelf.RECENT, SpotifyShelf.PLAYLISTS).forEach { shelf ->
            assertEquals(MixIds.FAVORITES_KEY, libraryItems(state, shelf)[1].key)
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
    fun `el subtitulo de Tus me gusta usa el singular con una cancion`() {
        assertEquals("Playlist · 0 canciones", playlistSubtitle(Playlist(MixIds.FAVORITES, "Tus me gusta", songCount = 0)))
        assertEquals("Playlist · 1 canción", playlistSubtitle(Playlist(MixIds.FAVORITES, "Tus me gusta", songCount = 1)))
        assertEquals("Playlist · 2 canciones", playlistSubtitle(Playlist(MixIds.FAVORITES, "Tus me gusta", songCount = 2)))
    }
}
