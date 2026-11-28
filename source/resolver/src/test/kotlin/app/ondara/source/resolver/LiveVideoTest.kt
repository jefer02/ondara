package app.ondara.source.resolver

import app.ondara.core.network.HttpClientFactory
import app.ondara.source.innertube.InnerTubeClient
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/** Diagnóstico en vivo (`ONDARA_LIVE=1`): ¿las URLs de vídeo de cada estrategia se pueden descargar como lo hace el reproductor? */
@EnabledIfEnvironmentVariable(named = "ONDARA_LIVE", matches = "1")
class LiveVideoTest {
    private val okHttp = HttpClientFactory.okHttp()
    private val innerTube = InnerTubeClient(HttpClientFactory.create(okHttp))
    private val ids = listOf("kJQP7kiw5Fk", "JGwWNGJdvx8")

    private fun probe(label: String, stream: VideoStream?) {
        if (stream == null) return println("OndaraVideo $label: sin stream")
        fun get(range: String?, limit: Long) = runCatching {
            val b = Request.Builder().url(stream.url)
            if (range != null) b.header("Range", range)
            okHttp.newCall(b.build()).execute().use { r ->
                val src = r.body!!.source()
                var read = 0L
                while (read < limit && src.request(1)) { val n = minOf(limit - read, src.buffer.size); src.skip(n); read += n }
                "${r.code}/${read / 1024}KiB"
            }
        }.getOrElse { "EXC ${it.message}" }
        val code = "b0=" + get("bytes=0-524287", 600_000) + " b2=" + get("bytes=524288-1048575", 600_000) + " open=" + get("bytes=0-", 3_000_000) + " none=" + get(null, 3_000_000) + " mid=" + get("bytes=4000000-", 1_000_000)
        println("OndaraVideo $label: ${stream.width}x${stream.height} ${stream.mimeType} → $code · ${stream.url.substringAfter("?").split("&").filter { it.startsWith("c=") || it.startsWith("pot") }}")
    }

    @Test
    fun `audio urls`() = runBlocking {
        for (id in ids) {
            val a = InnerTubeClientStrategy(innerTube).resolve(id, app.ondara.core.model.AudioQuality.HIGH).getOrNull() ?: continue
            probe("audio-innertube $id", VideoStream(a.url, a.mimeType, 0, 0, a.bitrate, true))
        }
    }

    @Test
    fun `video urls`() = runBlocking {
        val strategies: List<VideoStreamStrategy> = listOf(InnerTubeClientStrategy(innerTube), NewPipeStrategy(okHttp))
        for (id in ids) for (s in strategies) {
            val r = s.resolveVideo(id)
            r.exceptionOrNull()?.let { println("OndaraVideo ${s.name} $id: fallo ${it.message?.take(120)}") }
            r.getOrNull()?.let {
                println("OndaraVideo ${s.name} $id: art=${it.isArtTrack} source=${it.source}")
                probe("${s.name} $id videoOnly", it.videoOnly)
                probe("${s.name} $id muxed", it.muxed)
            }
        }
    }
}
