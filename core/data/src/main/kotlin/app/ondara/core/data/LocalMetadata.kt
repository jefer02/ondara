package app.ondara.core.data

import android.content.Context
import android.media.AudioFormat
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever as Retriever
import android.net.Uri
import android.os.Build
import app.ondara.core.database.LocalTrack
import app.ondara.core.model.audioCodec
import java.io.File
import java.util.UUID

private fun audioFormat(context: Context, uri: Uri): MediaFormat? {
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(context, uri, null)
        (0 until extractor.trackCount).map(extractor::getTrackFormat)
            .firstOrNull { it.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
    } catch (_: Exception) {
        null
    } finally {
        extractor.release()
    }
}

private fun MediaFormat.number(key: String): Int? =
    if (containsKey(key)) runCatching { getInteger(key) }.getOrNull()?.takeIf { it > 0 } else null

private fun pcmBits(encoding: Int?) = when (encoding) {
    AudioFormat.ENCODING_PCM_8BIT -> 8
    AudioFormat.ENCODING_PCM_16BIT -> 16
    AudioFormat.ENCODING_PCM_24BIT_PACKED -> 24
    AudioFormat.ENCODING_PCM_32BIT, AudioFormat.ENCODING_PCM_FLOAT -> 32
    else -> null
}

/** Copia la carátula incrustada a la caché (una por pista, nombre estable). O(a). */
private fun saveArtwork(context: Context, retriever: Retriever, id: String): String? = runCatching {
    retriever.embeddedPicture?.let { bytes ->
        val dir = File(context.cacheDir, "local-covers").apply { mkdirs() }
        val image = File(dir, "${UUID.nameUUIDFromBytes(id.toByteArray())}.jpg").apply { writeBytes(bytes) }
        Uri.fromFile(image).toString()
    }
}.getOrNull()

/** O(t + a) para seleccionar la pista y copiar los a bytes de la carátula. */
internal fun readLocalTrack(context: Context, origin: String, entry: AudioEntry): LocalTrack {
    val uri = Uri.parse(entry.uri)
    val format = audioFormat(context, uri)
    val sampleMime = format?.getString(MediaFormat.KEY_MIME)
    val gains = runCatching { context.contentResolver.openInputStream(uri)?.use(ReplayGainTags::read) }.getOrNull().orEmpty()
    val flac = if (sampleMime == "audio/flac" || entry.name.endsWith(".flac", true)) {
        runCatching { context.contentResolver.openInputStream(uri)?.use(FlacStreamInfo::read) }.getOrNull()
    } else null
    val retriever = Retriever()
    return try {
        val available = runCatching { retriever.setDataSource(context, uri) }.isSuccess
        fun tag(key: Int) = if (available) retriever.extractMetadata(key)?.takeIf(String::isNotBlank) else null
        val mime = tag(Retriever.METADATA_KEY_MIMETYPE) ?: entry.mime
        val codec = if (flac != null) "FLAC" else sampleMime?.let(::audioCodec)
        val artwork = if (available) saveArtwork(context, retriever, entry.id) else null
        val bits = flac?.bits ?: format?.number("bits-per-sample")
            ?: if (Build.VERSION.SDK_INT >= 31) tag(Retriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull() else null
        LocalTrack(
            id = entry.id, uri = entry.uri, equivalentMediaId = entry.equivalentMediaId, origin = origin, folder = entry.folder,
            title = tag(Retriever.METADATA_KEY_TITLE) ?: entry.name.substringBeforeLast('.'),
            artist = tag(Retriever.METADATA_KEY_ARTIST), albumArtist = tag(Retriever.METADATA_KEY_ALBUMARTIST),
            album = tag(Retriever.METADATA_KEY_ALBUM), genre = tag(Retriever.METADATA_KEY_GENRE),
            track = tag(Retriever.METADATA_KEY_CD_TRACK_NUMBER)?.substringBefore('/')?.toIntOrNull(),
            disc = tag(Retriever.METADATA_KEY_DISC_NUMBER)?.substringBefore('/')?.toIntOrNull(),
            year = tag(Retriever.METADATA_KEY_YEAR)?.toIntOrNull(),
            durationMs = tag(Retriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 } ?: entry.durationMs,
            mime = mime, codec = codec, bits = bits ?: pcmBits(format?.number(MediaFormat.KEY_PCM_ENCODING)),
            frequency = flac?.frequency ?: format?.number(MediaFormat.KEY_SAMPLE_RATE),
            channels = flac?.channels ?: format?.number(MediaFormat.KEY_CHANNEL_COUNT),
            bitrate = format?.number(MediaFormat.KEY_BIT_RATE) ?: tag(Retriever.METADATA_KEY_BITRATE)?.toIntOrNull(),
            size = entry.size, modified = entry.modified, generation = entry.generation,
            trackGain = gains["REPLAYGAIN_TRACK_GAIN"], albumGain = gains["REPLAYGAIN_ALBUM_GAIN"], embeddedCover = artwork, externalCover = entry.cover, lyricsUri = entry.lrc,
        )
    } finally {
        retriever.release()
    }
}
