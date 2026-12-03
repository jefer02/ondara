package app.ondara.core.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import app.ondara.core.database.LocalTrackDao
import app.ondara.core.model.Song
import java.io.File
import java.io.IOException

internal class MediaStoreSource(
    private val context: Context, private val volume: String, private val modern: Boolean,
) : LocalMediaSource {
    private val collection = Media.getContentUri(volume)
    private val selection = musicSelection()

    override fun ids(): Set<String> =
        context.contentResolver.query(collection, arrayOf(Media._ID), selection, null, null)?.use {
            buildSet { while (it.moveToNext()) add(Song.LOCAL_PREFIX + ContentUris.withAppendedId(collection, it.getLong(0))) }
        } ?: throw IOException("El índice de audio no está disponible")

    override fun changed(since: Long?): List<AudioEntry> {
        val stamp = if (modern) Media.GENERATION_MODIFIED else Media.DATE_MODIFIED
        val columns = buildList {
            addAll(listOf(Media._ID, Media.DISPLAY_NAME, Media.MIME_TYPE, Media.SIZE, Media.DATE_MODIFIED, Media.DATA, stamp, Media.DURATION))
            if (Build.VERSION.SDK_INT >= 29) add(Media.RELATIVE_PATH)
        }.toTypedArray()
        val condition = when {
            since == null -> selection
            modern -> "$selection AND $stamp > ?"
            else -> "$selection AND $stamp >= ?"
        }
        return context.contentResolver.query(collection, columns, condition, since?.let { arrayOf(it.toString()) }, null)?.use { c ->
            val relativePath = c.getColumnIndex(Media.RELATIVE_PATH)
            buildList {
                while (c.moveToNext()) {
                    val file = c.getString(5)?.let(::File)
                    val folder = file?.parent ?: if (relativePath >= 0) c.getString(relativePath).orEmpty() else ""
                    fun sibling(name: String) = file?.parentFile?.resolve(name)?.takeIf { it.isFile && it.canRead() }?.let(Uri::fromFile)?.toString()
                    val name = c.getString(1)?.takeIf(String::isNotBlank) ?: file?.name.orEmpty()
                    add(AudioEntry(ContentUris.withAppendedId(collection, c.getLong(0)).toString(), folder,
                        name, c.getString(2), c.getLong(3), c.getLong(4), c.getLong(6).takeIf { modern },
                        sibling("cover.jpg") ?: sibling("folder.jpg"), sibling(name.substringBeforeLast('.') + ".lrc"),
                        durationMs = c.getLong(7)))
                }
            }
        } ?: throw IOException("No se pudieron consultar los cambios de audio")
    }

    override fun metadata(entry: AudioEntry) =
        if (matchesLocalMusicFilter(entry.folder, entry.name, entry.durationMs)) readLocalTrack(context, volume, entry) else null

    private fun musicSelection(): String {
        val excluded = buildList {
            addAll(listOf(Media.IS_PODCAST, Media.IS_ALARM, Media.IS_RINGTONE, Media.IS_NOTIFICATION))
            if (Build.VERSION.SDK_INT >= 31) add(Media.IS_RECORDING)
        }
        return excluded.joinToString(" AND ", prefix = "(${Media.IS_MUSIC} IS NULL OR ${Media.IS_MUSIC} <> 0) AND ") {
            "($it IS NULL OR $it = 0)"
        }
    }
}

private data class Child(val id: String, val name: String, val mime: String?, val size: Long, val modified: Long)

private fun children(context: Context, tree: Uri, parent: String): List<Child> {
    val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent)
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    return context.contentResolver.query(uri, columns, null, null, null)?.use { c ->
        buildList { while (c.moveToNext()) add(Child(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4))) }
    } ?: throw IOException("No se pudo abrir la carpeta")
}

private val audioExtensions = setOf("flac", "alac", "ape", "wv", "dsf", "dff", "mp3", "m4a", "aac", "ogg", "opus",
    "wav", "amr", "wma", "tta", "mpc", "aiff")

private fun Child.isTreeAudio(folder: String): Boolean {
    val audio = mime?.startsWith("audio/") == true || name.substringAfterLast('.').lowercase() in audioExtensions
    return audio && matchesLocalMusicFilter(folder, name, null, userSelectedFolder = true)
}

/** SAF carece de generaciones. Visita O(N) documentos y abre solo los archivos modificados y con auxiliares cambiados. */
internal suspend fun scanTree(context: Context, dao: LocalTrackDao, tree: Uri) {
    val origin = tree.toString()
    val missing = dao.ids(origin).toMutableSet()
    val root = DocumentsContract.getTreeDocumentId(tree)
    val pending = ArrayDeque<Pair<String, String>>().apply { add(root to root.substringAfter(':')) }
    val seen = mutableSetOf<String>()
    while (pending.isNotEmpty()) {
        val (parent, path) = pending.removeFirst()
        if (!seen.add(parent)) continue
        val files = children(context, tree, parent)
        val byName = files.associateBy { it.name.lowercase() }
        fun uri(file: Child) = DocumentsContract.buildDocumentUriUsingTree(tree, file.id)
        val cover = (byName["cover.jpg"] ?: byName["folder.jpg"])?.let(::uri)?.toString()
        for (file in files) {
            if (file.mime == Document.MIME_TYPE_DIR) {
                pending.add(file.id to "$path/${file.name}")
            } else if (file.isTreeAudio(path)) {
                val lrc = byName[file.name.substringBeforeLast('.').lowercase() + ".lrc"]?.let(::uri)?.toString()
                val fileUri = uri(file)
                val entry = AudioEntry(fileUri.toString(), path, file.name, file.mime, file.size, file.modified,
                    null, cover, lrc, equivalentMediaId(context, fileUri))
                val old = dao.get(entry.id)
                val unchanged = old != null && old.size == entry.size && old.modified == entry.modified &&
                    old.externalCover == cover && old.lyricsUri == lrc
                if (!unchanged) {
                    dao.put(listOf(readLocalTrack(context, origin, entry)))
                }
                missing.remove(entry.id)
            }
        }
    }
    missing.chunked(500).forEach { dao.remove(it) }
}

/** Vincula las dos vistas que Android ofrece del mismo archivo sin comparar nombres. O(1). */
private fun equivalentMediaId(context: Context, document: Uri): String? {
    if (Build.VERSION.SDK_INT < 29) return null
    val media = runCatching { MediaStore.getMediaUri(context, document) }.getOrNull() ?: return null
    val collection = Media.getContentUri(MediaStore.getVolumeName(media))
    return Song.LOCAL_PREFIX + ContentUris.withAppendedId(collection, ContentUris.parseId(media))
}
