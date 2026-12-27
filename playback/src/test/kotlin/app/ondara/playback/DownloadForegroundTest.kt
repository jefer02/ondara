package app.ondara.playback

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import androidx.room.Room
import androidx.work.ForegroundUpdater
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.ondara.core.database.DownloadEntity
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ProviderCapabilities
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.domain.provider.StreamCandidate
import app.ondara.core.domain.provider.StreamingTier
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.UserSettings
import app.ondara.source.resolver.StreamProbe
import com.google.common.util.concurrent.Futures
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A3: con la app cerrada Android puede negar el primer plano; la descarga debe terminar igual. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
class DownloadForegroundTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(context, OndaraDatabase::class.java).allowMainThreadQueries().build()
    private val audio = ByteArray(32_768) { (it % 251).toByte() }
    private val id = "srv.casa:1"
    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("ok")
            .body(audio.toResponseBody()).build()
    }.build()
    private val caches = PlaybackCaches(context, StreamProbe(http))
    private val provider = mockk<MusicProvider> {
        every { this@mockk.id } returns "srv.casa"
        every { displayName } returns "Casa"
        every { capabilities } returns ProviderCapabilities()
        coEvery { streamCandidates(any()) } returns listOf(
            StreamCandidate(StreamingTier.HIGH, "https://casa.test/rest/stream.view?id=1", AudioQualityInfo("FLAC", 0), cacheKey = "1"),
        )
    }
    private val servers = mockk<ServerRepository> { every { providers } returns MutableStateFlow(listOf(provider)) }
    private val settings = mockk<SettingsRepository> { every { this@mockk.settings } returns MutableStateFlow(UserSettings()) }
    private val lyrics = mockk<LyricsRepository>(relaxed = true)

    @After fun close() {
        db.close()
        caches.downloads.release()
        caches.streaming.release()
    }

    private fun worker(foreground: ForegroundUpdater): DownloadWorker =
        TestListenableWorkerBuilder<DownloadWorker>(context)
            .setInputData(workDataOf(DownloadWorker.KEY_ID to id, DownloadWorker.KEY_QUALITY to AudioQuality.HIGH.name))
            .setForegroundUpdater(foreground)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
                    DownloadWorker(appContext, workerParameters, mockk(relaxed = true), caches, db.downloadDao(), http, servers,
                        db.libraryDao(), lyrics, settings)
            })
            .build() as DownloadWorker

    private fun queue() = runBlocking {
        db.downloadDao().put(DownloadEntity(id, DownloadStatus.QUEUED.name, 0f, AudioQuality.HIGH.name, 0, 0))
    }

    @Test fun `sin permiso de primer plano la descarga termina COMPLETED`() = runBlocking {
        queue()
        var asked = 0
        val denied = ForegroundUpdater { _, _, _ ->
            asked++
            Futures.immediateFailedFuture(ForegroundServiceStartNotAllowedException("startForegroundService() not allowed"))
        }
        val result = worker(denied).doWork()
        assertEquals(ListenableWorker.Result.success(), result)
        val row = db.downloadDao().get(id)!!
        assertEquals(DownloadStatus.COMPLETED.name, row.status)
        assertEquals(audio.size.toLong(), row.bytes)
        assertEquals("tras el primer rechazo no se insiste en cada avance", 1, asked)
    }

    @Test fun `otros errores del primer plano no se ocultan`() = runBlocking {
        queue()
        val broken = ForegroundUpdater { _, _, _ -> Futures.immediateFailedFuture(IllegalStateException("otro fallo")) }
        val result = worker(broken).doWork()
        assertEquals(ListenableWorker.Result.retry(), result)
        assertEquals(DownloadStatus.QUEUED.name, db.downloadDao().get(id)!!.status)
    }

    @Test fun `con primer plano permitido también completa`() = runBlocking {
        queue()
        var shown = 0
        val ok = ForegroundUpdater { _, _, _ -> shown++; Futures.immediateFuture(null) }
        assertEquals(ListenableWorker.Result.success(), worker(ok).doWork())
        assertEquals(DownloadStatus.COMPLETED.name, db.downloadDao().get(id)!!.status)
        assertTrue(shown >= 1)
    }
}
