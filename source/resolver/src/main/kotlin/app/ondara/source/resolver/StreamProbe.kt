package app.ondara.source.resolver

import app.ondara.core.model.ResolvedStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

internal class InconclusiveStreamProbe(val status: Int?) : IOException("Comprobación de rango indeterminada")
internal class RejectedStreamProbe(val status: Int) : IOException("El servidor rechazó el enlace de audio ($status)")

/** HTTP transitorio. Conserva solo los datos necesarios para programar el reintento. */
class StreamHttpException(val status: Int, val retryAfter: String?) : IOException("HTTP $status")

/** Comprueba el inicio reproducible y el último byte declarado sin descargar el flujo. */
class StreamProbe(private val client: OkHttpClient) {
    // O(1) por entrada. Solo se entrega el bloque del candidato validado, nunca el de otra firma o calidad.
    private val prefixes = object : LinkedHashMap<String, Pair<ResolvedStream, ByteArray>>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<ResolvedStream, ByteArray>>?) = size > 16
    }

    @Volatile private var slowNetworkUntil = 0L

    @Synchronized
    fun takePrefix(stream: ResolvedStream): ByteArray? =
        prefixes[stream.videoId]?.takeIf { it.first === stream }?.let { prefixes.remove(stream.videoId)?.second }

    suspend fun validate(stream: ResolvedStream) {
        val last = stream.contentLength?.takeIf { it > 1 }?.minus(1)
        val prefix = AtomicReference<ByteArray?>()
        validateStreamRanges(last) { start, end, inspectBody ->
            val block = if (inspectBody) prefix else null
            val patient = System.currentTimeMillis() < slowNetworkUntil
            try {
                probe(stream, start, end, block, if (patient) SLOW_TIMEOUT_MS else FAST_TIMEOUT_MS)
            } catch (slow: InconclusiveStreamProbe) {
                if (slow.status != null || patient) throw slow
                // Los demás sondeos de esta red no repiten la espera corta que ya sabemos insuficiente.
                slowNetworkUntil = System.currentTimeMillis() + SLOW_NETWORK_MEMORY_MS
                // En datos móviles abrir otra conexión TLS con googlevideo supera a menudo el primer plazo. Sin esta
                // segunda oportunidad, un enlace que YouTube solo sirve al inicio pasaba «sin confirmar» y daba 403 en 0:00.
                probe(stream, start, end, block, SLOW_TIMEOUT_MS)
            }
        }
        // Publicar solo tras confirmar también el último byte (hay enlaces que fallan en el segundo fragmento).
        prefix.get()?.let { synchronized(this) { prefixes[stream.videoId] = stream to it } }
    }

    private suspend fun probe(
        stream: ResolvedStream, start: Long, end: Long, prefix: AtomicReference<ByteArray?>?, timeoutMs: Long,
    ): Int {
        val request = Request.Builder().url(stream.url).apply {
            stream.headers.forEach { (name, value) -> header(name, value) }
            header("Range", "bytes=$start-$end")
            header("Accept-Encoding", "identity")
        }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            call.timeout().timeout(timeoutMs, TimeUnit.MILLISECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(InconclusiveStreamProbe(null))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { interpret(it, start, end, stream.contentLength, prefix) }
                    }.recoverCatching { failure ->
                        if (failure is IOException && failure !is RejectedStreamProbe && failure !is InconclusiveStreamProbe && failure !is StreamHttpException) {
                            throw InconclusiveStreamProbe(null)
                        }
                        throw failure
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun interpret(
        response: Response, start: Long, end: Long, length: Long?, block: AtomicReference<ByteArray?>?,
    ): Int {
        val status = response.code
        if (status in setOf(401, 403, 404, 410)) throw RejectedStreamProbe(status)
        if (status == 429 || status in 500..599) throw StreamHttpException(status, response.header("Retry-After"))
        if (block != null && status in 200..299) {
            val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            val input = response.body.source()
            input.request(12)
            val prefix = input.buffer.snapshot(minOf(12, input.buffer.size.toInt())).utf8().trimStart().lowercase()
            if (contentType == "text/html" || contentType == "application/json" ||
                prefix.startsWith("<html") || prefix.startsWith("<!doctype")
            ) throw StreamFormatException()
            if (status == 206) capture(response, end, length, block)
        }
        if (status == 206 && response.header("Content-Range")?.startsWith("bytes $start-") != true) {
            throw InconclusiveStreamProbe(status)
        }
        return status
    }

    /** Una respuesta 200 puede ser el archivo entero. Solo se guarda un prefijo 206 íntegro. */
    private fun capture(response: Response, end: Long, length: Long?, block: AtomicReference<ByteArray?>) {
        val range = response.header("Content-Range") ?: return
        if (!range.startsWith("bytes 0-$end/")) return
        if (length != null && range.substringAfter('/').toLongOrNull() != length) return
        val input = response.body.source()
        if (input.request(end + 1)) block.set(input.readByteArray(end + 1))
    }
}

private const val FAST_TIMEOUT_MS = 1_000L
private const val SLOW_TIMEOUT_MS = 5_000L
private const val SLOW_NETWORK_MEMORY_MS = 60_000L

/** O(1) peticiones por candidato. Los dos rangos son independientes y comparten la latencia de red. */
internal suspend fun validateStreamRanges(last: Long?, probe: suspend (Long, Long, Boolean) -> Int) = coroutineScope {
    val tail = last?.let { end ->
        async {
            try {
                Result.success(probe(end, end, false))
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
    }
    val first = try {
        probe(0, minOf(last ?: 4095, 4095), true)
    } catch (error: InconclusiveStreamProbe) {
        // Un 403/410 confirmado al final invalida incluso un inicio indeterminado.
        tail?.await()?.getOrThrow()
        throw error
    }
    val status = tail?.await()?.getOrThrow()
    if (first != 206) throw InconclusiveStreamProbe(first)
    if (status != null && status != 206) throw InconclusiveStreamProbe(status)
}
