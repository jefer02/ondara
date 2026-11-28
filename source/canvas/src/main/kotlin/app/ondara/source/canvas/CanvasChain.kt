// Adaptado de Echo Music (https://github.com/EchoMusicApp/Echo-Music), GPL-3.0.
package app.ondara.source.canvas

import app.ondara.core.domain.KeyedMutex
import app.ondara.core.domain.PerfLog
import app.ondara.core.model.Canvas
import app.ondara.core.model.CanvasSource
import app.ondara.core.model.CanvasState
import app.ondara.core.model.Lyrics
import app.ondara.core.model.Song
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/** Resultado con identidad comprobable y caducidad de la URL. */
@Serializable
data class CanvasResult(val canvas: Canvas, val artist: String, val expiresAtMs: Long)

fun interface CanvasProvider {
    suspend fun resolve(song: Song): CanvasResult?
    val timeoutMs: Long get() = 1_200
}

/** Normaliza acentos, puntuación y espacios. O(c) en caracteres. */
fun normalizeCanvasText(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
    .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

/** Comparación estricta por artista; evita coincidencias parciales como «Air» y «Air Supply». O(c). */
fun canvasArtistMatches(song: Song, artist: String): Boolean {
    val returned = normalizeCanvasText(artist.removeSuffix("VEVO").removeSuffix(" - Topic"))
    return returned.isNotEmpty() && (normalizeCanvasText(song.artistLine) == returned ||
        song.artists.any { normalizeCanvasText(it.name) == returned })
}

/** Los errores de un proveedor delegan; la cancelación del consumidor nunca se absorbe. */
suspend fun <T> canvasAttempt(block: suspend () -> T): T? = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

data class CanvasEntry(val result: CanvasResult?, val expiresAtMs: Long)

interface CanvasStore {
    suspend fun get(key: String): CanvasEntry?
    suspend fun put(key: String, entry: CanvasEntry)
    suspend fun remove(key: String)
}

/** O(p) por fallo, O(1) por acierto tras normalizar la clave. La red solo bloquea su propia clave. */
class CanvasChain(
    private val providers: List<CanvasProvider>,
    private val store: CanvasStore? = null,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val locks = KeyedMutex()
    private val cache = object : LinkedHashMap<String, CanvasEntry>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CanvasEntry>?) = size > 64
    }

    /** Emisión de estado; O(p) al resolver y O(1) con caché. */
    fun observeCanvas(song: Song, youtubeAllowed: Boolean = true) = flow<CanvasState> {
        emit(CanvasState.Loading(song.id))
        val result = resolve(song, youtubeAllowed)
        emit(result?.let { CanvasState.Ready(it.canvas) } ?: CanvasState.None(song.id))
    }

    private fun key(song: Song, youtubeAllowed: Boolean): String {
        // Un negativo con YouTube desactivado nunca debe ocultar el respaldo al recuperar Wi-Fi.
        val artist = normalizeCanvasText(song.artistLine)
        val title = normalizeCanvasText(song.title)
        val identity = if (artist.isEmpty() || title.isEmpty()) "id/${song.id}" else "$artist/$title"
        return "$identity/$youtubeAllowed"
    }

    suspend fun resolve(song: Song, youtubeAllowed: Boolean = true): CanvasResult? {
        val key = key(song, youtubeAllowed)
        return locks.withKey(key) {
            val hit = synchronized(cache) { cache[key] } ?: canvasAttempt { store?.get(key) }
            if (hit != null && hit.expiresAtMs > now()) {
                synchronized(cache) { cache[key] = hit }
                return@withKey hit.result?.let { it.copy(canvas = it.canvas.copy(songId = song.id)) }
            }
            val entry = fetch(song, youtubeAllowed) ?: return@withKey null
            canvasAttempt { store?.put(key, entry) }
            synchronized(cache) { cache[key] = entry }
            entry.result
        }
    }

    /** O(p) tareas simultáneas. Un timeout no demuestra la ausencia de canvas durante 24 h. */
    private suspend fun fetch(song: Song, youtubeAllowed: Boolean): CanvasEntry? = coroutineScope {
        val event = PerfLog.event(song.id)
        val jobs = providers.map { provider -> async { attempt(provider, song, event) } }
        try {
            var complete = true
            for (job in jobs) {
                val response = job.await()
                if (response == null) complete = false
                val candidate = response?.result ?: continue
                if (!youtubeAllowed && candidate.canvas.source == CanvasSource.YOUTUBE_CLIP) continue
                if (canvasArtistMatches(song, candidate.artist) && candidate.expiresAtMs > now() + 60_000) {
                    return@coroutineScope CanvasEntry(candidate, candidate.expiresAtMs - 60_000)
                }
            }
            if (complete) CanvasEntry(null, now() + 86_400_000) else null
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    private data class Response(val result: CanvasResult?)

    private suspend fun attempt(provider: CanvasProvider, song: Song, event: PerfLog.Event?): Response? {
        val start = PerfLog.now()
        var status = "cancelado"
        try {
            val response = withTimeoutOrNull(provider.timeoutMs) { Response(provider.resolve(song)) }
            status = when {
                response == null -> "timeout"
                response.result == null -> "vacio"
                else -> "ok"
            }
            return response
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "fallo"
            return null
        } finally {
            PerfLog.record(song.id, "canvas/${provider.javaClass.simpleName}/$status", event, PerfLog.now() - start)
        }
    }

    /** Invalida ambas políticas en memoria y en el almacén tras un error de vídeo. O(1). */
    suspend fun invalidate(song: Song) {
        for (allowed in listOf(false, true)) {
            val key = key(song, allowed)
            locks.withKey(key) {
                synchronized(cache) { cache.remove(key) }
                canvasAttempt { store?.remove(key) }
            }
        }
    }
}

/**
 * Clip de siete segundos centrado o desde la primera línea más repetida (empate: primera aparición).
 * O(n + c) tiempo y espacio, n líneas y c caracteres normalizados; límites O(1).
 */
fun canvasClip(durationMs: Long, lyrics: Lyrics? = null): Pair<Long, Long> {
    val duration = durationMs.coerceAtLeast(0)
    val length = minOf(7_000L, duration)
    val lines = if (lyrics?.synced == true) lyrics.lines else emptyList()
    val normalized = lines.map { normalizeCanvasText(it.text) }
    val counts = normalized.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
    val repeated = normalized.indices.maxByOrNull { counts[normalized[it]] ?: 0 }
        ?.takeIf { (counts[normalized[it]] ?: 0) >= 2 }
    val start = (repeated?.let { lines[it].startMs } ?: ((duration - length) / 2)).coerceIn(0, duration - length)
    return start to start + length
}

/** TTL máximo de un día, reducido por caducidades explícitas de la URL. O(u) caracteres de URL. */
fun canvasUrlExpiry(url: String, nowMs: Long): Long {
    val expiry = Regex("(?:[?&])(?:expire|expires|exp)=([0-9]+)", RegexOption.IGNORE_CASE)
        .find(url)?.groupValues?.get(1)?.toLongOrNull()
    val epochMs = expiry?.let { if (it < 10_000_000_000L) it * 1000 else it }
    return minOf(nowMs + 86_400_000, epochMs ?: Long.MAX_VALUE)
}
