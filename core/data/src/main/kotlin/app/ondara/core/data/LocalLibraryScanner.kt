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
    val equivalentMediaId: String? = null, val durationMs: Long? = null,
) {
    val id get() = Song.LOCAL_PREFIX + uri
}

internal interface LocalMediaSource {
    fun ids(): Set<String>
    fun changed(since: Long?): List<AudioEntry>
    fun metadata(entry: AudioEntry): LocalTrack?
}

/** O(N) ids para detectar bajas y O(Δ) aperturas de audio. Solo avanza el cursor tras escribir todos los lotes. */
internal suspend fun scanDelta(
    source: LocalMediaSource, previous: List<String>, since: Long?,
    save: suspend (List<LocalTrack>) -> Unit, remove: suspend (List<String>) -> Unit,
) {
    val current = source.ids()
    source.changed(since).chunked(64).forEach { batch ->
        val rejected = mutableListOf<String>()
        val tracks = batch.mapNotNull { entry ->
            source.metadata(entry) ?: run {
                rejected += entry.id
                null
            }
        }
        if (tracks.isNotEmpty()) save(tracks)
        if (rejected.isNotEmpty()) remove(rejected)
    }
    previous.filterNot(current::contains).chunked(500).forEach { remove(it) }
}

/** O(N) sobre las rutas y nombres del índice. Prioriza la URI SAF de las pistas que siguen siendo visibles. */
internal fun LocalTrackDao.playableTracks() = observe().map { rows ->
    val playable = rows.filter(LocalTrack::isPlayable)
    val duplicates = playable.mapNotNullTo(mutableSetOf(), LocalTrack::equivalentMediaId)
    playable.filterNot { it.id in duplicates }.distinctBy { it.equivalentMediaId ?: it.id }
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
        val mediaVersion = if (Build.VERSION.SDK_INT >= 30) MediaStore.getVersion(context, volume) else MediaStore.getVersion(context)
        // Revisa una vez los nombres reales y las categorías que el índice anterior no guardaba.
        val version = "$LOCAL_FILTER_VERSION:${mediaVersion.orEmpty()}"
        val mark = if (Build.VERSION.SDK_INT >= 30) MediaStore.getGeneration(context, volume) else System.currentTimeMillis() / 1000
        val old = dao.checkpoint(volume)?.takeIf { it.version == version && it.watermark <= mark }
        val source = MediaStoreSource(context, volume, modern)
        scanDelta(source, dao.ids(volume), old?.watermark, dao::put, dao::remove)
        dao.checkpoint(LocalScanState(volume, version, mark))
    }
}

internal fun hasAudioPermission(context: Context): Boolean {
    val permission = if (Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO
        else android.Manifest.permission.READ_EXTERNAL_STORAGE
    return context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
}

private const val LOCAL_FILTER_VERSION = 2 // v7: DSF/DFF vuelven a listarse (extractor DSD)
private const val MIN_TRACK_DURATION_MS = 60_000L

/**
 * Contenedores que Media3 no sabe abrir (APE, WavPack, TTA, Musepack, WMA). Siguen indexados para cuando haya
 * extractor, pero no se listan: en la cola fallaban al cargar y la canción saltaba sola. DSF/DFF sí se reproducen
 * desde v7 (`DsdExtractor`, sin DST). O(1).
 */
private val unplayableCodecs = setOf("APE", "WavPack")
private val unplayableExtensions = setOf("ape", "wv", "tta", "mpc", "wma")

private val excludedAudioFolders = setOf(
    "whatsapp", "telegram", "recordings", "call", "call recordings", "voice recorder", "voice recordings",
    "voice note", "voice notes", "sound recorder", "grabaciones", "grabadora", "grabadora de voz",
    "notifications", "ringtones", "alarms",
)
private val voiceNoteName = Regex(
    """^(?:(?:aud|ptt)-[0-9]{8}-wa[0-9]{4,}(?=$|[ ._-])|recording_|(?:voice[ _-]?notes?|grabaci[oó]n)(?=$|[ ._(0-9-]))""",
    RegexOption.IGNORE_CASE,
)

/** O(longitud de la ruta y el nombre). Una carpeta elegida solo omite la exclusión por ruta. */
internal fun matchesLocalMusicFilter(
    folder: String,
    name: String,
    durationMs: Long?,
    userSelectedFolder: Boolean = false,
): Boolean {
    if (durationMs != null && durationMs in 1L until MIN_TRACK_DURATION_MS) return false
    if (isVoiceNoteName(name)) return false
    return userSelectedFolder || folder.splitToSequence('/', '\\').none(::isExcludedAudioFolder)
}

private fun isExcludedAudioFolder(segment: String): Boolean {
    val name = segment.trim().lowercase().replace('_', ' ').replace('-', ' ')
    return name in excludedAudioFolders || name.startsWith("whatsapp ") || name.startsWith("telegram ") ||
        name.startsWith("com.whatsapp") || name.startsWith("org.telegram.messenger")
}

private fun isVoiceNoteName(name: String) = voiceNoteName.containsMatchIn(name.trimStart())

internal fun LocalTrack.isPlayable(): Boolean {
    if (codec in unplayableCodecs) return false
    val selected = origin.startsWith("content://")
    if (!matchesLocalMusicFilter(folder, title, durationMs, selected)) return false
    val name = Uri.decode(uri).substringAfterLast('/').substringAfterLast(':')
    return name.substringAfterLast('.', "").lowercase() !in unplayableExtensions && !isVoiceNoteName(name)
}
