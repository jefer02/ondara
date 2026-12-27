package app.ondara.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.SimpleCache
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.ondara.core.database.DownloadDao
import app.ondara.core.database.DownloadEntity
import app.ondara.core.database.DownloadWithSong
import app.ondara.core.database.LibraryDao
import app.ondara.core.database.toEntity
import app.ondara.core.domain.CanvasController
import app.ondara.core.domain.DownloadLimits
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.KeyedMutex
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.domain.provider.pickCandidate
import app.ondara.core.domain.provider.toStreamingTier
import app.ondara.core.model.ArtworkRef
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.DownloadEnqueueResult
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadRejection
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.DownloadUsage
import app.ondara.core.model.Song
import app.ondara.source.resolver.StreamResolver
import dagger.Binds
import dagger.Module
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

@OptIn(UnstableApi::class)
internal class DownloadFiles(private val cache: SimpleCache) {
    private val writers = KeyedMutex()

    suspend fun <T> edit(id: String, block: suspend () -> T): T = writers.withKey(id, block)

    suspend fun remove(id: String, afterRemoval: suspend () -> Unit) = edit(id) {
        cache.removeResource(id)
        afterRemoval()
    }
}

private fun coverFile(context: Context, id: String) =
    File(File(context.filesDir, "download-covers"), UUID.nameUUIDFromBytes(id.toByteArray()).toString())

@OptIn(UnstableApi::class)
@Singleton
class DownloadRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: DownloadDao,
    private val libraryDao: LibraryDao,
    private val settings: SettingsRepository,
    private val playbackCaches: dagger.Lazy<PlaybackCaches>,
) : DownloadRepository {
    private val caches get() = playbackCaches.get()
    private val commands = KeyedMutex()

    override fun downloads(): Flow<List<DownloadInfo>> = dao.downloads().map { list -> list.filterNot { it.status == REMOVING }.map { it.toModel() } }.flowOn(Dispatchers.IO)

    override fun download(songId: String): Flow<DownloadInfo?> = dao.download(songId).map { row -> row?.takeUnless { it.status == REMOVING }?.toModel() }.flowOn(Dispatchers.IO)

    override fun usage(): Flow<DownloadUsage> = combine(downloads(), settings.settings) { list, prefs ->
        DownloadUsage(
            songs = list.size,
            bytes = list.sumOf { it.bytes },
            limitSongs = prefs.downloadLimitSongs,
            limitBytes = DownloadLimits.byteLimit(prefs.downloadLimitGb),
        )
    }.flowOn(Dispatchers.IO)

    override suspend fun enqueue(songs: List<Song>, quality: AudioQuality): DownloadEnqueueResult = withContext(Dispatchers.IO) {
        val remoteSongs = songs.filterNot(Song::isLocal).distinctBy { it.id }
        if (remoteSongs.isEmpty()) return@withContext DownloadEnqueueResult()
        val prefs = settings.settings.first()
        if (prefs.offlineMode) {
            return@withContext DownloadEnqueueResult(rejected = remoteSongs.size, reason = DownloadRejection.OFFLINE)
        }
        val known = dao.songIds().toHashSet()
        val fresh = remoteSongs.filterNot { it.id in known }
        val usage = DownloadUsage(
            songs = dao.countActive(),
            bytes = dao.sumBytes(),
            limitSongs = prefs.downloadLimitSongs,
            limitBytes = DownloadLimits.byteLimit(prefs.downloadLimitGb),
        )
        val freeSpace = context.filesDir.usableSpace
        val acceptedFresh = DownloadLimits.acceptedNew(fresh.size, usage, freeSpace)
        if (acceptedFresh == 0 && fresh.isNotEmpty()) {
            return@withContext DownloadEnqueueResult(
                rejected = fresh.size,
                reason = DownloadLimits.rejectionOf(usage, freeSpace, fresh.size),
            )
        }
        // Las que ya tienen fila se reanudan sin consumir cupo; de las nuevas entra lo que quepa.
        val queue = remoteSongs.filter { it.id in known } + fresh.take(acceptedFresh)
        if (queue.isEmpty()) return@withContext DownloadEnqueueResult()
        libraryDao.upsertSongs(queue.map { song ->
            // La vista de Descargas expone la portada local; se conserva la URL original del catálogo.
            if (song.thumbnailUrl == android.net.Uri.fromFile(coverFile(context, song.id)).toString()) {
                libraryDao.song(song.id) ?: song.toEntity()
            } else song.toEntity()
        })
        // Persistir todo el lote antes de planificar la primera canción permite reconstruir la cola tras un cierre.
        val now = System.currentTimeMillis()
        dao.insertMissing(queue.map { DownloadEntity(it.id, DownloadStatus.QUEUED.name, 0f, quality.name, 0, now) })
        for (song in queue) commands.withKey(song.id) {
            val old = dao.get(song.id) ?: return@withKey
            if (old.status == REMOVING) return@withKey
            if (old.status == DownloadStatus.COMPLETED.name && caches.downloads.completeLength(song.id) > 0) return@withKey
            val selected = old.quality
            if (old.status !in activeStates) {
                dao.put(old.copy(status = DownloadStatus.QUEUED.name, updatedAt = now))
            }
            schedule(song.id, selected, replace = old.status !in activeStates)
        }
        DownloadEnqueueResult(
            accepted = queue.size,
            rejected = fresh.size - acceptedFresh,
            reason = DownloadLimits.rejectionOf(usage, freeSpace, fresh.size - acceptedFresh),
        )
    }

    private suspend fun schedule(id: String, quality: String, replace: Boolean = false) {
        val network = if (settings.settings.first().downloadsWifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
        val manager = WorkManager.getInstance(context)
        val active = manager.getWorkInfosForUniqueWork(workName(id)).await().firstOrNull { !it.state.isFinished }
        val networkTag = "descarga-red-${network.name}"
        if (!replace && active != null && networkTag in active.tags) return
        val request = OneTimeWorkRequestBuilder<DownloadWorker>()
            .setInputData(workDataOf(DownloadWorker.KEY_ID to id, DownloadWorker.KEY_QUALITY to quality))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(networkTag)
            .build()
        manager.enqueueUniqueWork(workName(id), if (replace || active != null) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request).result.await()
    }

    override suspend fun restorePending() {
        for (entry in dao.downloads().first()) commands.withKey(entry.songId) {
            val row = dao.get(entry.songId) ?: return@withKey
            if (row.status == DownloadStatus.COMPLETED.name && caches.downloads.completeLength(row.songId) == 0L) {
                dao.put(row.copy(status = DownloadStatus.QUEUED.name, progress = 0f, bytes = 0))
                schedule(row.songId, row.quality)
            } else if (row.status == REMOVING) {
                removeLocked(row.songId)
            } else if (row.status in activeStates) {
                schedule(row.songId, row.quality)
            }
        }
    }

    override suspend fun pause(songId: String): Unit = commands.withKey(songId) {
        val row = dao.get(songId) ?: return@withKey
        if (row.status !in activeStates) return@withKey
        // Primero se marca la pausa para que la interfaz responda al instante; el worker cancelado
        // escribe QUEUED al salir, así que la pausa se vuelve a fijar cuando ya no corre.
        dao.update(songId, DownloadStatus.PAUSED.name, row.progress, row.bytes, System.currentTimeMillis())
        WorkManager.getInstance(context).cancelUniqueWork(workName(songId)).result.await()
        caches.files.edit(songId) {
            val bytes = caches.downloads.getCachedBytes(songId, 0, Long.MAX_VALUE)
            dao.update(songId, DownloadStatus.PAUSED.name, row.progress, bytes, System.currentTimeMillis())
        }
    }

    override suspend fun remove(songId: String) = withContext(Dispatchers.IO) {
        commands.withKey(songId) {
            dao.get(songId)?.let { dao.put(it.copy(status = REMOVING)) }
            removeLocked(songId)
        }
    }

    private suspend fun removeLocked(songId: String) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(songId)).result.await()
        caches.files.remove(songId) {
            coverFile(context, songId).delete()
            dao.delete(songId)
        }
    }

    private fun DownloadWithSong.toModel() = DownloadInfo(
        song.toModel().let { track ->
            val cover = coverFile(context, songId)
            if (cover.isFile) track.copy(thumbnailUrl = android.net.Uri.fromFile(cover).toString()) else track
        },
        runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED),
        progress,
        runCatching { AudioQuality.valueOf(quality) }.getOrDefault(AudioQuality.HIGH),
        bytes,
    )

    private fun workName(id: String) = "download_$id"

    private companion object {
        val activeStates = setOf(DownloadStatus.QUEUED.name, DownloadStatus.DOWNLOADING.name)
        const val REMOVING = "REMOVING"
        const val TAG = "ondara_download"
    }
}

/**
 * Descarga una canción a la caché permanente de Media3 con la clave = id de la canción; el
 * reproductor la encuentra ahí antes de ir a la red, así que suena sin conexión.
 */
@OptIn(UnstableApi::class)
@HiltWorker
class DownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val resolver: StreamResolver,
    private val caches: PlaybackCaches,
    private val dao: DownloadDao,
    private val okHttp: OkHttpClient,
    private val servers: ServerRepository,
    private val library: LibraryDao,
    private val lyrics: LyricsRepository,
    private val settings: SettingsRepository,
) : CoroutineWorker(context, params) {
    /**
     * URL a descargar: YouTube Music por el resolutor; servidores por su versión del nivel pedido. Las extensiones que
     * prohíben la caché tampoco permiten descargas.
     */
    private suspend fun downloadUrl(id: String, quality: AudioQuality, skipped: String? = null): DownloadSource {
        if (!id.startsWith(SERVER_PREFIX)) {
            val wanted = quality.forYouTube()
            // Primer intento con la cadena normal; si la URL responde 403/410 se salta la estrategia que la dio.
            val stream = if (skipped == null) resolver.resolveFresh(id, wanted, RESOLVE_TIMEOUT_MS)
            else resolver.resolveSkipping(id, wanted, skipped, RESOLVE_TIMEOUT_MS)
            return DownloadSource(
                stream.url,
                "${stream.itag}:${stream.mimeType}:${stream.bitrate}",
                stream.contentLength?.takeIf { it > 0 },
                stream.headers,
                source = stream.source,
            )
        }
        val provider = servers.providers.value.firstOrNull { id.startsWith(it.id + ":") } ?: error("El servidor de esta canción ya no está configurado")
        check(provider.capabilities.cacheAllowed) { "${provider.displayName} no permite descargas" }
        val candidate = pickCandidate(provider.streamCandidates(id), quality.toStreamingTier()) ?: error("Sin versiones descargables")
        return DownloadSource(candidate.url, "${candidate.cacheKey}:${candidate.tier}:${candidate.quality}", headers = candidate.headers)
    }

    @Suppress("InstanceOfCheckForException", "CyclomaticComplexMethod") // sin espacio y los demás fallos comparten la misma actualización de estado
    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_ID) ?: return Result.failure()
        val quality = runCatching { AudioQuality.valueOf(inputData.getString(KEY_QUALITY).orEmpty()) }.getOrDefault(AudioQuality.HIGH)
        val prefs = settings.settings.first()
        return caches.files.edit(id) {
            val row = dao.get(id)
            if (row == null || row.status !in setOf(DownloadStatus.QUEUED.name, DownloadStatus.DOWNLOADING.name)) {
                return@edit Result.success()
            }
            if (prefs.offlineMode) {
                // Sin red por decisión del usuario: la pista queda en cola para cuando se desactive.
                dao.update(id, DownloadStatus.QUEUED.name, row.progress, row.bytes, System.currentTimeMillis())
                return@edit Result.success()
            }
            var percent = (row.progress * 100).toInt()
            try {
                showProgress(percent)
                dao.update(id, DownloadStatus.DOWNLOADING.name, row.progress, row.bytes, System.currentTimeMillis())
                val limit = DownloadLimits.byteLimit(prefs.downloadLimitGb)
                val others = (dao.sumBytes() - (dao.get(id)?.bytes ?: 0)).coerceAtLeast(0)
                val quota = if (limit > 0) (limit - others).coerceAtLeast(0) else Long.MAX_VALUE
                val transfer = DownloadTransfer(caches.downloads, okHttp, { applicationContext.filesDir.usableSpace }, { quota })
                val total = transfer.fetch(id, { skipped -> downloadUrl(id, quality, skipped) }) { bytes, length ->
                    val next = (100.0 * bytes / length).toInt()
                    if (next != percent) {
                        percent = next
                        runBlocking {
                            // Una pausa o un borrado mandan: no se pisa su estado con el progreso.
                            if (dao.get(id)?.status == DownloadStatus.DOWNLOADING.name) {
                                dao.update(id, DownloadStatus.DOWNLOADING.name, next / 100f, bytes, System.currentTimeMillis())
                                showProgress(next)
                            }
                        }
                    }
                }
                library.song(id)?.toModel()?.let { song ->
                    saveExtras(song)
                }
                dao.update(id, DownloadStatus.COMPLETED.name, 1f, total, System.currentTimeMillis())
                Result.success()
            } catch (e: CancellationException) {
                // También cuando el sistema detiene el trabajo (p. ej. el límite diario de `dataSync` en Android 15+):
                // WorkManager lo reprograma y la pista sigue desde los bytes ya guardados (petición con Range).
                withContext(kotlinx.coroutines.NonCancellable) {
                    // Si la cancelación viene de una pausa, se conserva PAUSED; si no, vuelve a la cola.
                    val status = dao.get(id)?.status?.takeIf { it == DownloadStatus.PAUSED.name }
                        ?: DownloadStatus.QUEUED.name
                    dao.update(id, status, percent / 100f, caches.downloads.getCachedBytes(id, 0, Long.MAX_VALUE), System.currentTimeMillis())
                }
                throw e
            } catch (e: Exception) {
                android.util.Log.w(TAG, "No se pudo descargar $id (intento ${runAttemptCount + 1})", e)
                val status = when {
                    e is StorageLimit -> DownloadStatus.AT_LIMIT
                    e is StorageFull -> DownloadStatus.NO_SPACE
                    runAttemptCount < 4 -> DownloadStatus.QUEUED
                    else -> DownloadStatus.FAILED
                }
                dao.update(id, status.name, percent / 100f, caches.downloads.getCachedBytes(id, 0, Long.MAX_VALUE), System.currentTimeMillis())
                if (status == DownloadStatus.QUEUED) Result.retry() else Result.failure()
            }
        }
    }

    /** Portada y letra son opcionales: un proveedor sin resultados no impide escuchar el audio. */
    private suspend fun saveExtras(song: Song) {
        // Las portadas de servidores propios se guardan como referencia: se firman solo para esta descarga.
        val artwork = song.thumbnailUrl?.let { if (ArtworkRef.isRef(it)) servers.also { s -> s.awaitLoaded() }.artworkUrl(it) else it }
        artwork?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { url ->
            try {
                runInterruptible(Dispatchers.IO) {
                    val cover = coverFile(applicationContext, song.id)
                    cover.parentFile?.mkdirs()
                    val tmp = File(cover.parentFile, cover.name + ".tmp")
                    try {
                        okHttp.newCall(Request.Builder().url(url).build()).execute().use { response ->
                            if (response.isSuccessful) response.body.byteStream().use { input ->
                                tmp.outputStream().use { input.copyTo(it) }
                                tmp.renameTo(cover)
                            }
                        }
                    } finally { tmp.delete() }
                }
            } catch (e: CancellationException) { throw e } catch (_: java.io.IOException) { /* La portada puede no estar disponible. */ }
        }
        try {
            val cached = lyrics.cachedLyrics(song.id)
            if (cached?.synced != true) lyrics.lyrics(song, forceRefresh = cached != null)
        } catch (e: CancellationException) { throw e } catch (_: Exception) { /* Algunos proveedores carecen de letra. */ }
    }

    /** `true` si el sistema no deja mostrar la descarga en primer plano: se sigue sin notificación. */
    @Volatile private var foregroundDenied = false

    /**
     * Notificación de progreso. Con la app cerrada Android 12+ puede negar el servicio en primer plano
     * (`ForegroundServiceStartNotAllowedException`, también al agotar el tiempo diario de `dataSync` en Android 15+):
     * entonces la descarga sigue como trabajo normal, sin notificación. Cualquier otro error se propaga.
     */
    private suspend fun showProgress(percent: Int) {
        if (foregroundDenied) return
        try {
            setForeground(foregroundInfo(percent))
        } catch (e: IllegalStateException) {
            if (!e.isForegroundStartDenied()) throw e
            foregroundDenied = true
            android.util.Log.i(TAG, "Android no permite el primer plano ahora; la descarga sigue en segundo plano")
        }
    }

    private fun foregroundInfo(percent: Int): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, applicationContext.getString(R.string.download_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(applicationContext.getString(R.string.download_title))
            .setOngoing(true)
            .setProgress(100, percent, false)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id.hashCode(), notification)
        }
    }

    companion object {
        const val KEY_ID = "id"
        const val KEY_QUALITY = "quality"
        private const val CHANNEL = "downloads"
        private const val TAG = "OndaraDownload"

        /** NewPipe extrae con JS y compite con la reproducción: las descargas pueden esperar más. */
        private const val RESOLVE_TIMEOUT_MS = 20_000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PlaybackModule {
    @Binds abstract fun controller(impl: PlayerControllerImpl): PlayerController

    @Binds abstract fun audioEffects(impl: app.ondara.playback.audio.AudioEffectsControllerImpl): app.ondara.core.domain.AudioEffectsController

    @Binds abstract fun canvasController(impl: CanvasControllerImpl): CanvasController

    @Binds abstract fun videoMode(impl: VideoModeControllerImpl): app.ondara.core.domain.VideoModeController

    @Binds abstract fun canvasRepository(impl: CanvasRepositoryImpl): app.ondara.core.domain.CanvasRepository

    @Binds abstract fun downloads(impl: DownloadRepositoryImpl): DownloadRepository
}

/** `true` si [this] (o su causa) es el rechazo del sistema a iniciar un servicio en primer plano (Android 12+). O(c). */
internal fun Throwable.isForegroundStartDenied(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        generateSequence(this) { it.cause }.take(MAX_CAUSES).any { it is android.app.ForegroundServiceStartNotAllowedException }

private const val MAX_CAUSES = 8
