package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.Song
import app.ondara.core.model.ResolvedStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], manifest = org.robolectric.annotation.Config.NONE, application = android.app.Application::class)
@OptIn(UnstableApi::class)
class DownloadTransferTest {
    @get:Rule val folder = TemporaryFolder()
    private lateinit var cache: SimpleCache
    private val bytes = byteArrayOf(7, 6, 5, 4)
    private val stream = DownloadSource("https://test.invalid/first", "opus", bytes.size.toLong())

    @Before fun open() {
        cache = SimpleCache(folder.newFolder(), NoOpCacheEvictor(), StandaloneDatabaseProvider(RuntimeEnvironment.getApplication()))
    }

    @After fun close() = cache.release()

    private fun transfer(
        free: Long = Long.MAX_VALUE,
        quota: Long = Long.MAX_VALUE,
        reply: (Request) -> Response,
    ): DownloadTransfer {
        val client = OkHttpClient.Builder().addInterceptor { chain -> reply(chain.request()) }.build()
        return DownloadTransfer(cache, client, { free }, { quota })
    }

    private fun Request.reply(code: Int, content: ByteArray, range: String? = null) =
        Response.Builder().request(this).protocol(Protocol.HTTP_1_1).code(code).message("simulado")
            .apply { range?.let { header("Content-Range", it) } }.body(content.toResponseBody()).build()

    private suspend fun DownloadTransfer.download() = fetch("id", { stream }) { _, _ -> }

    @Test fun renuevaUrlTras403SinRepetirElPrefijo() = runBlocking {
        var resolutions = 0
        val worker = transfer { request ->
            when {
                request.header("Range") == "bytes=0-3" -> request.reply(206, bytes.take(2).toByteArray(), "bytes 0-1/4")
                request.url.encodedPath == "/1" -> request.reply(403, byteArrayOf())
                else -> {
                    assertEquals("bytes=2-3", request.header("Range"))
                    request.reply(206, bytes.drop(2).toByteArray(), "bytes 2-3/4")
                }
            }
        }
        worker.fetch("id", { stream.copy(url = "https://test.invalid/${++resolutions}") }) { _, _ -> }
        assertEquals(2, resolutions)
        assertArrayEquals(bytes, readOffline())
    }

    @Test fun trasUn403ReintentaSaltandoseLaEstrategiaQueFallo() = runBlocking {
        val pedidos = mutableListOf<String?>()
        val fuente = stream.copy(source = "innertube")
        val error = runCatching {
            transfer { it.reply(403, byteArrayOf()) }
                .fetch("id", { skipped -> pedidos += skipped; fuente }) { _, _ -> }
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(listOf(null, "innertube"), pedidos)
    }

    private suspend fun interruptTransfer() {
        val worker = transfer { it.reply(206, bytes.take(2).toByteArray(), "bytes 0-3/4") }
        assertTrue(runCatching { worker.download() }.exceptionOrNull() is IOException)
    }

    @Test fun reanudaDesdeElUltimoByteEscrito() = runBlocking {
        interruptTransfer()
        assertEquals(2L, cache.getCachedBytes("id", 0, Long.MAX_VALUE))
        transfer {
            assertEquals("bytes=2-3", it.header("Range"))
            it.reply(206, bytes.drop(2).toByteArray(), "bytes 2-3/4")
        }.download()
        assertArrayEquals(bytes, readOffline())
    }

    @Test fun truncadaNoEstaCompleta() = runBlocking {
        interruptTransfer()
        assertEquals(0L, cache.completeLength("id"))
    }

    @Test fun cancelarLimpiaLosParciales() = runBlocking {
        interruptTransfer()
        DownloadFiles(cache).remove("id") {}
        assertTrue(cache.getCachedSpans("id").isEmpty())
    }

    @Test fun elTopeDeAlmacenamientoDetieneLaDescarga() = runBlocking {
        val worker = transfer(quota = 512 * 1024) { it.reply(200, bytes) }
        assertTrue(runCatching { worker.download() }.exceptionOrNull() is StorageLimit)
        assertEquals(0L, cache.getCachedBytes("id", 0, Long.MAX_VALUE))
    }

    @Test fun reproduceSinAbrirLaFuenteQueResuelveUrls() = runBlocking {
        transfer { it.reply(200, bytes) }.download()
        assertArrayEquals(bytes, readOffline())
    }

    @Test fun unHuecoDeCacheResuelveElIdOriginalConCaracteresReservados() {
        val id = "srv.test:carpeta/pista?x#1@HIGH"
        val key = streamKey(id, AudioQuality.HIGH)
        val item = Song(id, "Prueba").toMediaItem()
        val spec = DataSpec.Builder().setUri(requireNotNull(item.localConfiguration).uri).setKey(id).build()
        val factory = CacheDataSource.Factory().setCache(cache).setCacheKeyFactory { key }
            .setUpstreamDataSourceFactory {
                val source = ByteArrayDataSource(bytes)
                object : DataSource by source {
                    override fun open(dataSpec: DataSpec): Long {
                        assertEquals(key, dataSpec.key)
                        assertEquals(id, dataSpec.streamSongId())
                        return source.open(dataSpec)
                    }
                }
            }
        assertArrayEquals(bytes, DataSourceInputStream(factory.createDataSource(), spec).use { it.readBytes() })
    }

    @Test fun cambiarDeFuenteNoMezclaElPrefijoPrecargadoConElNuevoFormato() {
        val source = ResolvedStream("vídeo", "https://test.invalid/opus", "audio/webm", 160_000,
            Long.MAX_VALUE, null, bytes.size.toLong(), "primera")
        val alternate = source.copy(url = "https://test.invalid/aac", mimeType = "audio/mp4", source = "segunda")
        val replacement = byteArrayOf(1, 2, 3, 4)
        val spec = DataSpec.Builder().setUri("ondara://song/video").setKey("vídeo").build()
        fun resolved(stream: ResolvedStream) = spec.forCatalogStream(PlayerFactory.StreamSelection(AudioQuality.HIGH, stream))
        var opens = 0
        val factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory {
            val upstream = object : DataSource by ByteArrayDataSource(bytes) {
                private lateinit var active: ByteArrayDataSource
                override fun open(dataSpec: DataSpec): Long {
                    opens++
                    active = ByteArrayDataSource(if (dataSpec.uri.path == "/opus") bytes else replacement)
                    return active.open(dataSpec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int = active.read(buffer, offset, length)
                override fun close() = active.close()
            }
            upstream
        }
        fun read(data: DataSpec) = DataSourceInputStream(factory.createDataSource(), data).use { it.readBytes() }
        assertArrayEquals(bytes.copyOf(2), read(resolved(source).subrange(0, 2)))
        assertArrayEquals(replacement, read(resolved(alternate)))
        assertArrayEquals(replacement, read(resolved(alternate)))
        assertEquals(2, opens)
    }

    @Test fun laPrecargaSirveElPrimerBloqueDeLaSiguientePistaSinAbrirLaRed() = runBlocking {
        val content = ByteArray(384 * 1024) { it.toByte() }
        val stream = ResolvedStream("siguiente", "https://test.invalid/siguiente", "audio/webm", 160_000,
            Long.MAX_VALUE, null, content.size.toLong(), "simulada")
        val spec = DataSpec.Builder().setUri("ondara://song/siguiente").setKey("siguiente").build()
            .forCatalogStream(PlayerFactory.StreamSelection(AudioQuality.HIGH, stream))
        var upstreamOpens = 0
        val factory = CacheDataSource.Factory().setCache(cache).setUpstreamDataSourceFactory {
            val source = ByteArrayDataSource(content)
            object : DataSource by source {
                override fun open(dataSpec: DataSpec): Long {
                    upstreamOpens++
                    return source.open(dataSpec)
                }
            }
        }
        val prefixSize = 256 * 1024L
        val firstRead = 64 * 1024L
        fun readStart() = DataSourceInputStream(factory.createDataSource(), spec.subrange(0, firstRead)).use { it.readBytes() }
        assertArrayEquals(content.copyOf(firstRead.toInt()), readStart())
        assertEquals(1, upstreamOpens)
        cache.removeResource(requireNotNull(spec.key))
        factory.warm(spec.subrange(0, prefixSize))
        assertEquals(prefixSize, cache.getCachedBytes(requireNotNull(spec.key), 0, prefixSize))
        val opensBeforeTransition = upstreamOpens
        assertArrayEquals(content.copyOf(firstRead.toInt()), readStart())
        assertEquals(opensBeforeTransition, upstreamOpens)
        println("Precarga simulada: $prefixSize bytes guardados, $firstRead bytes leídos al cambiar sin abrir la fuente")
    }

    @Test fun siemprePideUnRangoAcotadoAunqueNoConozcaLaLongitud() = runBlocking {
        val sinLongitud = DownloadSource("https://test.invalid/x", "opus", null)
        var pedido: String? = null
        transfer {
            pedido = it.header("Range")
            it.reply(206, bytes, "bytes 0-3/4")
        }.fetch("id", { sinLongitud }) { _, _ -> }
        assertEquals("bytes=0-4194303", pedido)
    }

    private fun readOffline(): ByteArray {
        val stream = object : DataSource by androidx.media3.datasource.ByteArrayDataSource(bytes) {
            override fun open(dataSpec: DataSpec): Long = error("Se intentó resolver la canción")
        }
        val spec = DataSpec.Builder().setUri("ondara://song/id").setKey("id").build()
        return DataSourceInputStream(downloadOrStream(cache, stream), spec).use { it.readBytes() }
    }
}
