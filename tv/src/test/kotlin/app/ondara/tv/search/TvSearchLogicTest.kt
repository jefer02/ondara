package app.ondara.tv.search

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.LiveSuggestions
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class TvSearchLogicTest {
    private fun song(i: Int, video: Boolean = false) = MusicItem.SongItem(
        Song("s$i", "Canción $i", listOf(ArtistRef("a", "Aurora")), videoType = if (video) MusicVideoType.OFFICIAL_VIDEO else MusicVideoType.SONG),
    )

    // ---- Teclado ----

    @Test fun elTecladoTieneTodasLasLetrasConEnieYLosNumeros() {
        val chars = TvKeyboard.rows.flatten().filterIsInstance<TvKey.Char>().map { it.char }.toSet()
        ('A'..'Z').forEach { assertTrue(it in chars, "falta $it") }
        assertTrue('Ñ' in chars)
        ('0'..'9').forEach { assertTrue(it in chars, "falta $it") }
        TvKeyboard.rows.forEach { row -> assertEquals(TvKeyboard.COLUMNS, row.sumOf { it.span }) }
    }

    @Test fun lasFlechasSeMuevenPorIndiceYSalenPorLosBordes() {
        val a = TvKeyboard.first
        assertNull(TvKeyboard.move(a, TvKeyMove.LEFT), "izquierda en la primera columna sale a la barra")
        assertNull(TvKeyboard.move(a, TvKeyMove.UP), "arriba en la primera fila sale (voz)")
        assertEquals("key/B", TvKeyboard.key(TvKeyboard.move(a, TvKeyMove.RIGHT)!!).id)
        assertEquals("key/K", TvKeyboard.key(TvKeyboard.move(a, TvKeyMove.DOWN)!!).id)
        val j = TvKeyPos(0, 9)
        assertNull(TvKeyboard.move(j, TvKeyMove.RIGHT), "derecha en la última columna sale a las sugerencias")
        // De los números a la fila de acciones: cae en la tecla que cubre esa columna.
        assertEquals(TvKey.Space, TvKeyboard.key(TvKeyboard.move(TvKeyPos(3, 2), TvKeyMove.DOWN)!!))
        assertEquals(TvKey.Delete, TvKeyboard.key(TvKeyboard.move(TvKeyPos(3, 4), TvKeyMove.DOWN)!!))
        assertEquals(TvKey.Submit, TvKeyboard.key(TvKeyboard.move(TvKeyPos(3, 9), TvKeyMove.DOWN)!!))
        assertNull(TvKeyboard.move(TvKeyPos(4, 0), TvKeyMove.DOWN), "abajo en las acciones sale a los resultados")
        // Y de vuelta arriba, a la columna donde empieza la tecla ancha.
        assertEquals("key/8", TvKeyboard.key(TvKeyboard.move(TvKeyboard.posOf(TvKey.Submit.id)!!, TvKeyMove.UP)!!).id)
    }

    @Test fun editarLaConsulta() {
        var q = ""
        q = TvQueryEditor.apply(q, TvKey.Space)
        assertEquals("", q, "sin espacio inicial")
        q = listOf('B', 'A', 'D').fold(q) { acc, c -> TvQueryEditor.apply(acc, TvKey.Char(c)) }
        assertEquals("bad", q)
        q = TvQueryEditor.apply(TvQueryEditor.apply(q, TvKey.Space), TvKey.Space)
        assertEquals("bad ", q, "sin dos espacios seguidos")
        q = TvQueryEditor.apply(TvQueryEditor.apply(q, TvKey.Delete), TvKey.Char('Ñ'))
        assertEquals("badñ", q)
        assertEquals(q, TvQueryEditor.apply(q, TvKey.Submit))
        assertEquals("", TvQueryEditor.apply(q, TvKey.Clear))
        val long = "a".repeat(TvQueryEditor.MAX_LENGTH)
        assertEquals(long, TvQueryEditor.apply(long, TvKey.Char('B')), "tope de longitud")
        assertEquals("hola que tal", TvQueryEditor.external("  hola\nque   tal "))
    }

    // ---- Resultados ----

    @Test fun losResultadosSeAgrupanPorTipoEnOrdenSinRepetidos() {
        val results = TvSearchResults.build(
            mapOf(
                TvResultKind.ARTISTS to TvRowLoad.Done(listOf(MusicItem.ArtistItem(Artist("r1", "Aurora")), song(9))),
                TvResultKind.SONGS to TvRowLoad.Done(listOf(song(1), song(2), song(1))),
                TvResultKind.VIDEOS to TvRowLoad.Done(listOf(song(3, video = true))),
                TvResultKind.ALBUMS to TvRowLoad.Done(emptyList()),
                TvResultKind.PLAYLISTS to TvRowLoad.Done(listOf(MusicItem.PlaylistItem(Playlist("p1", "Mix")))),
            ),
        )
        val shelves = results.slots.map { (it as TvResultSlot.Ready).shelf }
        assertEquals(listOf("Canciones", "Videos", "Artistas", "Playlists"), shelves.map { it.title }, "las filas vacías no se muestran")
        assertEquals(listOf("s:s1", "s:s2"), shelves[0].tiles.map { it.key })
        assertTrue(shelves[1].tiles.all { it.wide }, "los vídeos van en 16:9")
        assertEquals(listOf("r:r1"), shelves[2].tiles.map { it.key }, "cada fila solo con su tipo")
        assertFalse(results.loading || results.failed || results.empty)
    }

    @Test fun cargandoFallidoYSinResultados() {
        val loading = TvSearchResults.build(mapOf(TvResultKind.SONGS to TvRowLoad.Loading, TvResultKind.ALBUMS to TvRowLoad.Failed))
        assertTrue(loading.loading)
        assertEquals(listOf<TvResultSlot>(TvResultSlot.Pending(TvResultKind.SONGS)), loading.slots)
        assertFalse(loading.failed || loading.empty)

        val failed = TvSearchResults.build(TvResultKind.entries.associateWith { TvRowLoad.Failed })
        assertTrue(failed.failed)
        assertFalse(failed.empty)

        val empty = TvSearchResults.build(TvResultKind.entries.associateWith { if (it == TvResultKind.SONGS) TvRowLoad.Failed else TvRowLoad.Done(emptyList()) })
        assertTrue(empty.empty, "una fila falló pero las demás respondieron vacías: es «Sin resultados»")
        assertFalse(empty.failed)

        val capped = TvSearchResults.build(mapOf(TvResultKind.SONGS to TvRowLoad.Done(List(50) { song(it) })))
        assertEquals(TvSearchResults.ROW_MAX, (capped.slots.single() as TvResultSlot.Ready).shelf.tiles.size)
    }

    // ---- Sugerencias con debounce ----

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun lasSugerenciasEsperanAQueSeDejeDeEscribir() = runTest {
        val typed = MutableSharedFlow<String>()
        val asked = mutableListOf<String>()
        val out = mutableListOf<TvLive>()
        val job = launch {
            liveSuggestions(typed, debounceMs = 250) { q ->
                asked += q
                LiveSuggestions(queries = listOf("$q sugerida"))
            }.toList(out)
        }
        runCurrent()
        for (q in listOf("b", "ba", "bad")) {
            typed.emit(q)
            advanceTimeBy(100)
        }
        advanceTimeBy(300)
        assertEquals(listOf("bad"), asked, "una sola petición al dejar de escribir")
        assertEquals("bad sugerida", out.last().suggestions.queries.single())
        // Misma consulta normalizada (mayúsculas, espacios): no vuelve a pedir.
        typed.emit("BAD  ")
        advanceTimeBy(300)
        assertEquals(1, asked.size)
        // Vaciar es inmediato y no toca la red.
        typed.emit("")
        runCurrent()
        assertEquals(TvLive(), out.last())
        assertEquals(1, asked.size)
        job.cancel()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun unFalloDeSugerenciasDejaLaListaVacia() = runTest {
        val out = mutableListOf<TvLive>()
        val job = launch { liveSuggestions(flowOf("x"), debounceMs = 10) { throw IOException("sin red") }.toList(out) }
        advanceUntilIdle()
        assertEquals(listOf(TvLive("x", LiveSuggestions())), out)
        job.cancel()
    }

    // ---- Primera página sin paging-compose ----

    @Test fun laPrimeraPaginaSeLeeSinPresentarLaLista() = runTest {
        val items = List(5) { song(it) }
        assertEquals(items, firstPage(flowOf(PagingData.from<MusicItem>(items))))
        assertEquals(emptyList<MusicItem>(), firstPage(flowOf(PagingData.empty<MusicItem>())))
    }

    @Test fun laPrimeraPaginaDeUnPagerSoloPideUnaPagina() = runTest {
        val source = FakeSource { key -> if (key == null) PagingSource.LoadResult.Page(List(3) { song(it) }, null, "siguiente") else error("no debe pedir más") }
        val page = firstPage(Pager(PagingConfig(pageSize = 20, enablePlaceholders = false)) { source }.flow)
        assertEquals(3, page.size)
        assertEquals(1, source.loads)
    }

    @Test fun unFalloDeLaPrimeraPaginaSePropaga() = runTest {
        val source = FakeSource { PagingSource.LoadResult.Error(IOException("sin red")) }
        assertThrows<IOException> { firstPage(Pager(PagingConfig(pageSize = 20)) { source }.flow) }
    }

    private class FakeSource(private val result: (String?) -> LoadResult<String, MusicItem>) : PagingSource<String, MusicItem>() {
        var loads = 0
        override fun getRefreshKey(state: PagingState<String, MusicItem>): String? = null
        override suspend fun load(params: LoadParams<String>): LoadResult<String, MusicItem> {
            loads++
            return result(params.key)
        }
    }
}
