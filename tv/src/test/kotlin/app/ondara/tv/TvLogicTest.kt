package app.ondara.tv

import app.ondara.core.domain.Resource
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import app.ondara.tv.home.TvHomeViewModel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TvLogicTest {
    private fun song(i: Int) = MusicItem.SongItem(Song("s$i", "Canción $i", listOf(ArtistRef("a", "Aurora"))))
    private val feed = HomeFeed(List(8) { s -> HomeShelf("Fila $s", items = List(30) { song(s * 100 + it) }) })

    @Test fun atrasDesdeElContenidoVaALaBarraYDesdeInicioSale() {
        assertEquals(BackAction.FOCUS_SIDEBAR, backAction(sidebarFocused = false, selected = TvRoutes.SETTINGS))
        assertEquals(BackAction.FOCUS_SIDEBAR, backAction(sidebarFocused = false, selected = TvRoutes.HOME))
        assertEquals(BackAction.GO_HOME, backAction(sidebarFocused = true, selected = TvRoutes.SETTINGS))
        assertEquals(BackAction.EXIT, backAction(sidebarFocused = true, selected = TvRoutes.HOME))
    }

    @Test fun inicioTienePocasFilasYDestacaLoUltimoEscuchado() {
        val recent = listOf(song(1), song(2))
        val state = TvHomeViewModel.build(Resource.Success(feed, fromCache = false), recent)
        assertFalse(state.loading)
        assertEquals("Continuar escuchando", state.shelves.first().title)
        assertEquals(1 + TvHomeViewModel.FEED_ROWS, state.shelves.size)
        assertTrue(state.shelves.all { it.items.size <= TvHomeViewModel.ROW_MAX })
        assertEquals(song(1), state.featured)
        assertEquals(state.shelves.size, state.shelves.map { it.key }.toSet().size)
    }

    @Test fun sinRedYSinNadaGuardadoMuestraElError() {
        val state = TvHomeViewModel.build(Resource.Error("sin red"), emptyList())
        assertEquals("sin red", state.error)
        assertTrue(state.shelves.isEmpty())
    }

    @Test fun conLoGuardadoNoHayErrorAunqueFalleLaRed() {
        val state = TvHomeViewModel.build(Resource.Error("sin red", cached = feed), emptyList())
        assertNull(state.error)
        assertEquals(TvHomeViewModel.FEED_ROWS, state.shelves.size)
        assertEquals(song(0), state.featured)
    }

    @Test fun cargandoConHistorialYaEnseñaContinuarEscuchando() {
        val loading = TvHomeViewModel.build(Resource.Loading, listOf(song(7)))
        assertFalse(loading.loading)
        assertEquals(1, loading.shelves.size)
        assertTrue(TvHomeViewModel.build(Resource.Loading, emptyList()).loading)
    }
}
