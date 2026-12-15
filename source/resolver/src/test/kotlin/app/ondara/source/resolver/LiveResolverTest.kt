package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import app.ondara.core.network.HttpClientFactory
import app.ondara.source.innertube.InnerTubeClient
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** Pruebas contra YouTube real. Solo corren con `ONDARA_LIVE=1` (no en CI: dependen de la red). */
@EnabledIfEnvironmentVariable(named = "ONDARA_LIVE", matches = "1")
class LiveResolverTest {
    private val okHttp = HttpClientFactory.okHttp()
    private val innerTube = InnerTubeClient(HttpClientFactory.create(okHttp))

    private fun assertPlayable(strategy: StreamStrategy) = runBlocking {
        val stream = strategy.resolve("5NV6Rdv1a3I", AudioQuality.HIGH).getOrThrow()
        println("${strategy.name}: ${stream.mimeType} ${stream.bitrate} bps loud=${stream.loudnessDb} len=${stream.contentLength}")
        val request = Request.Builder().url(stream.url).header("Range", "bytes=0-2047").build()
        okHttp.newCall(request).execute().use { assertTrue(it.code in 200..299, "HTTP ${it.code}") }
        assertTrue(stream.expiresAtMs > System.currentTimeMillis())
    }

    @Test
    fun `newpipe resolves a playable url`() = assertPlayable(NewPipeStrategy(okHttp))

    @Test
    fun `innertube resolves a playable url`() = assertPlayable(InnerTubeClientStrategy(innerTube))

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = ["m7TDmAsgVfA", "6geljA2OZSY", "hHXPlvynWIQ", "aqs0aXBBC8g"])
    fun `la pista continua despues del prefijo precargado`(id: String) = runBlocking {
        // Mismo orden y sondeo que la app: NewPipe primero y los clientes directos como respaldo.
        val resolver = StreamResolver(
            listOf(NewPipeStrategy(okHttp), InnerTubeClientStrategy(innerTube)), ResolvedStreamCache(),
            timeoutMs = 15_000, validate = StreamProbe(okHttp)::validate,
        )
        fun readTail(stream: app.ondara.core.model.ResolvedStream): Int {
            val offset = 256L * 1024
            val length = requireNotNull(stream.contentLength)
            val request = Request.Builder().url(stream.url).header("Range", "bytes=$offset-${length - 1}").build()
            return okHttp.newCall(request).execute().use { response ->
                if (response.code == 206) {
                    org.junit.jupiter.api.Assertions.assertEquals(length - offset, response.body.byteStream().copyTo(java.io.OutputStream.nullOutputStream()))
                }
                println("$id ${stream.source} HTTP ${response.code}")
                response.code
            }
        }
        val stream = resolver.resolve(id, AudioQuality.NORMAL)
        val status = readTail(stream)
        assertTrue(status == 206, "HTTP $status desde ${stream.source}")
    }

    @Test
    fun `catalog endpoints answer`() = runBlocking {
        assertTrue(innerTube.home(0).isNotEmpty())
        assertTrue(innerTube.next("5NV6Rdv1a3I").size > 5)
        println("lyrics: " + innerTube.lyrics("5NV6Rdv1a3I")?.take(60))
    }
}
