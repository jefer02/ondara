package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import app.ondara.core.network.HttpClientFactory
import app.ondara.source.innertube.InnerTubeClient
import app.ondara.source.innertube.YouTubeClient
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** Mide en la JVM cuánto tarda cada estrategia (`ONDARA_LIVE=1`). Diagnóstico de v5 (arranque lento). */
@EnabledIfEnvironmentVariable(named = "ONDARA_LIVE", matches = "1")
class LivePerfTest {
    private val okHttp = HttpClientFactory.okHttp()
    private val innerTube = InnerTubeClient(HttpClientFactory.create(okHttp))
    private val ids = listOf("5NV6Rdv1a3I", "kJQP7kiw5Fk", "JGwWNGJdvx8")

    private inline fun <T> timed(label: String, block: () -> T): T {
        val t0 = System.nanoTime()
        val r = runCatching(block)
        println("OndaraPerf $label: ${(System.nanoTime() - t0) / 1_000_000} ms ${r.exceptionOrNull()?.message?.take(80) ?: ""}")
        return r.getOrThrow()
    }

    @Test
    fun `strategy timings`() = runBlocking {
        val newPipe = NewPipeStrategy(okHttp)
        for (id in ids) {
            val s = runCatching { timed("newpipe $id") { newPipe.resolve(id, AudioQuality.HIGH).getOrThrow() } }.getOrNull()
            s?.let { println("   newpipe ${it.mimeType} ${it.bitrate}") }
            for (c in YouTubeClient.PLAYER_ROTATION) {
                val one = InnerTubeClientStrategy(innerTube, listOf(c))
                val r = runCatching { timed("innertube-${c.name} $id") { one.resolve(id, AudioQuality.HIGH).getOrThrow() } }.getOrNull()
                r?.let { println("   ${c.name} ${it.mimeType} ${it.bitrate}") }
                if (r != null) timed("first-byte-${c.name} $id") {
                    okHttp.newCall(Request.Builder().url(r.url).header("Range", "bytes=0-65535").build()).execute().use { it.body?.bytes()?.size }
                }
            }
            runCatching { timed("video innertube $id") { InnerTubeClientStrategy(innerTube).resolveVideo(id).getOrThrow() } }
            runCatching { timed("video newpipe $id") { newPipe.resolveVideo(id).getOrThrow() } }
        }
    }
}
