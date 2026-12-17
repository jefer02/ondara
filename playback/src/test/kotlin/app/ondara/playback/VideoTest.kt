package app.ondara.playback

import app.ondara.core.domain.LyricsRepository
import app.ondara.core.model.Lyrics
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Song
import app.ondara.source.resolver.ResolvedStreamCache
import app.ondara.source.resolver.ResolvedVideo
import app.ondara.source.resolver.StreamResolver
import app.ondara.source.resolver.StreamStrategy
import app.ondara.source.resolver.VideoSearchHit
import app.ondara.source.resolver.VideoSearchStrategy
import app.ondara.source.resolver.VideoStream
import app.ondara.source.resolver.VideoStreamStrategy
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoTest {
    private val song = Song(id = "song", title = "Canción azul", artists = listOf(ArtistRef(null, "Artista")), durationSec = 200)
    private fun video() = ResolvedVideo(
        "official", VideoStream("https://video", "video/mp4", 640, 360, 100, false), null, "https://audio", false,
        200, Long.MAX_VALUE, "fake",
    )

    @Test
    fun `videos y videos musicales usan un clip de siete segundos del propio video`() {
        for (type in listOf(MusicVideoType.OFFICIAL_VIDEO, MusicVideoType.USER_VIDEO, MusicVideoType.UNKNOWN)) {
            val selected = song.copy(videoType = type)
            val clip = video().backgroundClip(selected, 720)!!
            assertEquals(selected.id, clip.songId)
            assertEquals("https://video", clip.url)
            assertEquals(96_500L, clip.clipStartMs)
            assertEquals(103_500L, clip.clipEndMs)
        }
        assertNull(video().backgroundClip(song.copy(videoType = MusicVideoType.SONG), 720))
        assertNull(video().copy(isArtTrack = true).backgroundClip(song, 720))
        assertNull(video().copy(isArtTrack = true).backgroundClip(song.copy(videoType = MusicVideoType.OFFICIAL_VIDEO), 720))
    }

    @Test
    fun `clip respeta videos cortos y usa duracion del catalogo si falta en el stream`() {
        val selected = song.copy(videoType = MusicVideoType.USER_VIDEO)
        val short = video().copy(durationSec = 3).backgroundClip(selected, 720)!!
        assertEquals(0L, short.clipStartMs)
        assertEquals(3_000L, short.clipEndMs)
        val fallback = video().copy(durationSec = 0).backgroundClip(selected, 720)!!
        assertEquals(96_500L, fallback.clipStartMs)
        assertEquals(103_500L, fallback.clipEndMs)
        assertNull(video().copy(durationSec = 0).backgroundClip(selected.copy(durationSec = 0), 720))
    }

    @Test
    fun `red restringe redes medidas y permite ethernet`() {
        assertTrue(VideoNetworkPolicy.allowed(true, true, true, true, true))
        assertTrue(VideoNetworkPolicy.allowed(true, false, true, false, false))
        assertEquals(false, VideoNetworkPolicy.allowed(false, false, true, true, true))
        assertEquals(false, VideoNetworkPolicy.allowed(true, false, false, true, true))
        assertEquals(false, VideoNetworkPolicy.allowed(true, true, true, false, true))
        assertEquals(false, VideoNetworkPolicy.allowed(true, true, true, true, false))
    }

    @Test
    fun `puntuacion acepta titulo oficial y rechaza duracion o titulo ajenos`() {
        val hit = VideoSearchHit("v", "Artista - Cancion Azul (Official Video)", "Artista", 208)
        assertTrue(VideoSearchScore.score(song, hit) > 0)
        assertEquals(0.0, VideoSearchScore.score(song, hit.copy(durationSec = 209)))
        assertEquals(0.0, VideoSearchScore.score(song, hit.copy(durationSec = 0)))
        assertEquals(0.0, VideoSearchScore.score(song, hit.copy(title = "Otra canción")))
        assertEquals(0.0, VideoSearchScore.score(song, hit.copy(title = "Canción azul live extended remix karaoke concierto")))
    }

    @Test
    fun `youtube busca primero el oficial y recorta siete segundos`() = runBlocking {
        val expected = video()
        val strategy = object : StreamStrategy, VideoStreamStrategy, VideoSearchStrategy {
            override val name = "prueba"
            override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> = Result.failure(IllegalStateException())
            override suspend fun resolveVideo(videoId: String): Result<ResolvedVideo> {
                if (videoId == song.id) return Result.success(expected.copy(isArtTrack = true))
                assertEquals("official", videoId)
                return Result.success(expected)
            }
            override suspend fun searchVideos(query: String) = Result.success(listOf(
                VideoSearchHit("wrong", "Canción azul", "Otro artista", 200),
                VideoSearchHit("official", "Artista Canción azul Official Video", "Artista", 200),
            ))
        }
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        val lyrics = object : app.ondara.core.domain.LyricsRepository {
            override suspend fun lyrics(song: Song, forceRefresh: Boolean): app.ondara.core.model.Lyrics? = null
        }
        val result = YouTubeCanvasProvider(resolver, lyrics) { true }.resolve(song)!!.canvas
        assertEquals(app.ondara.core.model.CanvasSource.YOUTUBE_CLIP, result.source)
        assertEquals(96_500L, result.clipStartMs)
        assertEquals(103_500L, result.clipEndMs)
        assertNull(YouTubeCanvasProvider(resolver, lyrics) { false }.resolve(song))
    }

    @Test
    fun `una pista con audio integrado sirve como clip recortado de fondo`() = runBlocking {
        val muxed = video().videoOnly!!.copy(url = "https://video-muxed", hasAudio = true)
        val strategy = object : StreamStrategy, VideoStreamStrategy {
            override val name = "prueba"
            override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> = Result.failure(IllegalStateException())
            override suspend fun resolveVideo(videoId: String) =
                Result.success(video().copy(videoId = videoId, videoOnly = null, muxed = muxed, author = "Artista"))
        }
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        val lyrics = object : app.ondara.core.domain.LyricsRepository {
            override suspend fun lyrics(song: Song, forceRefresh: Boolean): app.ondara.core.model.Lyrics? = null
        }
        val canvas = YouTubeCanvasProvider(resolver, lyrics) { true }.resolve(song)!!.canvas
        assertEquals(muxed.url, canvas.url)
        assertEquals(app.ondara.core.model.CanvasSource.YOUTUBE_CLIP, canvas.source)
        assertEquals(96_500L, canvas.clipStartMs)
        assertEquals(103_500L, canvas.clipEndMs)
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun `el video propio util cancela la busqueda lenta y espera como maximo 300 ms a Room`() = runTest {
        var searchFinished = false
        val strategy = object : StreamStrategy, VideoStreamStrategy, VideoSearchStrategy {
            override val name = "prueba"
            override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> = error("solo vídeo")
            override suspend fun resolveVideo(videoId: String): Result<ResolvedVideo> {
                delay(180)
                return Result.success(video().copy(videoId = videoId, author = "Artista"))
            }
            override suspend fun searchVideos(query: String): Result<List<VideoSearchHit>> {
                delay(1_500)
                searchFinished = true
                return Result.success(emptyList())
            }
        }
        val lyrics = object : LyricsRepository {
            override suspend fun lyrics(song: Song, forceRefresh: Boolean): Lyrics? = error("no se debe consultar la red")
            override suspend fun cachedLyrics(songId: String): Lyrics? { delay(1_000); return null }
        }
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache(), clockMs = { testScheduler.currentTime })
        val clip = YouTubeCanvasProvider(resolver, lyrics) { true }.resolve(song)?.canvas
        assertEquals(96_500L, clip?.clipStartMs)
        assertEquals(480L, testScheduler.currentTime)
        assertEquals(false, searchFinished)
    }

    @Test
    fun `la precarga sigue dos posiciones y respeta la vuelta de la cola`() {
        assertEquals(listOf(2, 3), upcomingIndices(1, 4, false))
        assertEquals(listOf(3, 0), upcomingIndices(2, 4, true))
        assertEquals(emptyList<Int>(), upcomingIndices(3, 4, false))
        assertEquals(listOf(0), upcomingIndices(1, 2, true))
        assertEquals(emptyList<Int>(), upcomingIndices(-1, 0, true))
    }

    @Test
    fun `respaldo propio rechaza art track y autor distinto`() = runBlocking {
        var own = video().copy(author = "Artista", isArtTrack = true)
        val strategy = object : StreamStrategy, VideoStreamStrategy {
            override val name = "prueba"
            override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> = Result.failure(IllegalStateException())
            override suspend fun resolveVideo(videoId: String) = Result.success(own)
        }
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        val lyrics = object : app.ondara.core.domain.LyricsRepository {
            override suspend fun lyrics(song: Song, forceRefresh: Boolean): app.ondara.core.model.Lyrics? = null
        }
        val provider = YouTubeCanvasProvider(resolver, lyrics) { true }
        assertNull(provider.resolve(song))
        own = own.copy(isArtTrack = false, author = "Otro")
        resolver.invalidateVideo(song.id)
        assertNull(provider.resolve(song))
        own = own.copy(author = "Artista")
        resolver.invalidateVideo(song.id)
        assertEquals(song.id, provider.resolve(song)?.canvas?.songId)
    }
}
