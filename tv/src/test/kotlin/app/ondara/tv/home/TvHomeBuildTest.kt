package app.ondara.tv.home

import app.ondara.core.domain.Resource
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PersonalHome
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.RecommendationReason
import app.ondara.core.model.RecommendedSong
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Inicio personalizado de la TV: orden de las filas, tope y nada vacío. */
class TvHomeBuildTest {
    private fun song(i: Int) = Song("s$i", "Canción $i", listOf(ArtistRef("a", "Aurora")))
    private fun item(i: Int) = MusicItem.SongItem(song(i))
    private val feed = HomeFeed(List(8) { s -> HomeShelf("Fila $s", items = List(30) { item(s * 100 + it) }) })
    private val personal = PersonalHome(
        forYou = List(12) { RecommendedSong(song(500 + it), RecommendationReason.entries.first()) },
        mixes = List(4) { Playlist("mix_$it", "Mix $it") },
    )
    private val playlists = List(3) { Playlist("yt_$it", "Lista $it", isLocal = true, source = PlaylistSource.YOUTUBE) }

    @Test fun conCuentaElOrdenEsContinuarParaTiPlaylistsMixesYLuegoYouTubeMusic() {
        val state = TvHomeViewModel.build(Resource.Success(feed, fromCache = false), listOf(item(1)), personal, playlists)
        val titles = state.shelves.map { it.title }
        assertEquals(listOf("Continuar escuchando", "Para ti", "Tus playlists", "Hecho para ti", "Fila 0", "Fila 1", "Fila 2", "Fila 3"), titles)
        assertEquals(TvHomeViewModel.MAX_ROWS, state.shelves.size)
        assertEquals(state.shelves.size, state.shelves.map { it.key }.toSet().size)
        assertTrue(state.shelves.all { it.items.size <= TvHomeViewModel.ROW_MAX })
        assertEquals(item(1), state.featured)
    }

    @Test fun sinCuentaNoHayFilaDePlaylistsYLoVacioNoSeMuestra() {
        val state = TvHomeViewModel.build(Resource.Success(feed, fromCache = false), emptyList(), PersonalHome(), emptyList())
        assertTrue(state.shelves.none { it.key in setOf("recent", "for-you", "playlists", "mixes") })
        assertEquals(TvHomeViewModel.FEED_ROWS, state.shelves.size)
    }

    @Test fun sinHistorialElDestacadoSaleDeParaTi() {
        val state = TvHomeViewModel.build(Resource.Loading, emptyList(), personal)
        assertEquals(MusicItem.SongItem(song(500)), state.featured)
        // Con filas propias, la carga del Inicio de YouTube Music no tapa la pantalla con el esqueleto.
        assertTrue(!state.loading)
    }

    @Test fun lasPlaylistsSonTarjetasDePlaylist() {
        val state = TvHomeViewModel.build(Resource.Loading, emptyList(), null, playlists)
        val row = state.shelves.single()
        assertEquals("Tus playlists", row.title)
        assertEquals(playlists.map(MusicItem::PlaylistItem), row.items)
    }

    @Test fun loQueSuenaMandaSobreElHistorialEnElDestacado() {
        val quiet = TvHomeViewModel.build(Resource.Success(feed, fromCache = false), listOf(item(1)), personal)
        assertTrue(!quiet.featuredPlaying)
        val playing = TvHomeViewModel.build(Resource.Success(feed, fromCache = false), listOf(item(1)), personal, current = song(42))
        assertEquals(item(42), playing.featured)
        assertTrue(playing.featuredPlaying)
        assertTrue(!playing.featuredPaused)
        val paused = TvHomeViewModel.build(Resource.Loading, emptyList(), null, current = song(42), currentPlaying = false)
        assertTrue(paused.featuredPlaying && paused.featuredPaused)
    }
}
