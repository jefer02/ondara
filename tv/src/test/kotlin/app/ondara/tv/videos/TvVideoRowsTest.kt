package app.ondara.tv.videos

import app.ondara.core.domain.Resource
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.HomeFeed
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Song
import app.ondara.tv.player.stageSwitch
import app.ondara.tv.player.TvStage
import app.ondara.tv.player.videoBadge
import app.ondara.core.domain.VideoModeState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TvVideoRowsTest {
    private fun video(id: String, type: MusicVideoType = MusicVideoType.OFFICIAL_VIDEO, artist: String = "Aurora") =
        Song(id, "Título $id", listOf(ArtistRef(null, artist)), videoType = type, durationSec = 200)

    private fun videos(prefix: String, n: Int, type: MusicVideoType = MusicVideoType.OFFICIAL_VIDEO) =
        List(n) { MusicItem.SongItem(video("$prefix$it", type)) }

    private fun audio(prefix: String, n: Int) = List(n) { MusicItem.SongItem(video("$prefix$it", MusicVideoType.SONG)) }

    private val none = Resource.Success(emptyList<Song>(), fromCache = false)
    private val noNews = Resource.Success(emptyList<HomeShelf>(), fromCache = false)

    @Test fun losVideosSueltosDelInicioVanAVideosParaTiYLasEstanteriasDeVideosSonFilasPropias() {
        val home = HomeFeed(
            listOf(
                HomeShelf("Selecciones rápidas", items = audio("a", 10) + videos("v", 3)),
                HomeShelf("Videos musicales para ti", items = videos("m", 8)),
                HomeShelf("Álbumes", items = audio("b", 6) + videos("w", 1)),
            ),
        )
        val state = TvVideoRows.build(Resource.Success(home, false), noNews, ArtistVideos.None, none)
        assertEquals(listOf(TvVideoRows.FOR_YOU, "Videos musicales para ti"), state.rows.map { it.title })
        assertEquals(listOf("v0", "v1", "v2", "w0"), state.rows[0].videos.map { it.id })
        // El cartel sale de la primera fila y prefiere un vídeo oficial.
        assertEquals("v0", state.featured?.id)
        assertEquals(TvVideoRows.FOR_YOU, state.featuredRow?.title)
        assertFalse(state.loading)
        assertNull(state.error)
    }

    @Test fun unaEstanteriaConPocosVideosNoEsDeVideos() {
        val mostlyAudio = HomeShelf("Mixes", items = audio("a", 6) + videos("v", 4))
        assertFalse(TvVideoRows.isVideoShelf(mostlyAudio, 4))
        assertTrue(TvVideoRows.isVideoShelf(HomeShelf("Tendencias", items = audio("a", 4) + videos("v", 4)), 4))
        assertFalse(TvVideoRows.isVideoShelf(HomeShelf("Tendencias", items = videos("v", 3)), 3))
        assertFalse(TvVideoRows.isVideoShelf(HomeShelf("", items = videos("v", 8)), 8))
    }

    @Test fun unVideoSoloApareceUnaVezYLasFilasCortasSeDescartan() {
        val a = TvVideoRow("a", "A", List(5) { video("x$it") })
        val b = TvVideoRow("b", "B", List(5) { video("x${it + 3}") })
        val c = TvVideoRow("c", "C", List(4) { video("x$it") } + video("y0"))
        val rows = TvVideoRows.dedupe(listOf(a, b, c))
        assertEquals(listOf("a", "b"), rows.map { it.key })
        assertEquals(listOf("x5", "x6", "x7"), rows[1].videos.map { it.id })
        // Lo de una fila descartada no se da por visto.
        val d = TvVideoRow("d", "D", listOf(video("z0"), video("x0")))
        val e = TvVideoRow("e", "E", listOf(video("z0"), video("z1"), video("z2")))
        assertEquals(listOf("z0", "z1", "z2"), TvVideoRows.dedupe(listOf(a, d, e)).last().videos.map { it.id })
    }

    @Test fun lasFilasYLosVideosTienenTope() {
        val news = List(10) { s -> HomeShelf("Vídeos $s", items = videos("n$s-", 30)) }
        val state = TvVideoRows.build(Resource.Success(HomeFeed(emptyList()), false), Resource.Success(news, false), ArtistVideos.None, none)
        assertEquals(TvVideoRows.CATALOG_ROWS, state.rows.size)
        assertTrue(state.rows.all { it.videos.size == TvVideoRows.ROW_MAX })
        val live = Resource.Success(List(30) { video("l$it") }, false)
        val artists = ArtistVideos(artists = listOf("Aurora"), videos = List(10) { video("r$it") })
        val full = TvVideoRows.build(Resource.Success(HomeFeed(news), false), Resource.Success(news, false), artists, live)
        assertTrue(full.rows.size <= TvVideoRows.MAX_ROWS)
        // Las estanterías repetidas (mismo título en Inicio y Novedades) no se duplican.
        assertEquals(full.rows.map { it.title }.distinct(), full.rows.map { it.title })
    }

    @Test fun filasDeArtistasYEnVivoConSuSubtitulo() {
        val artists = ArtistVideos(artists = listOf("Aurora", "Marea"), videos = List(4) { video("r$it") })
        val live = Resource.Success(List(5) { video("l$it", MusicVideoType.UNKNOWN) }, false)
        val state = TvVideoRows.build(Resource.Success(HomeFeed(emptyList()), false), noNews, artists, live)
        assertEquals(listOf(TvVideoRows.ARTISTS, TvVideoRows.LIVE), state.rows.map { it.title })
        assertEquals("Aurora, Marea", state.rows[0].subtitle)
        // Un resultado de la búsqueda de vídeos sin tipo se reproduce como vídeo (no se busca otro).
        assertTrue(state.rows[1].videos.all { it.videoType == MusicVideoType.USER_VIDEO })
    }

    @Test fun cargaErrorYVacio() {
        val loading = TvVideoRows.build(Resource.Loading, Resource.Loading, ArtistVideos(loading = true), Resource.Loading)
        assertTrue(loading.loading)
        val error = TvVideoRows.build(Resource.Error("Sin conexión"), Resource.Error("Sin conexión"), ArtistVideos.None, none)
        assertFalse(error.loading)
        assertEquals("Sin conexión", error.error)
        // Con algo guardado, el error no tapa las filas.
        val cached = HomeFeed(listOf(HomeShelf("Videos", items = videos("v", 6))))
        val stale = TvVideoRows.build(Resource.Error("Sin conexión", cached), Resource.Error("Sin conexión"), ArtistVideos.None, none)
        assertNull(stale.error)
        assertEquals(1, stale.rows.size)
        val empty = TvVideoRows.build(Resource.Success(HomeFeed(emptyList()), false), noNews, ArtistVideos.None, none)
        assertFalse(empty.loading)
        assertNull(empty.error)
        assertTrue(empty.rows.isEmpty())
    }

    @Test fun artistasFavoritosPorEscuchasYGuardados() {
        val history = listOf(
            video("1", artist = "Marea"), video("2", artist = "Aurora"), video("3", artist = "marea"),
            video("4", artist = "Delta"), video("5", artist = " "),
            Song("local:1", "Local", listOf(ArtistRef(null, "Local"))),
        )
        val top = favoriteArtists(history, saved = listOf(ArtistRef("UCnube", "Nube Norte"), ArtistRef("UCaurora", "Aurora")), limit = 3)
        // Aurora: 1 + 3 (guardada); Nube Norte: 3 (guardada); Marea: 2.
        assertEquals(listOf("Aurora", "Nube Norte", "Marea"), top.map { it.name })
        // El id que trae lo guardado se conserva aunque el historial no lo tuviera.
        assertEquals("UCaurora", top.first().id)
        assertTrue(favoriteArtists(emptyList(), emptyList(), 4).isEmpty())
    }

    @Test fun losVideosDeCadaArtistaSeIntercalan() {
        assertEquals(listOf(1, 10, 100, 2, 20, 3), interleave(listOf(listOf(1, 2, 3), listOf(10, 20), listOf(100))))
        assertTrue(interleave(emptyList<List<Int>>()).isEmpty())
    }

    @Test fun deLaBusquedaSoloQuedanLosVideosDelArtista() {
        val results = listOf(
            video("a", artist = "Aurora"),
            video("b", artist = "Otro").copy(title = "AURORA en vivo"),
            video("c", artist = "Otro"),
            video("d", MusicVideoType.SONG, artist = "Aurora"),
        )
        assertEquals(listOf("a", "b"), videosByArtist(results, "aurora").map { it.id })
        assertTrue(videosByArtist(results, " ").isEmpty())
    }

    @Test fun enModoVideoMandanLosInterruptoresDeLaSesion() {
        assertTrue(stageSwitch(setting = true, watching = false, session = false))
        assertFalse(stageSwitch(setting = true, watching = true, session = false))
        assertTrue(stageSwitch(setting = false, watching = true, session = true))
    }

    @Test fun unVideoDeUsuarioNoSePresentaComoOficial() {
        val playing = TvStage(video = VideoModeState.Playing("a"))
        assertEquals("VIDEO", videoBadge(playing, video("a", MusicVideoType.USER_VIDEO)))
        assertEquals("VIDEO OFICIAL", videoBadge(playing, video("a")))
        assertEquals("VIDEO OFICIAL", videoBadge(playing, video("a", MusicVideoType.SONG)))
    }

    @Test fun elCartelDiceSoloLoQueSeSabe() {
        assertEquals("Aurora · 3:20 · Video oficial", heroMeta(video("a")))
        assertNull(heroMeta(Song("x", "Sin datos")))
    }
}
