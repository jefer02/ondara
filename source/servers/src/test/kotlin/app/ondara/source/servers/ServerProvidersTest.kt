package app.ondara.source.servers

import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind

import app.ondara.core.domain.provider.StreamingTier
import app.ondara.core.domain.provider.pickCandidate
import app.ondara.core.model.badgeFor
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.Url
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class ServerProvidersTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")
    private val requests = mutableListOf<Url>()

    private fun client(handler: MockRequestHandleScope.(HttpRequestData) -> io.ktor.client.request.HttpResponseData) =
        HttpClient(MockEngine { req -> requests += req.url; handler(req) })

    private fun ok(body: String) = """{"subsonic-response":{"status":"ok","version":"1.16.1","type":"navidrome","serverVersion":"0.55",$body}}"""
    private val ping = ok(""""openSubsonic":true""")
    private val subsonic = ServerConfig("nd", ServerKind.SUBSONIC, "Navidrome", "music.example.org/", "ana")

    @Test fun `normaliza URLs`() {
        assertEquals("https://music.example.org", normalizeBaseUrl(" music.example.org/rest/ "))
        assertEquals("http://10.0.0.2:4533", normalizeBaseUrl("http://10.0.0.2:4533/"))
        assertEquals("https://addon.example", normalizeBaseUrl("addon.example/manifest.json"))
    }

    @Test fun `subsonic firma con token y sal, nunca envía la contraseña`() = runTest {
        val provider = SubsonicProvider(subsonic, { "s3cr3t" }, client { respond(ping, headers = jsonHeaders) })
        assertEquals("Navidrome 1.16.1", provider.testConnection().getOrThrow())
        val url = requests.single()
        assertEquals("/rest/ping.view", url.encodedPath)
        val salt = url.parameters["s"]!!
        assertEquals(SubsonicProvider.md5Hex("s3cr3t$salt"), url.parameters["t"])
        assertNull(url.parameters["p"])
        assertEquals("ana", url.parameters["u"])
        assertTrue(provider.ready.value)
    }

    @Test fun `credenciales incorrectas dan un error legible`() = runTest {
        val provider = SubsonicProvider(subsonic, { "mal" }, client {
            respond("""{"subsonic-response":{"status":"failed","error":{"code":40,"message":"Wrong username or password"}}}""", headers = jsonHeaders)
        })
        val error = provider.testConnection().exceptionOrNull()
        assertEquals("Usuario o contraseña incorrectos", error?.message)
        assertFalse(provider.ready.value)
    }

    @Test fun `sin token admitido reintenta con contraseña codificada`() = runTest {
        var calls = 0
        val provider = SubsonicProvider(subsonic, { "pw" }, client {
            calls++
            if (calls == 1) respond("""{"subsonic-response":{"status":"failed","error":{"code":41}}}""", headers = jsonHeaders)
            else respond(ping, headers = jsonHeaders)
        })
        provider.testConnection().getOrThrow()
        assertEquals("enc:7077", requests.last().parameters["p"])
    }

    @Test fun `por http no envía la contraseña tal cual sin el segundo aviso`() = runTest {
        val http = subsonic.copy(baseUrl = "http://192.168.1.5:4533")
        val provider = SubsonicProvider(http, { "pw" }, client {
            respond("""{"subsonic-response":{"status":"failed","error":{"code":41}}}""", headers = jsonHeaders)
        })
        val error = provider.testConnection().exceptionOrNull()
        assertTrue(error is app.ondara.core.domain.provider.PlainPasswordOverHttpException, "$error")
        assertTrue(requests.none { it.parameters["p"] != null })
        assertNull(provider.artworkUrl("c1")?.let { Url(it).parameters["p"] })
    }

    @Test fun `por http con el segundo aviso aceptado sí usa p=enc`() = runTest {
        var calls = 0
        val http = subsonic.copy(baseUrl = "http://192.168.1.5:4533", plainPasswordOverHttp = true)
        val provider = SubsonicProvider(http, { "pw" }, client {
            calls++
            if (calls == 1) respond("""{"subsonic-response":{"status":"failed","error":{"code":41}}}""", headers = jsonHeaders)
            else respond(ping, headers = jsonHeaders)
        })
        provider.testConnection().getOrThrow()
        assertEquals("enc:7077", requests.last().parameters["p"])
        assertEquals("http", requests.last().protocol.name)
    }

    @Test fun `servidor caído`() = runTest {
        val provider = SubsonicProvider(subsonic, { "pw" }, client { respond("", HttpStatusCode.BadGateway) })
        assertEquals("Navidrome respondió HTTP 502", provider.testConnection().exceptionOrNull()?.message)
    }

    @Test fun `FLAC 24-96 ofrece el original como Lossless y transcodificaciones`() = runTest {
        val song = ok(
            """"song":{"id":"42","title":"Sonata","artist":"Ana","albumId":"a1","album":"Disco","duration":180,""" +
                """"suffix":"flac","contentType":"audio/flac","bitRate":2900,"bitDepth":24,"samplingRate":96000,""" +
                """"channelCount":2,"coverArt":"al-a1"}""",
        )
        val provider = SubsonicProvider(subsonic, { "pw" }, client { respond(song, headers = jsonHeaders) })
        val candidates = provider.streamCandidates("srv.nd:42")
        assertEquals(listOf(StreamingTier.LOSSLESS, StreamingTier.HIGH, StreamingTier.MEDIUM, StreamingTier.LOW), candidates.map { it.tier })
        val lossless = candidates.first()
        assertEquals("raw", Url(lossless.url).parameters["format"])
        assertEquals("42", Url(lossless.url).parameters["id"])
        assertEquals("Hi-Res 24/96", badgeFor(lossless.quality)?.label)
        assertNull(badgeFor(candidates[1].quality))
        assertEquals("160", Url(pickCandidate(candidates, StreamingTier.MEDIUM)!!.url).parameters["maxBitRate"])
    }

    @Test fun `MP3 original nunca se ofrece como Lossless`() = runTest {
        val song = ok(""""song":{"id":"7","title":"x","suffix":"mp3","bitRate":320,"samplingRate":44100}""")
        val provider = SubsonicProvider(subsonic, { "pw" }, client { respond(song, headers = jsonHeaders) })
        val candidates = provider.streamCandidates("srv.nd:7")
        assertFalse(candidates.any { it.tier == StreamingTier.LOSSLESS })
        assertEquals("raw", Url(pickCandidate(candidates, StreamingTier.LOSSLESS)!!.url).parameters["format"])
    }

    @Test fun `búsqueda con ids prefijados`() = runTest {
        val body = ok(""""searchResult3":{"song":[{"id":"1","title":"Uno","artist":"Ana","artistId":"ar1","albumId":"al1","album":"A","coverArt":"c1"}],"album":[{"id":"al1","name":"A","year":2020}],"artist":[{"id":"ar1","name":"Ana"}]}""")
        val provider = SubsonicProvider(subsonic, { "pw" }, client { respond(body, headers = jsonHeaders) })
        val result = provider.search("uno")
        assertEquals("srv.nd:1", result.songs.single().id)
        assertEquals("srv.nd:al1", result.songs.single().album?.id)
        // La portada se guarda como referencia sin credenciales; la URL firmada solo se calcula al descargarla.
        assertEquals(app.ondara.core.model.ArtworkRef.of("srv.nd", "c1"), result.songs.single().thumbnailUrl)
        val signed = Url(provider.artworkUrl("c1")!!)
        assertEquals("/rest/getCoverArt.view", signed.encodedPath)
        assertEquals("c1", signed.parameters["id"])
        assertEquals(2020, result.albums.single().year)
        assertEquals("Ana", result.artists.single().name)
    }

    @Test fun `sin contraseña guardada`() = runTest {
        val provider = SubsonicProvider(subsonic, { null }, client { respond(ping, headers = jsonHeaders) })
        assertThrows<ServerException> { provider.search("x") }
    }

    private val jellyfin = ServerConfig("jf", ServerKind.JELLYFIN, "Jellyfin", "https://jf.example", "ana")

    @Test fun `jellyfin inicia sesión y entrega el original sin transcodificar`() = runTest {
        val provider = JellyfinProvider(jellyfin, { "pw" }, client { req ->
            when {
                req.url.encodedPath.endsWith("AuthenticateByName") -> respond("""{"AccessToken":"tok","User":{"Id":"u1"}}""", headers = jsonHeaders)
                else -> respond(
                    """{"Id":"s1","Name":"Uno","RunTimeTicks":1800000000,"MediaSources":[{"Container":"flac","MediaStreams":[{"Type":"Audio","Codec":"flac","BitDepth":16,"SampleRate":44100,"Channels":2}]}]}""",
                    headers = jsonHeaders,
                )
            }
        }, deviceId = "dev")
        val candidates = provider.streamCandidates("srv.jf:s1")
        val original = candidates.first()
        assertEquals(StreamingTier.LOSSLESS, original.tier)
        assertEquals("/Audio/s1/stream", Url(original.url).encodedPath)
        assertEquals("true", Url(original.url).parameters["static"])
        assertEquals("Lossless 16/44,1", badgeFor(original.quality)?.label)
        assertTrue(original.headers.getValue("Authorization").contains("Token=\"tok\""))
        assertEquals(1, requests.count { it.encodedPath.endsWith("AuthenticateByName") })
    }

    @Test fun `jellyfin con contraseña incorrecta`() = runTest {
        val provider = JellyfinProvider(jellyfin, { "mal" }, client { respond("", HttpStatusCode.Unauthorized) }, deviceId = "dev")
        assertEquals("Usuario o contraseña incorrectos", provider.testConnection().exceptionOrNull()?.message)
    }

    private val addon = ServerConfig("ad", ServerKind.ADDON, "Mi extensión", "https://addon.example")

    @Test fun `extensión valida manifest, busca y rechaza URLs no http`() = runTest {
        val provider = AddonProvider(addon, { null }, client { req ->
            when (req.url.encodedPath) {
                "/manifest.json" -> respond("""{"id":"x","name":"Demo","version":"1.0"}""", headers = jsonHeaders)
                "/search" -> respond("""{"tracks":[{"id":"t1","title":"Uno","artist":"Ana","duration":200}]}""", headers = jsonHeaders)
                else -> when (req.url.parameters["quality"]) {
                    "LOSSLESS" -> respond("""{"url":"https://cdn.example/t1.flac","codec":"flac","quality":"24bit/96kHz"}""", headers = jsonHeaders)
                    "HIGH" -> respond("""{"url":"file:///sdcard/robado.mp3","codec":"mp3"}""", headers = jsonHeaders)
                    else -> respond("", HttpStatusCode.NotFound)
                }
            }
        })
        assertEquals("Demo 1.0", provider.testConnection().getOrThrow())
        assertEquals("srv.ad:t1", provider.search("uno").songs.single().id)
        val candidates = provider.streamCandidates("srv.ad:t1")
        assertEquals(1, candidates.size)
        assertEquals("Hi-Res 24/96", badgeFor(candidates.single().quality)?.label)
        assertNull(candidates.single().cacheKey)
    }

    @Test fun `extensión que declara lossless en un MP3`() = runTest {
        val provider = AddonProvider(addon, { null }, client { respond("""{"url":"https://cdn.example/a.mp3","codec":"mp3","quality":"LOSSLESS 24bit/96kHz"}""", headers = jsonHeaders) })
        assertTrue(provider.streamCandidates("srv.ad:a").none { badgeFor(it.quality) != null })
    }

    @Test fun `códecs`() {
        assertEquals("FLAC", codecName("audio/x-flac"))
        assertEquals("ALAC", codecName("alac"))
        assertEquals("Opus", codecName("opus"))
        assertTrue(codecIsLossless(codecName("wav")))
        assertFalse(codecIsLossless(codecName("m4a")))
    }
}
