package app.ondara.source.resolver

import app.ondara.core.domain.KeyedMutex
import app.ondara.core.domain.PerfLog
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import java.util.BitSet
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Un motor capaz de convertir un `videoId` en una URL de audio (patrón Strategy). */
interface StreamStrategy {
    val name: String
    val enabled: Boolean get() = true
    suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream>
}

class StreamUnavailableException(val videoId: String, val errors: List<Throwable>) :
    Exception("No se pudo resolver $videoId: " + errors.joinToString("; ") { it.message ?: it.javaClass.simpleName })

/**
 * Núcleo de la reproducción: caché + cadena de estrategias (Chain of Responsibility).
 *
 * - Acierto de caché: **O(1)**.
 * - Fallo de caché: **O(k)** llamadas de red en el peor caso, con k estrategias en paralelo.
 * - Espacio: O(c) con c = capacidad de la caché.
 *
 * Las resoluciones concurrentes del mismo id se serializan con un mutex por id, de modo que la
 * pre-resolución de la canción siguiente y el salto del usuario nunca duplican trabajo de red.
 */
class StreamResolver(
    private val strategies: List<StreamStrategy>,
    private val cache: ResolvedStreamCache,
    private val videoCache: ResolvedVideoCache = ResolvedVideoCache(),
    private val graceMs: Long = 800,
    private val timeoutMs: Long = 20_000,
    private val clockMs: () -> Long = PerfLog::now,
    /**
     * Estrategias de vídeo, en orden. Por defecto, las de audio que saben de vídeo. En la app solo NewPipe:
     * las URLs del cliente IOS de InnerTube solo aceptan rangos acotados y ExoPlayer pide rangos abiertos
     * (`bytes=N-`), así que devolvían 403 y ni el canvas ni el modo vídeo llegaban a sonar.
     */
    videoStrategies: List<VideoStreamStrategy>? = null,
    /** El vídeo no bloquea el audio: NewPipe (JS + Rhino) puede tardar varios segundos en un móvil. */
    private val videoTimeoutMs: Long = 20_000,
    private val youtubeFirst: () -> Boolean = { false },
) {
    private val locks = KeyedMutex()

    /** Las estrategias de audio que además saben de vídeo, en el mismo orden de prioridad. */
    private val videoStrategies = videoStrategies ?: strategies.filterIsInstance<VideoStreamStrategy>()
    private val searchStrategies = strategies.filterIsInstance<VideoSearchStrategy>()

    suspend fun resolve(videoId: String, quality: AudioQuality): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        cache.get(key)?.let { return it }
        return locks.withKey(key) {
            cache.get(key) ?: runChain(videoId, quality, preferYoutube, skip = null).also { cache.put(key, it) }
        }
    }

    /** Las descargas solicitan una URL nueva aun si la anterior sigue dentro del TTL. */
    suspend fun resolveFresh(videoId: String, quality: AudioQuality): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        return locks.withKey(key) {
            cache.invalidate(key)
            runChain(videoId, quality, preferYoutube, skip = null).also { cache.put(key, it) }
        }
    }

    /**
     * Recuperación tras un HTTP 403 de [failed]: invalida su entrada y reintenta **con la siguiente
     * estrategia** de la cadena (la que falló se salta). Quien llama decide hacerlo una sola vez.
     */
    suspend fun resolveAfterFailure(videoId: String, quality: AudioQuality, failed: ResolvedStream?): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        return locks.withKey(key) {
            cache.get(key)?.takeIf { failed != null && it.url != failed.url } ?: run {
                cache.invalidate(key)
                val fresh = try {
                    runChain(videoId, quality, preferYoutube, skip = failed?.source)
                } catch (alternatives: StreamUnavailableException) {
                    // Un enlace firmado puede caducar aunque su proveedor siga disponible.
                    val original = strategies.firstOrNull { it.enabled && it.name == failed?.source } ?: throw alternatives
                    attempt(videoId, "audio/${original.name}", PerfLog.event(videoId), timeoutMs) {
                        original.resolve(videoId, quality).getOrThrow().also {
                            check(it.url.isNotBlank() && it.url != failed?.url && cache.usable(it)) { "El enlace de audio sigue caducado" }
                        }
                    }.getOrElse { error ->
                        if (error is CancellationException) throw error
                        throw StreamUnavailableException(videoId, alternatives.errors + error)
                    }
                }
                fresh.also { cache.put(key, it) }
            }
        }
    }

    /** Pre-resuelve sin propagar errores; devuelve `true` si quedó en caché. */
    suspend fun prefetch(videoId: String, quality: AudioQuality): Boolean = try {
        resolve(videoId, quality)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }

    fun cached(videoId: String, quality: AudioQuality): ResolvedStream? = cache.get(cacheKey(videoId, quality))

    fun invalidate(videoId: String, quality: AudioQuality) = cache.invalidate(cacheKey(videoId, quality))

    /**
     * Resuelve las pistas de **vídeo** de [videoId] para Canvas, con preferencia por 1080p sin audio.
     * Conserva también las pistas progresivas por compatibilidad. Devuelve `null` si ninguna
     * estrategia encuentra vídeo (nunca lanza, salvo cancelación).
     *
     * Misma forma que [resolve]: acierto de caché **O(1)**; fallo **O(k)** llamadas de red con k
     * estrategias de vídeo; las resoluciones concurrentes del mismo id comparten un mutex.
     */
    suspend fun resolveVideo(videoId: String, songId: String = videoId): ResolvedVideo? {
        videoCache.get(videoId)?.let { return it }
        val key = "video/$videoId"
        return locks.withKey(key) {
            videoCache.get(videoId) ?: runVideoChain(videoId, songId)?.also { videoCache.put(videoId, it) }
        }
    }

    fun cachedVideo(videoId: String): ResolvedVideo? = videoCache.get(videoId)

    /** Tras un 403 del reproductor de vídeo: la siguiente [resolveVideo] vuelve a la red. O(1). */
    fun invalidateVideo(videoId: String) = videoCache.invalidate(videoId)

    /**
     * Busca vídeos musicales por texto con la primera estrategia que devuelva resultados.
     * O(s) llamadas de red con s estrategias de búsqueda; lista vacía si ninguna responde.
     */
    suspend fun searchVideos(query: String): List<VideoSearchHit> {
        for (strategy in searchStrategies) {
            val hits = try {
                strategy.searchVideos(query).getOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!hits.isNullOrEmpty()) return hits
        }
        return emptyList()
    }

    private suspend fun runVideoChain(videoId: String, songId: String): ResolvedVideo? {
        val result = race(songId, "video", videoStrategies.map { it.name }, videoTimeoutMs) { index ->
            videoStrategies[index].resolveVideo(videoId).getOrThrow().also {
                check(it.hasVideo && videoCache.usable(it)) { "Vídeo vacío o caducado" }
            }
        }
        return result.getOrNull()
    }

    private suspend fun runChain(videoId: String, quality: AudioQuality, preferYoutube: Boolean, skip: String?): ResolvedStream {
        val eligible = strategies.filter { it.enabled && it.name != skip }
        val ordered = if (preferYoutube) eligible.sortedBy { it.name == "extension" } else eligible
        return race(videoId, "audio", ordered.map { it.name }, timeoutMs) { index ->
            ordered[index].resolve(videoId, quality).getOrThrow().also {
                check(it.url.isNotBlank() && cache.usable(it)) { "URL de audio vacía o caducada" }
            }
        }.getOrThrow()
    }

    private data class Arrival<T>(val index: Int, val at: Long, val result: Result<T>) {
        fun higherPriority(other: Arrival<T>?) = if (other == null || index < other.index) this else other
    }

    /**
     * O(k) tiempo y espacio locales. Antes del límite solo se espera a prioridades aún posibles.
     * El temporizador despierta al árbitro aunque ninguna estrategia complete al cerrar la ventana.
     */
    private suspend fun <T : Any> race(
        id: String, type: String, names: List<String>, timeout: Long, load: suspend (Int) -> T,
    ): Result<T> = coroutineScope {
        val deadline = clockMs() + graceMs
        val arrivals = Channel<Arrival<T>?>(Channel.UNLIMITED)
        val event = PerfLog.event(id)
        val jobs = names.mapIndexed { index, name ->
            launch {
                val result = attempt(id, "$type/$name", event, timeout) { load(index) }
                arrivals.trySend(Arrival(index, clockMs(), result))
            }
        }
        val timer = launch {
            delay((deadline - clockMs()).coerceAtLeast(0))
            arrivals.send(null)
        }
        try {
            choose(id, names.size, deadline, arrivals)
        } finally {
            timer.cancel()
            jobs.forEach { it.cancel() }
        }
    }

    /** O(k): el cursor cruza cada prioridad una vez, incluso si las respuestas llegan desordenadas. */
    private suspend fun <T : Any> choose(
        id: String, count: Int, deadline: Long, arrivals: Channel<Arrival<T>?>,
    ): Result<T> {
        val done = BitSet(count)
        val errors = mutableListOf<Throwable>()
        var firstPending = 0
        var best: Arrival<T>? = null
        var graceEnded = false
        while (firstPending < count) {
            val arrival = arrivals.receive()
            if (arrival == null || arrival.at > deadline) graceEnded = true
            if (graceEnded && best != null) break
            if (arrival == null) continue
            done.set(arrival.index)
            firstPending = done.nextClearBit(firstPending)
            val error = arrival.result.exceptionOrNull()
            if (error is CancellationException) throw error
            if (error != null) errors += error
            else best = arrival.higherPriority(best)
            if (best != null && (graceEnded || best.index < firstPending)) break
        }
        return best?.result ?: Result.failure(StreamUnavailableException(id, errors))
    }

    private suspend fun <T : Any> attempt(
        id: String, stage: String, event: PerfLog.Event?, timeout: Long, load: suspend () -> T,
    ): Result<T> {
        val start = clockMs()
        val result = try {
            Result.success(withTimeoutOrNull(timeout) { load() } ?: throw TimeoutException("$stage excedió $timeout ms"))
        } catch (error: Exception) {
            Result.failure(error)
        }
        val status = when (result.exceptionOrNull()) {
            null -> "ok"
            is TimeoutException -> "timeout"
            is CancellationException -> "cancelada"
            else -> "fallo"
        }
        PerfLog.record(id, "$stage/$status", event, clockMs() - start)
        return result
    }

    private fun cacheKey(videoId: String, quality: AudioQuality, preferYoutube: Boolean = youtubeFirst()) =
        if (preferYoutube) "$videoId/${quality.name}/youtube" else "$videoId/${quality.name}"
}

/**
 * Caché LRU con TTL para URLs resueltas.
 *
 * `LinkedHashMap(accessOrder = true)` mantiene el orden de uso: `get`/`put` son **O(1)** amortizado
 * y el desalojo del menos usado también. El TTL sale del propio `expire` de la URL de YouTube
 * (menos un margen de seguridad para que una canción no caduque a mitad de reproducción).
 * Espacio: O(capacity).
 */
class ResolvedStreamCache(
    private val capacity: Int = 64,
    private val safetyMarginMs: Long = 10 * 60_000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val map = object : LinkedHashMap<String, ResolvedStream>(capacity, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolvedStream>?) = size > capacity
    }

    @Synchronized
    fun get(key: String): ResolvedStream? {
        val hit = map[key] ?: return null
        if (hit.isExpired(now() + safetyMarginMs)) {
            map.remove(key)
            return null
        }
        return hit
    }

    internal fun usable(stream: ResolvedStream) = !stream.isExpired(now())

    @Synchronized
    fun put(key: String, stream: ResolvedStream) {
        map[key] = stream
    }

    @Synchronized
    fun invalidate(key: String) {
        map.remove(key)
    }

    @Synchronized
    fun clear() = map.clear()

    val size: Int @Synchronized get() = map.size
}

internal object StreamUrls {
    private val EXPIRE = Regex("""[?&/]expire[=/](\d{9,11})""")
    private const val DEFAULT_TTL_MS = 5 * 60 * 60_000L

    /** Lee el parámetro `expire` (epoch en segundos) de una URL de googlevideo; si falta asume 5 h. */
    fun expiresAtMs(url: String, nowMs: Long = System.currentTimeMillis()): Long =
        EXPIRE.find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000) ?: (nowMs + DEFAULT_TTL_MS)
}

/** Candidato de audio independiente del motor, para compartir el criterio de selección. */
internal data class AudioCandidate(
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val contentLength: Long?,
    val loudnessDb: Float?,
    val itag: Int? = null,
    val averageBitrate: Int? = null,
) {
    val rankingBitrate: Int
        get() = when (itag) {
            141 -> 256_000
            251 -> 160_000
            140 -> 128_000
            250 -> 70_000
            249 -> 50_000
            139 -> 48_000
            else -> bitrate
        }

    val isOpus: Boolean
        get() = when (itag) {
            249, 250, 251 -> true
            else -> mimeType.contains("opus", ignoreCase = true)
        }
}

/**
 * Ordena los itags conocidos por calidad y usa el bitrate nominal para los demás.
 * Prefiere Opus en caso de empate. Si todas superan el tope, elige la más ligera.
 * O(f) tiempo y O(1) espacio con f formatos.
 */
internal fun List<AudioCandidate>.pick(quality: AudioQuality): AudioCandidate? {
    val ranking = compareBy<AudioCandidate> { it.rankingBitrate }.thenBy { it.isOpus }
    return asSequence().filter { it.rankingBitrate in 1..quality.maxBitrate }.maxWithOrNull(ranking)
        ?: asSequence().filter { it.rankingBitrate > 0 }
            .minWithOrNull(compareBy<AudioCandidate> { it.rankingBitrate }.thenByDescending { it.isOpus })
        ?: maxWithOrNull(ranking)
}
