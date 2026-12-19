package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import app.ondara.core.model.Song
import app.ondara.core.model.MusicVideoType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class StreamResolverTest {
    private var clock = 1_000_000L

    private fun stream(id: String, source: String, ttlMs: Long = 6 * 3_600_000L) =
        ResolvedStream(id, "https://x/$id?src=$source", "audio/webm", 160_000, clock + ttlMs, null, null, source)

    private inner class Fake(override val name: String, val fail: Boolean = false, val ttlMs: Long = 6 * 3_600_000L) : StreamStrategy {
        var calls = 0
        override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> {
            calls++
            delay(10)
            return if (fail) Result.failure(IllegalStateException("$name falló")) else Result.success(stream(videoId, name, ttlMs))
        }
    }

    private inner class Timed(override val name: String, val waitMs: Long) : StreamStrategy {
        var cancelled = false
        override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> {
            try {
                delay(waitMs)
                return Result.success(stream(videoId, name))
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
    }

    @Test
    fun `cambiar la preferencia resuelve de nuevo y conserva el respaldo`() = runTest {
        var youtube = false
        val resolver = StreamResolver(listOf(Fake("extension"), Fake("innertube")), cache(),
            clockMs = { testScheduler.currentTime }, youtubeFirst = { youtube })
        val original = resolver.resolve("v", AudioQuality.HIGH)
        assertEquals("extension", original.source)
        youtube = true
        val preferred = resolver.resolve("v", AudioQuality.HIGH)
        assertEquals("innertube", preferred.source)
        assertEquals("extension", resolver.resolveAfterFailure("v", AudioQuality.HIGH, preferred).source)
    }

    @Test
    fun `dentro de la ventana gana la mayor prioridad y se cancela el respaldo`() = runTest {
        val slow = Timed("respaldo", 3_000)
        val resolver = StreamResolver(listOf(Timed("preferida", 700), Timed("rápida", 100), slow), cache(),
            clockMs = { testScheduler.currentTime })
        assertEquals("preferida", resolver.resolve("v", AudioQuality.HIGH).source)
        assertEquals(700L, testScheduler.currentTime)
        assertTrue(slow.cancelled)
    }

    @Test
    fun `al cerrarse la ventana devuelve el mejor resultado disponible`() = runTest {
        val slow = Timed("preferida", 900)
        val resolver = StreamResolver(listOf(slow, Timed("media", 500), Timed("rápida", 30)), cache(),
            graceMs = 600, clockMs = { testScheduler.currentTime })
        assertEquals("media", resolver.resolve("v", AudioQuality.HIGH).source)
        assertEquals(600L, testScheduler.currentTime)
        assertTrue(slow.cancelled)
    }

    @Test
    fun `si la ventana queda vacia gana el primer exito posterior`() = runTest {
        val slow = Timed("preferida", 950)
        val resolver = StreamResolver(listOf(slow, Timed("segunda", 850)), cache(),
            clockMs = { testScheduler.currentTime })
        assertEquals("segunda", resolver.resolve("v", AudioQuality.HIGH).source)
        assertEquals(850L, testScheduler.currentTime)
        assertTrue(slow.cancelled)
    }

    @Test
    fun `los timeouts individuales se agregan sin cancelar al consumidor`() = runTest {
        val slow = Timed("lenta", 2_000)
        val resolver = StreamResolver(listOf(slow, Fake("fallida", true)), cache(), timeoutMs = 100,
            clockMs = { testScheduler.currentTime })
        val error = assertThrows<StreamUnavailableException> { resolver.resolve("v", AudioQuality.HIGH) }
        assertEquals(100L, testScheduler.currentTime)
        assertEquals(2, error.errors.size)
        assertTrue(error.errors.any { it is java.util.concurrent.TimeoutException })
        assertTrue(slow.cancelled)
    }

    @Test
    fun `la descarga vuelve a consultar la estrategia aunque la cache siga vigente`() = runTest {
        val strategy = Fake("audio")
        val resolver = StreamResolver(listOf(strategy), cache())
        resolver.resolve("v", AudioQuality.HIGH)
        resolver.resolveFresh("v", AudioQuality.HIGH)
        assertEquals(2, strategy.calls)
    }

    @Test
    fun `un candidato rechazado por el CDN deja paso al respaldo y no entra en caché`() = runTest {
        val resolution = StreamResolver(listOf(Fake("extension"), Fake("youtube")), cache(),
            clockMs = { testScheduler.currentTime }, validate = { candidate ->
                if (candidate.source == "extension") throw java.io.IOException("403")
            })
        assertEquals("youtube", resolution.resolve("v", AudioQuality.HIGH).source)
        assertEquals("youtube", resolution.cached("v", AudioQuality.HIGH)?.source)
    }

    @Test
    fun `la recuperación descarta el enlace fallido aunque lo devuelva otro proveedor`() = runTest {
        val rejected = stream("v", "primero")
        val mirror = object : StreamStrategy {
            override val name = "espejo"
            override suspend fun resolve(videoId: String, quality: AudioQuality) =
                Result.success(rejected.copy(source = name))
        }
        val resolution = StreamResolver(listOf(Fake("primero"), mirror, Fake("distinto")), cache(),
            clockMs = { testScheduler.currentTime })
        assertEquals(rejected, resolution.resolve("v", AudioQuality.HIGH))
        assertEquals("distinto", resolution.resolveAfterFailure("v", AudioQuality.HIGH, rejected).source)
    }

    @Test
    fun `una respuesta estrictamente de vídeo no gana la carrera de audio`() = runTest {
        val invalid = formats("vision", stream("v", "vision").copy(mimeType = "video/mp4; codecs=avc1"))
        val resolver = StreamResolver(listOf(invalid, Fake("respaldo")), cache())
        assertEquals("respaldo", resolver.resolve("v", AudioQuality.HIGH).source)
    }

    @Test
    fun `un rechazo del formato preferido conserva los otros formatos del cliente`() = runTest {
        val preferred = stream("v", "opus")
        val alternative = stream("v", "aac").copy(mimeType = "audio/mp4")
        val resolver = StreamResolver(listOf(formats("yt", preferred, alternative)), cache(), validate = {
            if (it == preferred) throw RejectedStreamProbe(403)
        })
        assertEquals(alternative, resolver.resolve("v", AudioQuality.HIGH))
    }

    @Test
    fun `si rechazan todos sus enlaces la estrategia se renueva y los pide una vez más`() = runTest {
        var fresh = false
        var refreshes = 0
        val strategy = object : StreamStrategy {
            override val name = "newpipe"
            override suspend fun resolve(videoId: String, quality: AudioQuality) =
                Result.success(stream(videoId, if (fresh) "nueva" else "vieja"))
            override suspend fun refresh(): Boolean {
                refreshes++
                fresh = true
                return true
            }
        }
        val resolver = StreamResolver(listOf(strategy), cache(), validate = {
            if (it.url.endsWith("vieja")) throw RejectedStreamProbe(403)
        })
        assertTrue(resolver.resolve("v", AudioQuality.HIGH).url.endsWith("nueva"))
        assertEquals(1, refreshes)
    }

    @Test
    fun `una estrategia que admite varias renovaciones pide enlaces hasta obtener uno valido`() = runTest {
        var extractions = 0
        val renewals = mutableListOf<Int>()
        val strategy = object : StreamStrategy {
            override val name = "newpipe"
            override suspend fun resolve(videoId: String, quality: AudioQuality) =
                Result.success(stream(videoId, "extraccion${++extractions}"))
            override suspend fun renew(attempt: Int): Boolean {
                renewals += attempt
                return attempt <= 3
            }
        }
        val resolver = StreamResolver(listOf(strategy), cache(), validate = {
            if (!it.url.endsWith("extraccion3")) throw RejectedStreamProbe(403)
        })
        assertTrue(resolver.resolve("v", AudioQuality.HIGH).url.endsWith("extraccion3"))
        assertEquals(listOf(1, 2), renewals)
    }

    @Test
    fun `reconoce el experimento de YouTube que solo sirve el inicio`() {
        val base = "https://rr1---sn.googlevideo.com/videoplayback?expire=1797650000&ei=x&c=VISIONOS"
        assertTrue(StreamUrls.servesOnlyPrefix("$base&fexp=51565115,52227522&rqh=1"))
        assertTrue(StreamUrls.servesOnlyPrefix("$base&fexp=51565115%2C52227522%2C52338435"))
        assertFalse(StreamUrls.servesOnlyPrefix("$base&fexp=51565116,52227521&rqh=1"))
        assertFalse(StreamUrls.servesOnlyPrefix("$base&fexp=152227522"))
        assertFalse(StreamUrls.servesOnlyPrefix(base))
    }

    @Test
    fun `un enlace marcado como solo inicio se rechaza sin sondearlo`() = runTest {
        val marked = stream("v", "yt").copy(url = "https://x/v?fexp=51565115,52227522")
        val clean = stream("v", "yt").copy(url = "https://x/v?fexp=51565116,52227521", mimeType = "audio/mp4")
        val probed = mutableListOf<String>()
        val resolver = StreamResolver(listOf(formats("yt", marked, clean)), cache(), validate = { probed += it.url })
        assertEquals(clean.url, resolver.resolve("v", AudioQuality.HIGH).url)
        assertEquals(listOf(clean.url), probed)
    }

    @Test
    fun `dos 403 seguidos descartan la extraccion sin sondear sus demas formatos`() = runTest {
        val probed = mutableListOf<String>()
        val formats = listOf("opus", "aac", "m4a").map { stream("v", it) }
        val resolver = StreamResolver(listOf(formats("yt", *formats.toTypedArray())), cache(), validate = {
            probed += it.url
            throw RejectedStreamProbe(403)
        })
        assertThrows<StreamUnavailableException> { resolver.resolve("v", AudioQuality.HIGH) }
        assertEquals(2, probed.size)
    }

    @Test
    fun `el progresivo queda detrás de la canción equivalente y se usa si es la única opción`() = runTest {
        val video = Song(id = "v", title = "Vídeo", artists = emptyList(), videoType = MusicVideoType.OFFICIAL_VIDEO)
        val muxed = stream("v", "yt").copy(mimeType = "video/mp4; codecs=avc1,mp4a.40.2")
        val strategy = object : StreamStrategy {
            override val name = "yt"
            override suspend fun resolve(videoId: String, quality: AudioQuality) =
                Result.success(if (videoId == "v") muxed else stream(videoId, "yt"))
        }
        val resolver = StreamResolver(listOf(strategy), cache(), findCounterpart = { "audio" })
        assertEquals("audio", resolver.resolve("v", AudioQuality.HIGH, video).videoId)
        val withoutCounterpart = StreamResolver(listOf(strategy), cache())
        assertEquals(muxed, withoutCounterpart.resolve("v", AudioQuality.HIGH, video))
    }

    @Test
    fun `200 416 y un timeout son ambiguos y no descartan el enlace si es el único`() = kotlinx.coroutines.runBlocking {
        for (status in listOf(200, 416, null)) {
            val candidate = stream("v", "yt").copy(contentLength = 100)
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val range = request.header("Range")
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .message("respuesta de prueba").body("".toResponseBody())
                if (range == "bytes=0-99") {
                    response.code(206).header("Content-Range", "bytes 0-99/100").build()
                } else {
                    assertEquals("bytes=99-99", range)
                    if (status == null) throw java.net.SocketTimeoutException()
                    response.code(status).build()
                }
            }.build()
            val resolver = StreamResolver(listOf(formats("yt", candidate)), cache(), validate = StreamProbe(client)::validate)
            assertEquals(candidate.url, resolver.resolve("v", AudioQuality.HIGH).url)
        }
    }

    @Test
    fun `un sondeo lento se repite y descarta el enlace que solo sirve el inicio`() = kotlinx.coroutines.runBlocking {
        val candidate = stream("v", "yt").copy(contentLength = 100)
        var tails = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .message("respuesta de prueba").body("".toResponseBody())
            if (request.header("Range") == "bytes=0-99") {
                response.code(206).header("Content-Range", "bytes 0-99/100").build()
            } else {
                // Primera conexión lenta, como en datos móviles; la segunda llega y el servidor rechaza el rango.
                if (++tails == 1) throw java.net.SocketTimeoutException()
                response.code(403).build()
            }
        }.build()
        val resolver = StreamResolver(listOf(formats("yt", candidate)), cache(), validate = StreamProbe(client)::validate)
        assertThrows<StreamUnavailableException> { resolver.resolve("v", AudioQuality.HIGH) }
        assertEquals(2, tails)
    }

    @Test
    fun `una respuesta parcial con HTML en el inicio no gana la carrera`() = kotlinx.coroutines.runBlocking {
        val blocked = stream("v", "vision")
        val audio = stream("v", "alternativa")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val html = request.url.toString() == blocked.url
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(206).message("prueba")
                .header("Content-Range", "bytes 0-4095/4096")
                .body((if (html) "<!doctype html>" else "audio de prueba").toResponseBody()).build()
        }.build()
        val resolver = StreamResolver(listOf(formats("vision", blocked), formats("alternativa", audio)), cache(),
            validate = StreamProbe(client)::validate)
        assertEquals(audio, resolver.resolve("v", AudioQuality.HIGH))
    }

    @Test
    fun `un candidato comprobado gana sobre un rango ambiguo`() = runTest {
        val resolver = StreamResolver(listOf(Fake("primero"), Fake("segundo")), cache(), validate = {
            if (it.source == "primero") throw InconclusiveStreamProbe(416)
        })
        assertEquals("segundo", resolver.resolve("v", AudioQuality.HIGH).source)
    }

    private fun formats(label: String, vararg values: ResolvedStream) = object : StreamStrategy {
        override val name = label
        override suspend fun resolve(videoId: String, quality: AudioQuality) = Result.success(values.first())
        override suspend fun candidates(videoId: String, quality: AudioQuality) = Result.success(values.toList())
    }

    private fun cache() = ResolvedStreamCache(capacity = 2, safetyMarginMs = 60_000) { clock }

    @Test
    fun `first successful strategy wins and result is cached`() = runTest {
        val a = Fake("a", fail = true)
        val b = Fake("b")
        val c = Fake("c")
        val resolver = StreamResolver(listOf(a, b, c), cache())
        assertEquals("b", resolver.resolve("v1", AudioQuality.HIGH).source)
        assertEquals("b", resolver.resolve("v1", AudioQuality.HIGH).source)
        assertEquals(1, a.calls)
        assertEquals(1, b.calls)
        assertEquals(1, c.calls)
    }

    @Test
    fun `all failures throw with every error collected`() = runTest {
        val resolver = StreamResolver(listOf(Fake("a", true), Fake("b", true)), cache())
        val e = assertThrows<StreamUnavailableException> { resolver.resolve("v1", AudioQuality.HIGH) }
        assertEquals(2, e.errors.size)
        assertFalse(resolver.prefetch("v1", AudioQuality.HIGH))
    }

    @Test
    fun `strategy that throws is treated as failure`() = runTest {
        val thrower = object : StreamStrategy {
            override val name = "boom"
            override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> = error("boom")
        }
        assertEquals("b", StreamResolver(listOf(thrower, Fake("b")), cache()).resolve("v", AudioQuality.HIGH).source)
    }

    @Test
    fun `expired entries are resolved again`() = runTest {
        val a = Fake("a", ttlMs = 120_000)
        val resolver = StreamResolver(listOf(a), cache())
        resolver.resolve("v1", AudioQuality.HIGH)
        clock += 30_000
        resolver.resolve("v1", AudioQuality.HIGH)
        assertEquals(1, a.calls)
        clock += 40_000 // quedan 50 s < margen de 60 s → caducada
        resolver.resolve("v1", AudioQuality.HIGH)
        assertEquals(2, a.calls)
    }

    @Test
    fun `403 recovery skips the failed strategy and replaces the cache entry`() = runTest {
        val a = Fake("a")
        val b = Fake("b")
        val resolver = StreamResolver(listOf(a, b), cache())
        val first = resolver.resolve("v1", AudioQuality.HIGH)
        val second = resolver.resolveAfterFailure("v1", AudioQuality.HIGH, first)
        assertEquals("b", second.source)
        assertEquals("b", resolver.cached("v1", AudioQuality.HIGH)?.source)
        assertEquals(1, a.calls)
    }

    @Test
    fun `el reintento rechaza el mismo enlace caducado`() = runTest {
        val only = Fake("única")
        val resolver = StreamResolver(listOf(only), cache())
        val failed = resolver.resolve("v", AudioQuality.HIGH)
        assertThrows<StreamUnavailableException> { resolver.resolveAfterFailure("v", AudioQuality.HIGH, failed) }
        assertEquals(2, only.calls)
        assertNull(resolver.cached("v", AudioQuality.HIGH))
    }

    @Test
    fun `renueva con el proveedor original cuando el respaldo falla`() = runTest {
        var generation = 0
        val provider = object : StreamStrategy {
            override val name = "original"
            override suspend fun resolve(videoId: String, quality: AudioQuality) =
                Result.success(stream(videoId, name).copy(url = "https://audio.test/${++generation}"))
        }
        val resolver = StreamResolver(listOf(provider, Fake("respaldo", fail = true)), cache())
        val first = resolver.resolve("v", AudioQuality.NORMAL)
        val renewed = resolver.resolveAfterFailure("v", AudioQuality.NORMAL, first)
        assertEquals("https://audio.test/2", renewed.url)
        assertEquals(renewed, resolver.cached("v", AudioQuality.NORMAL))
    }

    @Test
    fun `concurrent resolves of the same id hit the network once`() = runTest {
        val a = Fake("a")
        val resolver = StreamResolver(listOf(a), cache())
        List(8) { async { resolver.resolve("v1", AudioQuality.HIGH) } }.awaitAll()
        assertEquals(1, a.calls)
    }

    @Test
    fun `cache evicts least recently used`() {
        val cache = cache()
        cache.put("1", stream("1", "a"))
        cache.put("2", stream("2", "a"))
        cache.get("1")
        cache.put("3", stream("3", "a"))
        assertNull(cache.get("2"))
        assertTrue(cache.get("1") != null && cache.get("3") != null)
        assertEquals(2, cache.size)
    }

    @Test
    fun `expire is read from the url`() {
        assertEquals(1_794_800_000_000, StreamUrls.expiresAtMs("https://r1.googlevideo.com/videoplayback?expire=1794800000&ei=x"))
        assertEquals(1_794_800_000_000, StreamUrls.expiresAtMs("https://r1.googlevideo.com/videoplayback/expire/1794800000/ei/x"))
        assertEquals(5 * 3_600_000L + 7, StreamUrls.expiresAtMs("https://example.com/a.mp3", nowMs = 7))
    }

    @Test
    fun `quality selection prefers opus and respects the cap`() {
        val list = listOf(
            AudioCandidate("aac128", "audio/mp4", 130_567, null, null),
            AudioCandidate("opus50", "audio/webm; codecs=opus", 54_440, null, null),
            AudioCandidate("opus160", "audio/webm; codecs=opus", 146_698, null, null),
            AudioCandidate("aac48", "audio/mp4", 50_068, null, null),
        )
        assertEquals("opus160", list.pick(AudioQuality.HIGH)?.url)
        assertEquals("opus50", list.pick(AudioQuality.LOW)?.url)
        assertEquals("aac128", list.filter { "mp4" in it.mimeType && it.bitrate > 100_000 }.pick(AudioQuality.LOW)?.url)
        assertNull(emptyList<AudioCandidate>().pick(AudioQuality.HIGH))
    }

    @Test
    fun `innertube player response is parsed`() {
        val json = Json.parseToJsonElement(
            """
            {"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"abc","musicVideoType":"MUSIC_VIDEO_TYPE_OMV"},
             "playerConfig":{"audioConfig":{"loudnessDb":3.5}},
             "streamingData":{"adaptiveFormats":[
               {"itag":137,"mimeType":"video/mp4; codecs=\"avc1\"","bitrate":4000000,"url":"https://v"},
               {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":130567,"contentLength":"4025466","url":"https://a/140?expire=1794800000"},
               {"itag":251,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":146698,"averageBitrate":127900,"contentLength":"4149227","url":"https://a/251?expire=1794800000"},
               {"itag":250,"mimeType":"audio/webm; codecs=\"opus\"","bitrate":72677,"signatureCipher":"s=..."}
             ]}}
            """.trimIndent(),
        ).jsonObject
        val strategy = InnerTubeClientStrategy(io.mockk.mockk())
        val s = strategy.parse("abc", json, AudioQuality.HIGH, "ANDROID")
        assertEquals("https://a/251?expire=1794800000", s.url)
        assertEquals(251, s.itag)
        assertEquals(127_900, s.bitrate)
        assertEquals(3.5f, s.loudnessDb)
        assertEquals(4_149_227L, s.contentLength)
        assertEquals(1_794_800_000_000, s.expiresAtMs)
        val blocked = Json.parseToJsonElement("""{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"bot"}}""").jsonObject
        assertThrows<IllegalStateException> { strategy.parse("abc", blocked, AudioQuality.HIGH, "ANDROID_VR") }
    }
}
