package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SharedResolutionTest {
    private class Strategy : StreamStrategy {
        override val name = "newpipe"
        val calls = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        var fail = false
        var mime = "audio/webm"
        var substitute: String? = null
        override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> {
            calls += videoId
            try {
                delay(80)
                if (fail) return Result.failure(IOException("error simulado"))
                return Result.success(ResolvedStream(substitute ?: videoId, "https://example.test/$videoId?sig=${calls.size}",
                    mime, 96_000, Long.MAX_VALUE, null, 65_536, name))
            } catch (e: CancellationException) {
                cancelled += videoId
                throw e
            }
        }
    }

    private val high = AudioQuality.HIGH

    @Test
    fun `el fallo se comparte sin convertir la cola de esperas en reintentos`() = runTest {
        val strategy = Strategy().apply { fail = true }
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        val errors = List(5) { async { runCatching { resolver.resolve("id", high) }.exceptionOrNull() } }.awaitAll()
        assertTrue(errors.all { it is StreamUnavailableException })
        assertEquals(listOf("id"), strategy.calls)
        strategy.fail = false
        assertEquals("id", resolver.resolve("id", high).videoId)
        assertEquals(2, strategy.calls.size)
    }

    @Test
    fun `una precarga cancelada no interrumpe el salto que ya consume la misma petición`() = runTest {
        val strategy = Strategy()
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        val prefetch = async { resolver.prefetch("v", high) }
        delay(10)
        val playing = async { resolver.resolve("v", high) }
        delay(10)
        prefetch.cancelAndJoin()
        assertEquals("v", playing.await().videoId)
        assertTrue(strategy.cancelled.isEmpty())
        assertEquals(listOf("v"), strategy.calls)
    }

    @Test
    fun `A B C cancela la red obsoleta y solo entrega C`() = runTest {
        val strategy = Strategy()
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        for (id in listOf("A", "B")) {
            val request = async { resolver.resolve(id, high) }
            delay(10)
            request.cancelAndJoin()
        }
        assertEquals("C", resolver.resolve("C", high).videoId)
        assertEquals(listOf("A", "B"), strategy.cancelled)
        assertNull(resolver.cached("A", high))
        assertNull(resolver.cached("B", high))
        assertEquals(100L, testScheduler.currentTime)
    }

    @Test
    fun `la precarga mínima no sondea audio ni publica URL hasta validar al tocar`() = runTest {
        val strategy = Strategy()
        var probes = 0
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache(), validate = { probes++ })
        resolver.prefetchMetadata("id", high)
        assertNull(resolver.cached("id", high))
        assertEquals(0, probes)
        resolver.resolve("id", high)
        assertEquals(1, probes)
        assertEquals(1, strategy.calls.size)
    }

    @Test
    fun `cambiar proveedor o calidad separa las resoluciones y renovar no cambia de grabación ni códec`() = runTest {
        val strategy = Strategy()
        var endpoint = "uno"
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache(), providerKey = { endpoint })
        resolver.resolve("id", high)
        resolver.resolve("id", AudioQuality.LOW)
        endpoint = "dos"
        val selected = resolver.resolve("id", high)
        assertEquals(3, strategy.calls.size)
        strategy.substitute = "otro"
        assertThrows<StreamUnavailableException> { resolver.resolveAfterFailure("id", high, selected) }
        strategy.substitute = null
        strategy.mime = "audio/mp4"
        assertThrows<StreamUnavailableException> { resolver.resolveAfterFailure("id", high, selected) }
        assertNull(resolver.cached("id", high))
    }

    @Test
    fun `la descarga renueva la firma aunque NewPipe sea el único proveedor`() = runTest {
        val strategy = Strategy()
        val resolver = StreamResolver(listOf(strategy), ResolvedStreamCache())
        val first = resolver.resolveFresh("id", high)
        val renewed = resolver.resolveSkipping("id", high, strategy.name)
        assertTrue(first.url != renewed.url)
        assertEquals(2, strategy.calls.size)
    }

    @Test
    fun `no publica bytes si el último fragmento devuelve 403 incluso con inicio ambiguo`() = runBlocking {
        for (first in listOf(200, 206)) {
            val stream = ResolvedStream("id", "https://example.test/id", "audio/webm", 96_000, Long.MAX_VALUE, null, 8_192, "newpipe")
            val probe = StreamProbe(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val tail = request.header("Range") == "bytes=8191-8191"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("simulado")
                    .code(if (tail) 403 else first).header("Content-Range", "bytes 0-4095/8192")
                    .body(ByteArray(4096).toResponseBody()).build()
            }.build())
            val error = assertThrows<RejectedStreamProbe> { probe.validate(stream) }
            assertEquals(403, error.status)
            assertNull(probe.takePrefix(stream))
        }
    }

    @Test
    fun `un 429 no se repite para cada formato ni para el progresivo`() = runTest {
        val stream = ResolvedStream("id", "https://example.test/id", "audio/webm", 96_000, Long.MAX_VALUE, null, 8_192, "newpipe")
        val provider = object : StreamStrategy {
            override val name = "newpipe"
            override suspend fun resolve(videoId: String, quality: AudioQuality) = Result.success(stream)
            override suspend fun candidates(videoId: String, quality: AudioQuality) = Result.success(listOf(
                stream, stream.copy(itag = 251), stream.copy(mimeType = "video/mp4; codecs=avc1,mp4a.40.2"),
            ))
        }
        var attempts = 0
        val resolver = StreamResolver(listOf(provider), ResolvedStreamCache(), validate = {
            attempts++
            throw StreamHttpException(429, "9")
        })
        val error = assertThrows<StreamUnavailableException> { resolver.resolve("id", high) }
        assertEquals(1, attempts)
        assertEquals("9", error.errors.filterIsInstance<StreamHttpException>().single().retryAfter)
        assertNull(resolver.cached("id", high))
    }
}
