package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/** Un motor capaz de convertir un `videoId` en una URL de audio (patrón Strategy). */
interface StreamStrategy {
    val name: String
    suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream>
}

class StreamUnavailableException(val videoId: String, val errors: List<Throwable>) :
    Exception("No se pudo resolver $videoId: " + errors.joinToString("; ") { it.message ?: it.javaClass.simpleName })

/**
 * Núcleo de la reproducción: caché + cadena de estrategias (Chain of Responsibility).
 *
 * - Acierto de caché: **O(1)**.
 * - Fallo de caché: **O(k)** llamadas de red en el peor caso, con k estrategias (se prueban en orden de prioridad).
 * - Espacio: O(c) con c = capacidad de la caché.
 *
 * Las resoluciones concurrentes del mismo id se serializan con un mutex por id, de modo que la
 * pre-resolución de la canción siguiente y el salto del usuario nunca duplican trabajo de red.
 */
class StreamResolver(
    private val strategies: List<StreamStrategy>,
    private val cache: ResolvedStreamCache,
    private val videoCache: ResolvedVideoCache = ResolvedVideoCache(),
) {
    private val locks = ConcurrentHashMap<String, Mutex>()

    /** Las estrategias de audio que además saben de vídeo, en el mismo orden de prioridad. */
    private val videoStrategies = strategies.filterIsInstance<VideoStreamStrategy>()
    private val searchStrategies = strategies.filterIsInstance<VideoSearchStrategy>()

    suspend fun resolve(videoId: String, quality: AudioQuality): ResolvedStream {
        val key = cacheKey(videoId, quality)
        cache.get(key)?.let { return it }
        val lock = locks.getOrPut(key) { Mutex() }
        try {
            return lock.withLock {
                cache.get(key) ?: runChain(videoId, quality, skip = null).also { cache.put(key, it) }
            }
        } finally {
            if (!lock.isLocked) locks.remove(key, lock)
        }
    }

    /**
     * Recuperación tras un HTTP 403 de [failed]: invalida su entrada y reintenta **con la siguiente
     * estrategia** de la cadena (la que falló se salta). Quien llama decide hacerlo una sola vez.
     */
    suspend fun resolveAfterFailure(videoId: String, quality: AudioQuality, failed: ResolvedStream?): ResolvedStream {
        val key = cacheKey(videoId, quality)
        cache.invalidate(key)
        return runChain(videoId, quality, skip = failed?.source).also { cache.put(key, it) }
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
    suspend fun resolveVideo(videoId: String): ResolvedVideo? {
        videoCache.get(videoId)?.let { return it }
        val key = "video/$videoId"
        val lock = locks.getOrPut(key) { Mutex() }
        try {
            return lock.withLock {
                videoCache.get(videoId) ?: runVideoChain(videoId)?.also { videoCache.put(videoId, it) }
            }
        } finally {
            if (!lock.isLocked) locks.remove(key, lock)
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

    private suspend fun runVideoChain(videoId: String): ResolvedVideo? {
        for (strategy in videoStrategies) {
            val video = try {
                strategy.resolveVideo(videoId).getOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (video != null) return video
        }
        return null
    }

    private suspend fun runChain(videoId: String, quality: AudioQuality, skip: String?): ResolvedStream {
        val errors = ArrayList<Throwable>()
        val ordered = if (skip == null) strategies else strategies.filter { it.name != skip }.ifEmpty { strategies }
        for (strategy in ordered) {
            val result = try {
                strategy.resolve(videoId, quality)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            result.onSuccess { return it }.onFailure { errors += it }
        }
        throw StreamUnavailableException(videoId, errors)
    }

    private fun cacheKey(videoId: String, quality: AudioQuality) = "$videoId/${quality.name}"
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
