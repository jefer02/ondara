package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.ContentMetadataMutations
import androidx.media3.datasource.cache.SimpleCache
import app.ondara.source.resolver.StreamHttpException
import app.ondara.source.resolver.StreamUnavailableException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.Request

internal data class DownloadSource(
    val url: String,
    val representation: String,
    val length: Long? = null,
    val headers: Map<String, String> = emptyMap(),
    /** Estrategia del resolutor que produjo la URL (p. ej. `innertube`); `null` en servidores externos. */
    val source: String? = null,
)

internal class StorageFull : IOException()

/** El tope de almacenamiento configurado por el usuario ya no deja sitio para esta pista. */
internal class StorageLimit : IOException()
private class Expired : IOException()
private const val BLOCK = 512L * 1024
private const val FORMAT = "ondara.format"
private const val EXPECTED = "ondara.expected"

@OptIn(UnstableApi::class)
internal fun SimpleCache.completeLength(id: String): Long {
    val metadata = getContentMetadata(id)
    val length = ContentMetadata.getContentLength(metadata)
    return if (length > 0 && metadata.get(EXPECTED, length) == length && isCached(id, 0, length)) length else 0
}

/**
 * Sólo pide al servidor el sufijo pendiente. Publica fragmentos de hasta 512 KiB, incluido el
 * prefijo leído antes de un corte. Dos URL pueden compartir fragmentos si coinciden formato y
 * longitud. O(b) de E/S para b bytes restantes, con memoria de transferencia constante.
 */
@OptIn(UnstableApi::class)
internal class DownloadTransfer(
    private val cache: SimpleCache,
    private val http: Call.Factory,
    private val freeSpace: () -> Long,
    /** Bytes que aún caben dentro del tope configurado (Long.MAX_VALUE = sin tope). */
    private val quotaSpace: () -> Long = { Long.MAX_VALUE },
    private val retry: NetworkRetry = NetworkRetry(),
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {
    suspend fun fetch(id: String, resolve: suspend (skipped: String?) -> DownloadSource, progress: (Long, Long) -> Unit): Long {
        var retries = 0
        var renewed = false
        var skip: String? = null
        var selected: DownloadSource? = null
        suspend fun attempt(source: DownloadSource): Long {
            val context = currentCoroutineContext()
            return runInterruptible(Dispatchers.IO) {
                var completed: Long?
                do {
                    context.ensureActive()
                    completed = copy(id, source, progress) { context.ensureActive() }
                } while (completed == null)
                completed
            }
        }
        // Un solo cambio de enlace. Los cortes conservan la representación y reabren desde el prefijo confirmado.
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                val source = selected ?: resolve(skip).also { selected = it }
                return attempt(source)
            } catch (error: Expired) {
                if (renewed) throw error
                renewed = true
                skip = selected?.source
                selected = null
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val cause = (error as? StreamUnavailableException)?.transientFailure() ?: error.transientCause() ?: throw error
                val after = (cause as? StreamHttpException)?.retryAfter
                wait(retry.delayMs(++retries, after) ?: throw error)
            }
        }
    }

    @Suppress("CyclomaticComplexMethod", "ThrowsCount", "ComplexCondition") // cada respuesta HTTP inválida (rango, longitud, 403/410, sin espacio) aborta con su propio error; ver docs/bugs/DESCARGAS_v8.md
    private fun copy(id: String, source: DownloadSource, progress: (Long, Long) -> Unit, active: () -> Unit): Long? {
        val metadata = cache.getContentMetadata(id)
        val previous = metadata.get(EXPECTED, -1L)
        if (metadata.get(FORMAT, "") != source.representation ||
            (source.length != null && previous > 0 && previous != source.length)) cache.removeResource(id)
        var position = cache.getCachedLength(id, 0, Long.MAX_VALUE).coerceAtLeast(0)
        val known = source.length ?: cache.getContentMetadata(id).get(EXPECTED, -1L)
        if (known > 0 && position == known) return finish(id, known)
        val request = Request.Builder().url(source.url)
        source.headers.forEach { (key, value) -> request.header(key, value) }
        request.header("Accept-Encoding", "identity")
        // Siempre acotado: las URLs del cliente IOS de InnerTube devuelven 403 con `bytes=N-`.
        val chunkEnd = position + 4 * 1024 * 1024
        val last = (if (known > 0) minOf(chunkEnd, known) else chunkEnd) - 1
        request.header("Range", "bytes=$position-$last")
        http.newCall(request.build()).execute().use { response ->
            if (response.code != 200 && response.code != 206) {
                android.util.Log.w("OndaraDownload", "HTTP ${response.code} range=$position-$last len=${source.length} src=${source.representation}")
            }
            if (response.code == 403 || response.code == 410) throw Expired()
            if (response.code == 429 || response.code in 500..599) throw StreamHttpException(response.code, response.header("Retry-After"))
            if (response.code != 200 && response.code != 206) throw IOException("HTTP ${response.code}")
            val body = response.body
            val range = response.header("Content-Range")?.let { RANGE.matchEntire(it) }
            val end = if (response.code == 206) {
                if (range == null || range.groupValues[1].toLongOrNull() != position) throw IOException("Rango incorrecto")
                range.groupValues[2].toLong() + 1
            } else body.contentLength()
            val length = if (response.code == 206) range!!.groupValues[3].toLong() else end.takeIf { it > 0 } ?: known
            if (known > 0 && source.length == null && length > 0 && known != length) {
                // El servidor ha sustituido el archivo mientras estaba en pausa.
                cache.removeResource(id)
                throw IOException("Cambió la longitud de la pista")
            }
            val responseEnd = end.takeIf { it >= 0 } ?: length
            if (length <= 0 || responseEnd <= position || responseEnd > length ||
                (known > 0 && known != length) || (response.code == 200 && responseEnd != length)) {
                throw IOException("Longitud de audio incorrecta")
            }
            if (freeSpace() - (length - position) < 1024 * 1024) throw StorageFull()
            if (quotaSpace() - (length - position) < 1024 * 1024) throw StorageLimit()
            cache.applyContentMetadataMutations(id, ContentMetadataMutations().set(FORMAT, source.representation).set(EXPECTED, length))
            val input = body.source()
            if (response.code == 200 && position > 0) input.skip(position)
            val buffer = ByteArray(32 * 1024)
            while (position < responseEnd) {
                active()
                val size = minOf(BLOCK, responseEnd - position)
                position += writeSpan(id, position, size, input, buffer, active)
                progress(position, length)
            }
            if (!input.exhausted()) {
                cache.removeResource(id)
                throw IOException("Audio mayor de lo esperado")
            }
            return if (position == length) finish(id, length) else null
        }
    }

    /** Confirma sólo los bytes escritos al cerrar el fichero, incluso si la lectura fue interrumpida. */
    @Suppress("NestedBlockDepth") // bucle de lectura con reintento y comprobación de cancelación dentro del flujo abierto
    private fun writeSpan(
        id: String, position: Long, size: Long, input: okio.BufferedSource, buffer: ByteArray, active: () -> Unit,
    ): Long {
        val hole = cache.startReadWrite(id, position, size)
        if (hole.isCached) {
            val skip = minOf(hole.position + hole.length - position, size)
            input.skip(skip)
            return skip
        }
        try {
            val limit = minOf(size, hole.length.takeIf { it > 0 } ?: size)
            val file = cache.startFile(id, position, limit)
            var count = 0L
            try {
                file.outputStream().use { output ->
                    while (count < limit) {
                        active()
                        val n = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - count).toInt())
                        if (n < 0) throw IOException("Audio truncado")
                        output.write(buffer, 0, n)
                        count += n
                    }
                }
            } finally {
                if (count == file.length() && count > 0) cache.commitFile(file, count) else file.delete()
            }
            return count
        } finally {
            cache.releaseHoleSpan(hole)
        }
    }

    private fun finish(id: String, length: Long): Long {
        if (!cache.isCached(id, 0, length) || cache.getCachedBytes(id, 0, Long.MAX_VALUE) != length) {
            throw IOException("Audio incompleto")
        }
        val mutations = ContentMetadataMutations()
        ContentMetadataMutations.setContentLength(mutations, length)
        cache.applyContentMetadataMutations(id, mutations)
        return length
    }

    private companion object {
        val RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
    }
}
