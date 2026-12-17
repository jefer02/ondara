package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StartupLatencyTest {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `el sondeo solapa un viaje de red por pista`() = runTest {
        for (red in listOf(
            Red("wifi", 60, 30, 100),
            Red("móvil limitada", 220, 180, 600),
        )) {
            suspend fun lista(paralelo: Boolean): List<Long> {
                val provider = object : StreamStrategy {
                    override val name = "fixture"
                    override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> {
                        delay(red.resolucion)
                        return Result.success(ResolvedStream(videoId, "https://example.test/$videoId", "audio/webm",
                            96_000, Long.MAX_VALUE, null, 65_536, name))
                    }
                }
                val resolver = StreamResolver(listOf(provider), ResolvedStreamCache(), clockMs = { testScheduler.currentTime },
                    validate = {
                        if (paralelo) validateStreamRanges(65_535) { _, _, _ -> delay(red.latencia); 206 }
                        else repeat(2) { delay(red.latencia) }
                    })
                return listOf("uno", "dos", "tres").map { id ->
                    val toca = testScheduler.currentTime
                    resolver.resolve(id, AudioQuality.HIGH)
                    delay(red.buffer)
                    testScheduler.currentTime - toca
                }
            }
            val antes = lista(false)
            val despues = lista(true)
            assertEquals(List(3) { red.latencia }, antes.zip(despues) { a, b -> a - b })
            println("${red.nombre}, tiempo hasta audio simulado en ms: $antes → $despues")
        }
    }

    private data class Red(val nombre: String, val resolucion: Long, val latencia: Long, val buffer: Long)
}
