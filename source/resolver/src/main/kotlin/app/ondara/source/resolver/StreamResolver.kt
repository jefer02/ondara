package app.ondara.source.resolver

import app.ondara.core.domain.KeyedMutex
import app.ondara.core.domain.PerfLog
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.ResolvedStream
import app.ondara.core.model.Song
import java.util.BitSet
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Un motor capaz de convertir un `videoId` en una URL de audio (patrón Strategy). */
interface StreamStrategy {
    val name: String
    val enabled: Boolean get() = true
    suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream>
    suspend fun candidates(videoId: String, quality: AudioQuality): Result<List<ResolvedStream>> =
        resolve(videoId, quality).map(::listOf)

    /**
     * El servidor rechazó (403) todos los enlaces de esta estrategia: descarta el estado que pudo producirlos.
     * `true` si merece la pena pedirlos otra vez.
     */
    suspend fun refresh(): Boolean = false

    /**
     * El servidor rechazó todos los enlaces por [attempt]-ésima vez: `true` si merece la pena pedirlos de nuevo.
     * Por defecto, una sola vez y tras [refresh].
     */
    suspend fun renew(attempt: Int): Boolean = attempt == 1 && refresh()
}

class StreamFormatException : IllegalStateException("Sin formato de audio compatible")
class StreamAccessException(val kind: Kind, cause: Throwable? = null) : IllegalStateException(kind.name, cause) {
    enum class Kind { AGE, REGION, UNAVAILABLE, TEMPORARY }

    /** La propia canción lo impide (edad, región, retirada): repetir la petición no lo cambia. */
    val definitive: Boolean get() = kind != Kind.TEMPORARY
}

class StreamUnavailableException(val videoId: String, val errors: List<Throwable>) :
    Exception("No se encontró un enlace de audio reproducible")

/**
 * O(1) por suscripción. Cada consumidor puede abandonar sin cancelar a los demás. El último
 * cancela la petición compartida, incluidos el extractor, las estrategias y los sondeos.
 */
internal class SharedLoads<T> {
    private class Entry<T>(val task: Deferred<T>, var users: Int = 0)
    private val loads = mutableMapOf<String, Entry<T>>()

    suspend fun await(key: String, load: suspend () -> T): T {
        val context = currentCoroutineContext()
        context.ensureActive()
        val entry = synchronized(loads) {
            loads.getOrPut(key) {
                Entry(CoroutineScope(context.minusKey(Job)).async(start = CoroutineStart.LAZY) { load() })
            }.also { it.users++ }
        }
        try {
            return entry.task.await()
        } finally {
            val last = synchronized(loads) {
                if (--entry.users == 0) loads.remove(key) else null
            }
            last?.task?.cancel()
        }
    }
}

/**
 * Núcleo de la reproducción: caché + cadena de estrategias (Chain of Responsibility).
 *
 * - Acierto de caché: **O(1)**.
 * - Fallo de caché: **O(k)** llamadas de red en el peor caso, con k estrategias en paralelo.
 * - Espacio: O(c) con c = capacidad de la caché.
 *
 * Las resoluciones idénticas comparten éxito o fallo. El mutex coordina las renovaciones explícitas
 * de descargas y recuperación con la reproducción.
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
    private val validate: suspend (ResolvedStream) -> Unit = {},
    private val supportsDecoder: (String) -> Boolean = { true },
    private val findCounterpart: suspend (Song) -> String? = { null },
    private val providerKey: () -> String = { "" },
) {
    private val locks = KeyedMutex()
    private val loads = SharedLoads<ResolvedStream>()
    private val metadataLoads = SharedLoads<List<ResolvedStream>>()
    private data class Metadata(val key: String, val candidates: List<ResolvedStream>)

    @Volatile private var pending: Metadata? = null

    /** Las estrategias de audio que además saben de vídeo, en el mismo orden de prioridad. */
    private val videoStrategies = videoStrategies ?: strategies.filterIsInstance<VideoStreamStrategy>()
    private val searchStrategies = strategies.filterIsInstance<VideoSearchStrategy>()

    suspend fun resolve(videoId: String, quality: AudioQuality, song: Song? = null): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        cache.get(key)?.let { return it }
        return loads.await(key) {
            locks.withKey(key) {
                cache.get(key) ?: runChain(videoId, quality, preferYoutube, skip = null, rejectedUrl = null, song = song, useMetadata = true)
                    .also {
                        currentCoroutineContext().ensureActive()
                        cache.put(key, it)
                    }
            }
        }
    }

    /** Solo la primera estrategia habilitada, sin GET de audio. O(f) para f formatos de una pista. */
    suspend fun prefetchMetadata(videoId: String, quality: AudioQuality) {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        if (cache.get(key) != null) return
        val eligible = strategies.filter { it.enabled }
        val first = (if (preferYoutube) eligible.firstOrNull { it.name != "extension" } else null) ?: eligible.firstOrNull() ?: return
        withTimeoutOrNull(timeoutMs) { candidates(first, videoId, quality, key, warm = true) }
    }

    private suspend fun candidates(
        strategy: StreamStrategy, id: String, quality: AudioQuality, key: String, warm: Boolean,
    ): List<ResolvedStream> {
        val metadataKey = "$key/${strategy.name}"
        val result = metadataLoads.await(metadataKey) {
            pending?.takeIf { it.key == metadataKey && it.candidates.all(cache::reusable) }?.candidates
                ?: strategy.candidates(id, quality).getOrThrow().also {
                    if (warm) pending = Metadata(metadataKey, it)
                }
        }
        if (!warm && pending?.key == metadataKey) pending = null
        return result
    }

    /** Las descargas solicitan una URL nueva aun si la anterior sigue dentro del TTL. */
    suspend fun resolveFresh(videoId: String, quality: AudioQuality, timeoutMs: Long = this.timeoutMs): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        return locks.withKey(key) {
            cache.invalidate(key)
            runChain(videoId, quality, preferYoutube, skip = null, rejectedUrl = null, deadline = clockMs() + timeoutMs * 2).also { cache.put(key, it) }
        }
    }

    /**
     * Recuperación tras un HTTP 403 de [failed]: invalida su entrada y reintenta **con la siguiente
     * estrategia** de la cadena (la que falló se salta). Quien llama decide hacerlo una sola vez.
     */
    suspend fun resolveAfterFailure(
        videoId: String, quality: AudioQuality, failed: ResolvedStream?, song: Song? = null,
    ): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        return locks.withKey(key) {
            cache.get(key)?.takeIf { failed != null && it.url != failed.url && it.sameFormat(failed) } ?: run {
                cache.invalidate(key)
                val deadline = clockMs() + timeoutMs * 2
                val fresh = try {
                    runChain(videoId, quality, preferYoutube, skip = failed?.source, rejectedUrl = failed?.url,
                        song = song.takeIf { failed == null }, deadline = deadline, previous = failed)
                } catch (alternatives: StreamUnavailableException) {
                    // Un enlace firmado puede caducar aunque su proveedor siga disponible.
                    val original = strategies.firstOrNull { it.enabled && it.name == failed?.source } ?: throw alternatives
                    try {
                        runChain(videoId, quality, preferYoutube, skip = null, rejectedUrl = failed?.url, only = original, deadline = deadline, previous = failed)
                    } catch (renewal: StreamUnavailableException) {
                        throw StreamUnavailableException(videoId, alternatives.errors + renewal.errors)
                    }
                }
                fresh.also { cache.put(key, it) }
            }
        }
    }

    /**
     * Reintento tras un 403/410: resuelve saltándose la estrategia que falló (p. ej. InnerTube →
     * NewPipe). O(k) llamadas en el peor caso.
     */
    suspend fun resolveSkipping(
        videoId: String,
        quality: AudioQuality,
        skipped: String,
        timeoutMs: Long = this.timeoutMs,
    ): ResolvedStream {
        val preferYoutube = youtubeFirst()
        val key = cacheKey(videoId, quality, preferYoutube)
        return locks.withKey(key) {
            cache.invalidate(key)
            val deadline = clockMs() + timeoutMs * 2
            val fresh = try {
                runChain(videoId, quality, preferYoutube, skip = skipped, rejectedUrl = null, deadline = deadline)
            } catch (failure: StreamUnavailableException) {
                // En la instalación habitual NewPipe es la única estrategia habilitada.
                val original = strategies.firstOrNull { it.enabled && it.name == skipped } ?: throw failure
                runChain(videoId, quality, preferYoutube, skip = null, rejectedUrl = null, only = original, deadline = deadline)
            }
            fresh.also { cache.put(key, it) }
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

    /** Tras cambiar de red: YouTube firma cada enlace para la IP que lo pidió y los anteriores dan 403. O(c). */
    fun clear() {
        cache.clear()
        pending = null
    }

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

    @Suppress("CyclomaticComplexMethod") // Cadena de estrategias con renovación y Retry-After; dividirla oculta el orden.
    private suspend fun runChain(
        videoId: String, quality: AudioQuality, preferYoutube: Boolean, skip: String?, rejectedUrl: String?,
        song: Song? = null, only: StreamStrategy? = null, deadline: Long = clockMs() + timeoutMs * 2,
        useMetadata: Boolean = false, previous: ResolvedStream? = null,
    ): ResolvedStream {
        fun remaining(maxMs: Long) = (deadline - clockMs()).coerceIn(0, maxMs)

        val eligible = (only?.let(::listOf) ?: strategies).filter { it.enabled && it.name != skip }
        val ordered = if (preferYoutube) eligible.sortedBy { it.name == "extension" } else eligible
        val names = ordered.map { it.name }
        val unconfirmed = arrayOfNulls<ResolvedStream>(ordered.size)
        val progressive = Array(ordered.size) { emptyList<ResolvedStream>() }
        val errors = java.util.Collections.synchronizedList(mutableListOf<Throwable>())

        suspend fun audio(id: String, collectMuxed: Boolean): ResolvedStream? {
            val phaseTimeout = if (collectMuxed) timeoutMs else timeoutMs / 2
            val result = race(id, "audio", names, remaining(phaseTimeout)) { index ->
                val strategy = ordered[index]
                suspend fun pick(): ResolvedStream {
                    val candidates = playableCandidates(strategy, id, quality, preferYoutube, useMetadata, previous, rejectedUrl)
                    if (collectMuxed) progressive[index] = candidates.filter { it.mimeType.startsWith("video/") }
                    val audio = candidates.filter { it.mimeType.startsWith("audio/") }
                    return validated(audio, rejected = { errors += it }, ambiguous = {
                        if (unconfirmed[index] == null) unconfirmed[index] = it
                    })
                }
                try {
                    renewingOnRejection(id, strategy, ::pick)
                } catch (limit: StreamHttpException) {
                    progressive[index] = emptyList()
                    unconfirmed[index] = null
                    throw limit
                }
            }
            (result.exceptionOrNull() as? StreamUnavailableException)?.let { errors += it.errors }
            return result.getOrNull()
        }

        val selected = audio(videoId, collectMuxed = true) ?: run {
            matchingSongId(videoId, song, remaining(minOf(2_000, timeoutMs / 4)))?.let { audio(it, collectMuxed = false) }
                ?: unconfirmed.firstNotNullOfOrNull { it }
                ?: resolveMuxed(videoId, names, remaining(timeoutMs / 4), progressive, unconfirmed, errors)
        }
        if (selected == null) {
            PerfLog.record(videoId, "audio/sin_enlace/" + errors.map { it.javaClass.simpleName }.distinct().joinToString(","))
            throw StreamUnavailableException(videoId, errors.distinct())
        }
        PerfLog.record(videoId, "audio/ganó/${selected.source}")
        return selected
    }

    /** Si el servidor rechaza todos los enlaces de [strategy], los vuelve a pedir mientras ella lo admita. */
    private suspend fun <T> renewingOnRejection(id: String, strategy: StreamStrategy, pick: suspend () -> T): T {
        var attempt = 0
        while (true) {
            try {
                return pick()
            } catch (rejected: RejectedStreamProbe) {
                if (!strategy.renew(++attempt)) throw rejected
                PerfLog.record(id, "audio/${strategy.name}/renovada/$attempt")
            }
        }
    }

    private suspend fun resolveMuxed(
        videoId: String, names: List<String>, timeout: Long, progressive: Array<List<ResolvedStream>>,
        unconfirmed: Array<ResolvedStream?>, errors: MutableList<Throwable>,
    ): ResolvedStream? {
        if (progressive.all { it.isEmpty() }) return null
        val result = race(videoId, "audio/progresivo", names, timeout) { index ->
            validated(progressive[index], rejected = { errors += it }, ambiguous = {
                if (unconfirmed[index] == null) unconfirmed[index] = it
            })
        }
        (result.exceptionOrNull() as? StreamUnavailableException)?.let { errors += it.errors }
        return result.getOrNull() ?: unconfirmed.firstNotNullOfOrNull { it }
    }

    private suspend fun playableCandidates(
        strategy: StreamStrategy, id: String, quality: AudioQuality, preferYoutube: Boolean, useMetadata: Boolean,
        previous: ResolvedStream?, rejectedUrl: String?,
    ): List<ResolvedStream> {
        val available = if (useMetadata) {
            candidates(strategy, id, quality, cacheKey(id, quality, preferYoutube), warm = false)
        } else strategy.candidates(id, quality).getOrThrow()
        return available.filter {
            it.videoId == id && isPlayable(it, rejectedUrl) && (previous == null || it.sameFormat(previous))
        }
    }

    private fun ResolvedStream.sameFormat(previous: ResolvedStream) =
        videoId == previous.videoId && mimeType == previous.mimeType && itag == previous.itag

    private fun isPlayable(stream: ResolvedStream, rejectedUrl: String?): Boolean {
        val mime = audioDecoderMime(stream.mimeType) ?: return false
        return supportsDecoder(mime) && stream.url.isNotBlank() && stream.url != rejectedUrl && cache.usable(stream)
    }

    private suspend fun matchingSongId(videoId: String, song: Song?, timeout: Long): String? {
        if (song == null) return null
        return attempt(videoId, "audio/equivalente", PerfLog.event(videoId), timeout) {
            findCounterpart(song).orEmpty()
        }.getOrNull()?.takeIf { it.isNotBlank() && it != videoId }
    }

    private suspend fun validated(
        candidates: List<ResolvedStream>, rejected: (Throwable) -> Unit, ambiguous: (ResolvedStream) -> Unit,
    ): ResolvedStream {
        if (candidates.isEmpty()) throw StreamFormatException()
        var last: Exception = StreamFormatException()
        var forbidden = 0
        for (stream in candidates) {
            try {
                val event = PerfLog.event(stream.videoId)
                val start = clockMs()
                event?.once("sondeo_inicio")
                try {
                    servable(stream)
                } finally {
                    if (event != null) PerfLog.record(stream.videoId, "sondeo_fin/${stream.source}", event, clockMs() - start)
                }
                return stream
            } catch (error: StreamHttpException) {
                // No repetir el mismo 429 o 5xx para cada formato del proveedor.
                throw error
            } catch (error: InconclusiveStreamProbe) {
                ambiguous(stream.copy(contentLength = if (error.status == 416) null else stream.contentLength))
                last = error
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                last = error
            }
            rejected(last)
            recordRejection(stream, last)
            val error = last
            forbidden = if (error is RejectedStreamProbe && error.status == 403) forbidden + 1 else 0
            // Cuando YouTube firma una extracción solo para el primer fragmento, todos sus formatos dan 403:
            // tras dos seguidos se pide otra extracción en lugar de sondear el resto.
            if (forbidden == FORBIDDEN_PER_EXTRACTION) break
        }
        throw last
    }

    /** Un enlace marcado por YouTube como solo inicio se rechaza sin gastar un sondeo de red. */
    private suspend fun servable(stream: ResolvedStream) {
        if (StreamUrls.servesOnlyPrefix(stream.url)) throw RejectedStreamProbe(403)
        validate(stream)
    }

    private fun recordRejection(stream: ResolvedStream, error: Exception) {
        val reason = when (error) {
            is InconclusiveStreamProbe -> "rango_indeterminado/${error.status ?: "red"}"
            is RejectedStreamProbe -> "http/${error.status}"
            else -> error.javaClass.simpleName
        }
        val client = CLIENT_PARAM.find(stream.url)?.groupValues?.get(1) ?: "?"
        PerfLog.record(stream.videoId, "audio/${stream.source}/rechazado/$reason/c=$client")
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
            currentCoroutineContext().ensureActive()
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
        "audio/${providerKey()}/$preferYoutube/$videoId/${quality.name}"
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

    internal fun reusable(stream: ResolvedStream) = !stream.isExpired(now() + safetyMarginMs)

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

private const val FORBIDDEN_PER_EXTRACTION = 2

/** Cliente de YouTube que firmó un enlace de googlevideo (`c=`), solo para la traza. */
private val CLIENT_PARAM = Regex("""[?&]c=([A-Z_]+)""")

internal object StreamUrls {
    private val EXPIRE = Regex("""[?&/]expire[=/](\d{9,11})""")
    private const val DEFAULT_TTL_MS = 5 * 60 * 60_000L

    /**
     * Experimento de YouTube (dic-2026) cuyos enlaces responden 206 al primer fragmento y 403 a cualquier rango
     * posterior. Va en `fexp`, que no está firmado, pero quitarlo o cambiarlo no levanta la restricción: solo
     * sirve para reconocer la extracción y pedir otra. O(n) en la longitud de la URL.
     */
    fun servesOnlyPrefix(url: String): Boolean =
        FEXP.find(url)?.groupValues?.get(1)?.split(",", "%2C", "%2c")?.contains(PREFIX_ONLY_EXPERIMENT) == true

    private val FEXP = Regex("""[?&]fexp=([^&]*)""")
    private const val PREFIX_ONLY_EXPERIMENT = "52227522"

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

/** Orden de sondeo por calidad. O(f log f) para f formatos. */
internal fun List<AudioCandidate>.ranked(quality: AudioQuality): List<AudioCandidate> =
    sortedWith(
        compareBy<AudioCandidate> {
            when {
                it.rankingBitrate in 1..quality.maxBitrate -> 0
                it.rankingBitrate > 0 -> 1
                else -> 2
            }
        }.thenBy { if (it.rankingBitrate > quality.maxBitrate) it.rankingBitrate else -it.rankingBitrate }
            .thenByDescending { it.isOpus },
    )

/** Contenedores progresivos que extrae Media3 y MIME del decodificador de la pista de audio. */
internal fun audioDecoderMime(mimeType: String): String? {
    val container = mimeType.substringBefore(';').trim().lowercase()
    val codecs = mimeType.substringAfter("codecs=", "").trim().trim('"').lowercase()
    return when (container) {
        "audio/mp4", "audio/m4a", "video/mp4" -> mp4AudioDecoderMime(container, codecs)
        "audio/webm", "audio/ogg" -> when {
            "opus" in codecs || codecs.isEmpty() -> "audio/opus"
            "vorbis" in codecs -> "audio/vorbis"
            "flac" in codecs && container == "audio/ogg" -> "audio/flac"
            else -> null
        }
        "audio/mpeg", "audio/flac", "audio/opus", "audio/vorbis" -> container
        "audio/aac", "audio/aacp" -> "audio/mp4a-latm"
        "audio/wav", "audio/x-wav" -> "audio/raw"
        else -> null
    }
}

private fun mp4AudioDecoderMime(container: String, codecs: String): String? = when {
    "mp4a" in codecs || (codecs.isEmpty() && container != "video/mp4") -> "audio/mp4a-latm"
    "opus" in codecs -> "audio/opus"
    "flac" in codecs -> "audio/flac"
    "alac" in codecs -> "audio/alac"
    else -> null
}
