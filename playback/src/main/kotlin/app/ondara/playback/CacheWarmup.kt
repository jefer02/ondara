package app.ondara.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.UriUtil
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import androidx.media3.exoplayer.source.BundledExtractorsAdapter
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.DiscardingTrackOutput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import app.ondara.core.model.Canvas
import java.io.IOException
import java.io.InterruptedIOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/** Lee los huecos de un rango finito, O(b) bytes. La cancelación interrumpe esperas y lecturas entre bloques. */
@OptIn(UnstableApi::class)
internal suspend fun CacheDataSource.Factory.warm(spec: DataSpec) {
    val context = currentCoroutineContext()
    runInterruptible(Dispatchers.IO) {
        var budgetReached = false
        lateinit var writer: CacheWriter
        writer = CacheWriter(createDataSourceForDownloading(), spec, null) { length, cached, _ ->
            context.ensureActive()
            // Si el servidor rechaza Range, CacheWriter reintenta con longitud abierta.
            if (cached >= spec.length && (length < 0 || length > spec.length)) {
                budgetReached = true
                writer.cancel()
            }
        }
        try {
            writer.cache()
        } catch (error: InterruptedIOException) {
            context.ensureActive()
            if (!budgetReached) throw error
        }
    }
}

private const val CLIP_BYTES = 2L * 1024 * 1024
private const val INDEX_BYTES = 256L * 1024

/** O(b) bytes: interpreta el índice del contenedor o el manifiesto HLS para calentar datos del clip. */
@OptIn(UnstableApi::class)
internal suspend fun CanvasMediaCache.warmClip(canvas: Canvas) {
    val uri = Uri.parse(canvas.url)
    if (Util.inferContentType(uri) == C.CONTENT_TYPE_HLS) {
        warmPlaylist(uri, canvas.clipStartMs)
    } else {
        val offset = if (canvas.clipStartMs == 0L) 0L else runInterruptible(Dispatchers.IO) {
            clipOffset(uri, canvas.clipStartMs)
        }
        factory.warm(DataSpec.Builder().setUri(uri).setPosition(offset).setLength(CLIP_BYTES - INDEX_BYTES).build())
    }
}

@OptIn(UnstableApi::class)
private suspend fun CanvasMediaCache.warmPlaylist(uri: Uri, startMs: Long) {
    fun playlist(url: Uri): HlsPlaylist {
        val source = factory.createDataSource()
        return DataSourceInputStream(source, DataSpec(url)).use { input ->
            input.open()
            HlsPlaylistParser().parse(source.uri ?: url, input)
        }
    }
    val media = runInterruptible(Dispatchers.IO) {
        when (val root = playlist(uri)) {
            is HlsMultivariantPlaylist -> root.variants.maxByOrNull { it.format.bitrate }?.let { playlist(it.url) as? HlsMediaPlaylist }
            is HlsMediaPlaylist -> root
            else -> null
        }
    } ?: return
    val segment = media.segments.firstOrNull { !it.hasGapTag && it.relativeStartTimeUs + it.durationUs > startMs * 1000 } ?: return
    suspend fun warm(segment: HlsMediaPlaylist.Segment, budget: Long) {
        val size = segment.byteRangeLength.takeIf { it > 0 }?.coerceAtMost(budget) ?: budget
        factory.warm(DataSpec.Builder().setUri(UriUtil.resolveToUri(media.baseUri, segment.url))
            .setPosition(segment.byteRangeOffset).setLength(size).build())
    }
    segment.initializationSegment?.let { warm(it, INDEX_BYTES) }
    warm(segment, CLIP_BYTES - INDEX_BYTES)
}

/**
 * Lee hasta 256 KiB de índices MP4/WebM, incluidos los que están al final del archivo.
 * O(b) con cuatro reaperturas como máximo; sin índice utilizable se conserva el prefijo.
 */
@OptIn(UnstableApi::class)
private fun CanvasMediaCache.clipOffset(uri: Uri, startMs: Long): Long {
    val extractor = BundledExtractorsAdapter(DefaultExtractorsFactory())
    val seek = PositionHolder()
    var map: SeekMap? = null
    val discard = DiscardingTrackOutput()
    val output = object : ExtractorOutput {
        override fun track(id: Int, type: Int) = discard
        override fun endTracks() = Unit
        override fun seekMap(seekMap: SeekMap) { map = seekMap }
    }
    var remaining = INDEX_BYTES
    try {
        repeat(4) {
            val source = factory.createDataSource()
            val position = seek.position
            try {
                val length = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
                val reader = DataReader { buffer, offset, size ->
                    if (Thread.currentThread().isInterrupted) throw InterruptedIOException()
                    if (remaining <= 0) return@DataReader C.RESULT_END_OF_INPUT
                    source.read(buffer, offset, minOf(size.toLong(), remaining).toInt()).also { if (it > 0) remaining -= it }
                }
                extractor.init(reader, uri, source.responseHeaders, position, if (length < 0) length else length + position, output)
                var result = Extractor.RESULT_CONTINUE
                while (map == null && result == Extractor.RESULT_CONTINUE && remaining > 0) result = extractor.read(seek)
                map?.let { return it.getSeekPoints(startMs * 1000).first.position }
                if (result != Extractor.RESULT_SEEK || remaining <= 0) return 0
            } finally {
                source.close()
            }
        }
    } catch (error: InterruptedIOException) {
        throw error
    } catch (_: IOException) {
        return 0
    } finally {
        extractor.release()
    }
    return 0
}
