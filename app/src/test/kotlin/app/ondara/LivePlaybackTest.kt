package app.ondara

import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Looper
import app.ondara.core.domain.PerfLog
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.Song
import app.ondara.playback.PlayerControllerImpl
import java.io.IOException
import java.net.Proxy
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.MediaCodecInfoBuilder
import org.robolectric.shadows.ShadowMediaCodec
import org.robolectric.shadows.ShadowMediaCodecList

/**
 * Reproducción de extremo a extremo contra YouTube real (`ONDARA_LIVE=1`): el grafo Hilt de producción, el
 * `PlayerControllerImpl`, el resolvedor, el sondeo y ExoPlayer con su LoadControl. Solo el decodificador es falso
 * (Robolectric no trae códecs): entrega silencio por cada paquete, lo que basta para que el reproductor avance.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LivePlaybackTest {
    private var previousProxy: ProxySelector? = null
    private lateinit var player: PlayerControllerImpl

    @Before
    fun setUp() {
        assumeTrue("Solo con ONDARA_LIVE=1", System.getenv("ONDARA_LIVE") == "1")
        PerfLog.sink = { println("  perf $it") }
        // Sin portadas: el runtime de Robolectric no decodifica imágenes en hilos de fondo.
        previousProxy = ProxySelector.getDefault()
        ProxySelector.setDefault(object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> =
                if (uri?.host.orEmpty().let { "ytimg" in it || "googleusercontent" in it || "ggpht" in it }) {
                    listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 9)))
                } else listOf(Proxy.NO_PROXY)

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
        })
        for (mime in listOf("audio/opus", "audio/mp4a-latm")) {
            val name = "ondara.test.${mime.substringAfter('/')}"
            val format = MediaFormat().apply { setString(MediaFormat.KEY_MIME, mime) }
            ShadowMediaCodecList.addCodec(
                MediaCodecInfoBuilder.newBuilder().setName(name).setIsEncoder(false).setCapabilities(
                    MediaCodecInfoBuilder.CodecCapabilitiesBuilder.newBuilder().setMediaFormat(format)
                        .setProfileLevels(arrayOf<MediaCodecInfo.CodecProfileLevel>()).build(),
                ).build(),
            )
            ShadowMediaCodec.addDecoder(
                name,
                // Cada paquete se convierte en 1024 tramas PCM estéreo de 16 bits (silencio).
                ShadowMediaCodec.CodecConfig(64 * 1024, 64 * 1024) { input, output ->
                    input.position(input.limit())
                    output.put(ByteArray(4096))
                },
            )
        }
        // Robolectric no conecta la MediaSession del servicio; sin ella el reproductor funciona igual.
        shadowOf(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>())
            .declareActionUnbindable(androidx.media3.session.MediaSessionService.SERVICE_INTERFACE)
        val activity = Robolectric.buildActivity(MainActivity::class.java).create().get()
        player = activity.player as PlayerControllerImpl
    }

    @After
    fun tearDown() {
        if (::player.isInitialized) player.player.stop()
        previousProxy?.let(ProxySelector::setDefault)
    }

    private fun song(id: String) = Song(id, "Prueba $id", listOf(ArtistRef(null, "Ondara")), durationSec = 200)

    /** Deja correr el hilo principal (reloj de Robolectric) y los hilos reales de Media3 y de red. */
    private fun waitFor(what: String, timeoutMs: Long = 90_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            if (condition()) return
            Thread.sleep(50)
        }
        fail("Sin «$what» en ${timeoutMs / 1000} s. Estado: ${player.state.value.copy(queue = emptyList())}")
    }

    private fun assertSounds(id: String) {
        waitFor("$id sonando 3 s") {
            val state = player.state.value
            check(state.error == null) { "Error en $id: ${state.error}\n${player.player.playerError?.stackTraceToString()?.take(4000)}" }
            state.isPlaying && player.player.currentMediaItem?.mediaId == id && player.positionMs() >= 3_000
        }
    }

    @Test
    fun suenaLaCancionElegida() {
        player.play(listOf(song("sVBjjYOFKoc")))
        assertSounds("sVBjjYOFKoc")
    }

    @Test
    fun enUnaColaSuenaLaFilaTocadaYLaSiguiente() {
        val queue = listOf("cTVEF--e9qE", "l8ngSNwWMzs", "SxcesOXoP3M").map(::song)
        player.play(queue, startIndex = 1)
        assertSounds("l8ngSNwWMzs")
        assertEquals(1, player.state.value.currentIndex)
        player.next()
        assertSounds("SxcesOXoP3M")
    }

    @Test
    fun unaCancionElegidaQueFallaNoSeCambiaPorOtra() {
        // Id inexistente: YouTube responde «no disponible» a cada intento.
        player.play(listOf(song("aaaaaaaaaaa"), song("zJiqglUzWrY")), startIndex = 0)
        waitFor("mensaje de error", timeoutMs = 150_000) { player.state.value.error != null }
        assertEquals("aaaaaaaaaaa", player.player.currentMediaItem?.mediaId)
        println("Mensaje: ${player.state.value.error}")
        // Tocar la siguiente después del error funciona.
        player.next()
        assertSounds("zJiqglUzWrY")
        assertNull(player.state.value.error)
    }

    @Test
    fun alAcabarUnaCancionSaltaLaSiguienteQueFalla() {
        player.play(listOf(song("OjF5c53wgOQ"), song("aaaaaaaaaaa"), song("O2J93ZOMAO0")), startIndex = 0)
        assertSounds("OjF5c53wgOQ")
        player.seekTo(player.player.duration - 1_500)
        waitFor("salto automático a la tercera", timeoutMs = 180_000) {
            player.player.currentMediaItem?.mediaId == "O2J93ZOMAO0" && player.state.value.isPlaying && player.positionMs() >= 2_000
        }
    }

    @Test
    fun recuperaUnEnlaceRechazado403() {
        val id = "CUgzBCDUXdo"
        player.play(listOf(song(id)))
        assertSounds(id)
        player.player.stop()
        player.player.clearMediaItems()
        shadowOf(Looper.getMainLooper()).idle()
        // Simula un enlace que YouTube ya no acepta (p. ej. tras cambiar de red): firma alterada en la caché y sin
        // bytes guardados, para que la siguiente reproducción tenga que pedirlo al servidor.
        fun Any.field(name: String): Any = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)!!
        val factory = player.field("factory")
        val selections = factory.field("selections") as android.util.LruCache<*, *>
        val selection = selections.snapshot().values.first()!!
        val cacheId = selection.javaClass.getMethod("getCacheId").invoke(selection) as String
        val streaming = factory.field("caches").javaClass.getMethod("getStreaming").invoke(factory.field("caches")) as androidx.media3.datasource.cache.SimpleCache
        streaming.removeResource(cacheId)
        selections.evictAll()
        val cache = factory.field("resolver").field("cache")

        @Suppress("UNCHECKED_CAST")
        val map = cache.field("map") as MutableMap<String, app.ondara.core.model.ResolvedStream>
        val broken = mutableSetOf<String>()
        synchronized(cache) {
            for ((key, stream) in map.entries.toList()) {
                val url = Regex("""([?&]expire=)(\d+)""").replace(stream.url) { it.groupValues[1] + (it.groupValues[2].toLong() + 1) }
                check(url != stream.url) { "URL sin expire" }
                map[key] = stream.copy(url = url)
                broken += url
            }
        }
        check(broken.isNotEmpty())
        println("Enlace roto sembrado para $id")
        player.play(listOf(song(id)))
        assertSounds(id)
        // Sonó con un enlace nuevo: el rechazado se sustituyó tras el 403.
        val used = selections.snapshot().values.map { it!!.javaClass.getMethod("getStream").invoke(it) as app.ondara.core.model.ResolvedStream }
        check(used.isNotEmpty() && used.none { it.url in broken }) { "Siguió usando el enlace rechazado" }
    }
}
