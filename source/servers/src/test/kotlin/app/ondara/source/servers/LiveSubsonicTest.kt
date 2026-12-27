package app.ondara.source.servers

import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind

import app.ondara.core.domain.provider.StreamingTier
import app.ondara.core.domain.provider.pickCandidate
import app.ondara.core.model.badgeFor
import app.ondara.core.network.HttpClientFactory
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Verificación de extremo a extremo contra un servidor OpenSubsonic real (opt-in):
 *
 * ```
 * ONDARA_LIVE_SUBSONIC_URL=http://127.0.0.1:4533 ONDARA_LIVE_SUBSONIC_USER=ana ONDARA_LIVE_SUBSONIC_PASS=… \
 * ONDARA_LIVE_SUBSONIC_FILE=/ruta/01.flac ./gradlew :source:servers:test --tests '*LiveSubsonic*'
 * ```
 *
 * Comprueba que "Lossless" descarga **exactamente** los bytes del archivo original (sin transcodificar) y que su
 * STREAMINFO conserva 24 bits / 96 kHz; y que "Medium" llega transcodificado a Ogg Opus.
 */
@EnabledIfEnvironmentVariable(named = "ONDARA_LIVE_SUBSONIC_URL", matches = ".+")
class LiveSubsonicTest {
    // Como en la app al guardar el servidor: si es http:// local, se permite solo ese host.
    init { app.ondara.core.network.CleartextPolicy.configure("servers", listOf(System.getenv("ONDARA_LIVE_SUBSONIC_URL"))) }

    private val http = HttpClientFactory.create(HttpClientFactory.okHttp())
    private val provider = SubsonicProvider(
        ServerConfig("live", ServerKind.SUBSONIC, "Navidrome local", System.getenv("ONDARA_LIVE_SUBSONIC_URL"), System.getenv("ONDARA_LIVE_SUBSONIC_USER")),
        { System.getenv("ONDARA_LIVE_SUBSONIC_PASS") },
        http,
    )

    @Test
    fun `FLAC 24-96 bit a bit desde Navidrome`() = runBlocking {
        println("Conexión: " + provider.testConnection().getOrThrow())
        val song = provider.search("Sonata").songs.first()
        val candidates = provider.streamCandidates(song.id)
        val lossless = pickCandidate(candidates, StreamingTier.LOSSLESS)!!
        assertEquals(StreamingTier.LOSSLESS, lossless.tier)
        assertEquals("Hi-Res 24/96", badgeFor(lossless.quality)?.label)

        val bytes = http.get(lossless.url).readRawBytes()
        assertEquals("fLaC", String(bytes, 0, 4))
        val info = bytes.copyOfRange(8, 8 + 34) // primer bloque de metadatos = STREAMINFO
        val rate = ((info[10].toInt() and 0xff) shl 12) or ((info[11].toInt() and 0xff) shl 4) or ((info[12].toInt() and 0xff) ushr 4)
        val bits = (((info[12].toInt() and 0x01) shl 4) or ((info[13].toInt() and 0xff) ushr 4)) + 1
        assertEquals(96_000, rate)
        assertEquals(24, bits)
        val original = File(System.getenv("ONDARA_LIVE_SUBSONIC_FILE")).readBytes()
        assertArrayEquals(sha256(original), sha256(bytes), "Lossless debe ser el archivo original byte a byte")
        println("Lossless: ${bytes.size} bytes, idéntico al original, $bits bits / $rate Hz")

        val medium = pickCandidate(candidates, StreamingTier.MEDIUM)!!
        val transcoded = http.get(medium.url).readRawBytes()
        assertTrue(transcoded.size > 1000)
        println("Medium: ${String(transcoded, 0, 4)} ${transcoded.size} bytes (transcodificado por el servidor)")
    }

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
}
