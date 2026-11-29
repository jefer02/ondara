package app.ondara.core.data

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import app.ondara.core.database.LocalScanState
import app.ondara.core.database.LocalTrack
import app.ondara.core.database.LocalTrackDao
import app.ondara.core.database.LocalTree
import app.ondara.core.domain.DeviceLibrary
import app.ondara.core.domain.DeviceTrack
import app.ondara.core.model.AlbumRef
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class AudioEntry(
    val uri: String, val folder: String, val name: String, val mime: String?, val size: Long,
    val modified: Long, val generation: Long?, val cover: String? = null, val lrc: String? = null,
    val equivalentMediaId: String? = null,
) {
    val id get() = Song.LOCAL_PREFIX + uri
}

internal interface LocalMediaSource {
    fun ids(): Set<String>
    fun changed(since: Long?): List<AudioEntry>
    fun metadata(entry: AudioEntry): LocalTrack
}

/** O(N) ids para detectar bajas y O(Δ) aperturas de audio. Solo avanza el cursor tras escribir todos los lotes. */
internal suspend fun scanDelta(
    source: LocalMediaSource, previous: List<String>, since: Long?,
    save: suspend (List<LocalTrack>) -> Unit, remove: suspend (List<String>) -> Unit,
) {
    val current = source.ids()
    source.changed(since).chunked(64).forEach { batch -> save(batch.map(source::metadata)) }
    previous.filterNot(current::contains).chunked(500).forEach { remove(it) }
}

/** O(N) en memoria y tiempo. La URI SAF conserva el acceso a los archivos hermanos. */
internal fun LocalTrackDao.libraryTracks() = observe().map { rows ->
    val duplicates = rows.mapNotNullTo(mutableSetOf(), LocalTrack::equivalentMediaId)
    rows.filterNot { it.id in duplicates }.distinctBy { it.equivalentMediaId ?: it.id }
}

internal fun LocalTrack.song() = Song(
    id = id, title = title, artists = listOfNotNull(artist?.let { ArtistRef("local:artist:$it", it) }),
    album = album?.let { AlbumRef("local:album:${(albumArtist ?: artist).orEmpty().length}:${albumArtist ?: artist.orEmpty()}$it", it) },
    durationSec = ((durationMs ?: 0) / 1000).toInt(), thumbnailUrl = embeddedCover ?: externalCover,
    hasLocalLyrics = lyricsUri != null,
)

@OptIn(FlowPreview::class)
@Singleton
class LocalLibraryScanner @Inject constructor(
    @ApplicationContext private val context: Context, private val dao: LocalTrackDao,
    @ApplicationScope scope: CoroutineScope,
) : DeviceLibrary {
    private val lock = Mutex()
    private val changes = Channel<Unit>(Channel.CONFLATED)
    private val resolver = context.contentResolver
    private val observer = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean) { changes.trySend(Unit) }
    }
    private var observing = false
    override val tracks = dao.playableTracks().map { rows -> rows.map { DeviceTrack(it.song(), it.folder) } }.flowOn(Dispatchers.IO)

    init {
        scope.launch {
            changes.receiveAsFlow().debounce(500).collect {
                try {
                    withContext(Dispatchers.IO) { lock.withLock { scanMediaStore() } }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    android.util.Log.w("LocalLibrary", "Índice pendiente", e)
                }
            }
        }
    }

    override suspend fun addTree(uri: String) = withContext(Dispatchers.IO) {
        resolver.takePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        dao.add(LocalTree(uri))
        refresh()
    }

    override suspend fun refresh() = withContext(Dispatchers.IO) {
        lock.withLock {
            scanMediaStore()
            for (tree in dao.trees()) {
                try {
                    scanTree(context, dao, Uri.parse(tree.uri))
                } catch (e: SecurityException) {
                    android.util.Log.w("LocalLibrary", "Permiso de carpeta revocado", e)
                }
            }
        }
    }

    private suspend fun scanMediaStore() {
        if (hasAudioPermission(context)) {
            if (!observing) {
                resolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
                observing = true
            }
            val volumes = if (Build.VERSION.SDK_INT >= 30) MediaStore.getExternalVolumeNames(context) else setOf("external")
            for (volume in volumes) scanVolume(volume)
        }
    }

    private suspend fun scanVolume(volume: String) {
        val modern = Build.VERSION.SDK_INT >= 30
        val version = if (Build.VERSION.SDK_INT >= 30) MediaStore.getVersion(context, volume) else MediaStore.getVersion(context)
        val mark = if (Build.VERSION.SDK_INT >= 30) MediaStore.getGeneration(context, volume) else System.currentTimeMillis() / 1000
        val old = dao.checkpoint(volume)?.takeIf { it.version == version && it.watermark <= mark }
        val source = MediaStoreSource(context, volume, modern)
        scanDelta(source, dao.ids(volume), old?.watermark, dao::put, dao::remove)
        dao.checkpoint(LocalScanState(volume, version.orEmpty(), mark))
    }
}

internal fun hasAudioPermission(context: Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO
        else android.Manifest.permission.READ_EXTERNAL_STORAGE
    return context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
}

/**
 * Contenedores que Media3 no sabe abrir (APE, WavPack, DSF/DFF, TTA, Musepack, WMA). Siguen indexados para cuando
 * haya extractor, pero no se listan: en la cola fallaban al cargar y la canción saltaba sola. O(1).
 */
private val unplayableCodecs = setOf("APE", "WavPack", "DSD")
private val unplayableExtensions = setOf("ape", "wv", "dsf", "dff", "tta", "mpc", "wma")

internal fun LocalTrack.isPlayable(): Boolean {
    if (codec in unplayableCodecs) return false
    val name = Uri.decode(uri).substringAfterLast('/').substringAfterLast(':')
    return name.substringAfterLast('.', "").lowercase() !in unplayableExtensions
}

/** Pistas que se pueden reproducir, para la UI, la búsqueda y las páginas de álbum/artista. */
internal fun LocalTrackDao.playableTracks() = libraryTracks().map { rows -> rows.filter { it.isPlayable() } }
