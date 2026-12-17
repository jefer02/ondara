package app.ondara.source.resolver

import app.ondara.core.model.ResolvedStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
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

/** Comprueba el inicio reproducible y el último byte declarado sin descargar el flujo. */
class StreamProbe(private val client: OkHttpClient) {
    suspend fun validate(stream: ResolvedStream) {
        val last = stream.contentLength?.takeIf { it > 1 }?.minus(1)
        validateStreamRanges(last) { start, end, inspectBody -> probe(stream, start, end, inspectBody) }
    }

    private suspend fun probe(stream: ResolvedStream, start: Long, end: Long, inspectBody: Boolean): Int {
        val request = Request.Builder().url(stream.url).apply {
            stream.headers.forEach { (name, value) -> header(name, value) }
            header("Range", "bytes=$start-$end")
            header("Accept-Encoding", "identity")
        }.build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            call.timeout().timeout(1, TimeUnit.SECONDS)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(InconclusiveStreamProbe(null))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use { interpret(it, start, inspectBody) }
                    }.recoverCatching { failure ->
                        if (failure is IOException && failure !is RejectedStreamProbe && failure !is InconclusiveStreamProbe) {
                            throw InconclusiveStreamProbe(null)
                        }
                        throw failure
                    }
                    continuation.resumeWith(result)
                }
            })
        }
    }

    private fun interpret(response: Response, start: Long, inspectBody: Boolean): Int {
        val status = response.code
        if (status in setOf(401, 403, 404, 410)) throw RejectedStreamProbe(status)
        if (inspectBody && status in 200..299) {
            val contentType = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            val input = response.body.source()
            val prefix = if (input.request(12)) input.buffer.snapshot(12).utf8().trimStart().lowercase() else ""
            if (contentType == "text/html" || contentType == "application/json" ||
                prefix.startsWith("<html") || prefix.startsWith("<!doctype")
            ) throw StreamFormatException()
        }
        if (status == 206 && response.header("Content-Range")?.startsWith("bytes $start-") != true) {
            throw InconclusiveStreamProbe(status)
        }
        return status
    }
}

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
    val first = probe(0, minOf(last ?: 4095, 4095), true)
    if (first != 206) throw InconclusiveStreamProbe(first)
    val status = tail?.await()?.getOrThrow()
    if (status != null && status != 206) throw InconclusiveStreamProbe(status)
}
