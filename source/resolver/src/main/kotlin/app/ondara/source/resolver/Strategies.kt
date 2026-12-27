package app.ondara.source.resolver

import app.ondara.core.domain.PerfLog
import app.ondara.core.model.AudioQuality
import app.ondara.core.model.MusicItem
import app.ondara.core.model.ResolvedStream
import app.ondara.core.network.array
import app.ondara.core.network.double
import app.ondara.core.network.get
import app.ondara.core.network.int
import app.ondara.core.network.long
import app.ondara.core.network.path
import app.ondara.core.network.string
import app.ondara.source.innertube.InnerTubeClient
import app.ondara.source.innertube.YouTubeClient
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import java.util.concurrent.PriorityBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.AccountTerminatedException
import org.schabi.newpipe.extractor.exceptions.AgeRestrictedContentException
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.GeographicRestrictionException
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.ParsingException
import org.schabi.newpipe.extractor.exceptions.UnsupportedContentInCountryException
import org.schabi.newpipe.extractor.exceptions.PrivateContentException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream

private inline fun <T> resultOf(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

/**
 * Motor de YouTube: NewPipeExtractor (descifra `signatureCipher` y el parámetro `n` ejecutando
 * el JS del reproductor con Rhino). Sus cachés estáticas se acceden en un hilo dedicado.
 */
class NewPipeStrategy(private val okHttp: OkHttpClient) : StreamStrategy, VideoStreamStrategy, VideoSearchStrategy {
    override val name = "newpipe"

    override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> =
        resultOf { candidates(videoId, quality).getOrThrow().first() }

    override suspend fun candidates(videoId: String, quality: AudioQuality): Result<List<ResolvedStream>> = resultOf {
        try {
            retryingFreshPlayer { extractServable(videoId, quality) }
        } catch (refused: ParsingException) {
            throw refused.asAccessFailure()
        }
    }

    /**
     * Cada extracción pide a YouTube una identidad de visitante nueva, y YouTube mete al azar parte de ellas
     * (un tercio en dic-2026) en un experimento cuyos enlaces solo sirven el inicio y dan 403 al resto. Se reconoce
     * en la propia URL ([StreamUrls.servesOnlyPrefix]), así que se repite la extracción sin sondear la red ni
     * recargar el JS del reproductor. Si todas salen marcadas se devuelve la última: el resolutor la rechaza sin
     * sondearla y pasa a la renovación de la estrategia.
     * O(e) extracciones, e ≤ [MAX_EXTRACTIONS].
     */
    private suspend fun extractServable(videoId: String, quality: AudioQuality): List<ResolvedStream> {
        var streams = emptyList<ResolvedStream>()
        for (attempt in 1..MAX_EXTRACTIONS) {
            streams = extractAudioPatiently(videoId, quality)
            if (streams.none { StreamUrls.servesOnlyPrefix(it.url) }) return streams
            PerfLog.record(videoId, "audio/$name/solo_inicio/$attempt")
        }
        return streams
    }

    /**
     * YouTube responde a veces «Confirma que no eres un bot» o un «no disponible» genérico a una identidad de
     * visitante concreta, sobre todo en datos móviles (IP compartida por muchos usuarios). Cada extracción usa una
     * identidad nueva, así que se repite con una espera breve. Los rechazos propios de la canción (edad, región,
     * privada, de pago) no se repiten. O(r) extracciones, r ≤ [MAX_REFUSALS] + 1.
     */
    private suspend fun extractAudioPatiently(videoId: String, quality: AudioQuality): List<ResolvedStream> {
        var refusals = 0
        while (true) {
            try {
                return extractAudio(videoId, quality)
            } catch (refused: ParsingException) {
                if (!refused.isTemporaryRefusal() || ++refusals > MAX_REFUSALS) throw refused
                PerfLog.record(videoId, "audio/$name/rechazo_temporal/$refusals")
                delay(REFUSAL_BACKOFF_MS * refusals)
            }
        }
    }

    /**
     * NewPipe memoriza en campos estáticos el JS del reproductor y sus funciones de firma, también cuando su
     * análisis falla: hasta reiniciar la app, todas las canciones fallaban. Ante un error que no sea del propio
     * contenido (privado, edad, región) se vacían esas cachés y se reintenta una vez.
     */
    private suspend fun <T> retryingFreshPlayer(load: suspend () -> T): T = try {
        load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: ContentNotAvailableException) {
        throw e
    } catch (e: Exception) {
        // Ante limitación, DNS, timeout o el aviso antibot no se invalida el JS ni se repite la petición inmediatamente.
        if (e.isTemporaryRefusal() || generateSequence<Throwable>(e) { it.cause }.any { it is java.io.IOException }) throw e
        refresh()
        load()
    }

    /**
     * YouTube rota la versión de su reproductor y NewPipe reutiliza las funciones de firma de la primera que
     * descargó: con otra versión, los enlaces salen mal firmados y responden 403. Se vacían para descargar la actual.
     */
    override suspend fun refresh(): Boolean {
        extract(urgent = true) { YoutubeJavaScriptPlayerManager.clearAllCaches() }
        return true
    }

    private suspend fun extractAudio(videoId: String, quality: AudioQuality): List<ResolvedStream> =
        extract(urgent = true) {
            ensureInit()
            val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
            extractor.fetchPage()
            val audio = extractor.audioStreams.filter { it.isUrl }.map { it.toCandidate() }.ranked(quality)
            val muxed = extractor.videoStreams.filter { it.isUrl && !it.isVideoOnly && it.format?.mimeType == "video/mp4" }
                .sortedBy { it.bitrate }
                .map { AudioCandidate(it.content, "video/mp4; codecs=\"mp4a.40.2\"", it.bitrate, null, null) }
            (audio + muxed).map { it.toResolved(videoId, name) }
        }

    /**
     * Pistas de vídeo de [videoId]. NewPipe no expone `musicVideoType`, así que la "art track" se decide
     * con la heurística de [VideoSelection.isArtTrack] (canal "- Topic" / "Provided to YouTube by").
     * Una extracción de red; la selección es O(f) con f formatos.
     */
    override suspend fun resolveVideo(videoId: String): Result<ResolvedVideo> = resultOf {
        extract {
            ensureInit()
            val extractor = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
            extractor.fetchPage()
            val audio = extractor.audioStreams.filter { it.isUrl }.map { it.toCandidate() }.pick(AudioQuality.HIGH)
            VideoSelection.build(
                videoId = videoId,
                source = name,
                videoOnly = extractor.videoOnlyStreams.filter { it.isUrl }.map { it.toCandidate(hasAudio = false) },
                muxed = extractor.videoStreams.filter { it.isUrl && !it.isVideoOnly }.map { it.toCandidate(hasAudio = true) },
                audioUrl = audio?.url,
                isArtTrack = VideoSelection.isArtTrack(
                    musicVideoType = null,
                    author = runCatching { extractor.uploaderName }.getOrNull(),
                    description = runCatching { extractor.description.content }.getOrNull(),
                ),
                durationSec = runCatching { extractor.length.toInt() }.getOrDefault(0),
                author = runCatching { extractor.uploaderName }.getOrNull(),
            )
        }
    }

    /** Búsqueda de vídeos en YouTube Music (filtro `music_videos`). Una llamada de red, O(r) con r resultados. */
    override suspend fun searchVideos(query: String): Result<List<VideoSearchHit>> = resultOf {
        extract {
            ensureInit()
            val extractor = ServiceList.YouTube.getSearchExtractor(query, listOf(YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS), "")
            extractor.fetchPage()
            extractor.initialPage.items.filterIsInstance<StreamInfoItem>().mapNotNull { item ->
                val id = VIDEO_ID.find(item.url.orEmpty())?.groupValues?.get(1) ?: return@mapNotNull null
                VideoSearchHit(id, item.name.orEmpty(), item.uploaderName.orEmpty(), item.duration.toInt().coerceAtLeast(0))
            }
        }
    }

    private fun AudioStream.toCandidate() = AudioCandidate(
        url = content,
        mimeType = (format?.mimeType ?: "audio/mp4") + (codec?.takeIf { it.isNotBlank() }?.let { "; codecs=\"$it\"" } ?: ""),
        bitrate = bitrate.coerceAtLeast(0),
        contentLength = itagItem?.contentLength?.takeIf { it > 0 },
        loudnessDb = null,
        itag = itag.takeIf { it > 0 },
        averageBitrate = averageBitrate.takeIf { it > 0 }?.times(1000),
    )

    private fun VideoStream.toCandidate(hasAudio: Boolean) = VideoCandidate(
        url = content,
        mimeType = (format?.mimeType ?: "video/mp4") + (codec?.takeIf { it.isNotBlank() }?.let { "; codecs=\"$it\"" } ?: ""),
        width = width.coerceAtLeast(0),
        height = if (height > 0) height else VideoSelection.heightOf(resolution),
        bitrate = bitrate.coerceAtLeast(0),
        hasAudio = hasAudio,
    )

    /**
     * v0.27.1 guarda el JS, el timestamp y las funciones de firma y n en campos estáticos.
     * El timestamp carga iframe_api y base.js; el id solo se usa si falla iframe_api.
     */
    suspend fun warmUp(): Result<Unit> = resultOf {
        extract(urgent = true) {
            ensureInit()
            try {
                YoutubeJavaScriptPlayerManager.getSignatureTimestamp("5NV6Rdv1a3I")
            } catch (error: Exception) {
                // El extractor también memoriza errores de parseo. Permitir un intento real posterior.
                YoutubeJavaScriptPlayerManager.clearAllCaches()
                throw error
            }
        }
    }

    /**
     * Serializa el acceso al HashMap estático del extractor. Cancelar abandona Rhino y cierra la red.
     * [urgent]: el audio adelanta en la cola al vídeo del Canvas y a las búsquedas, que antes podían
     * ocupar el único hilo hasta agotar el plazo del audio y dejar solo enlaces que YouTube rechaza.
     */
    private suspend fun <T> extract(urgent: Boolean = false, block: () -> T): T = suspendCancellableCoroutine { continuation ->
        val call = AtomicReference<Call?>()
        val task = FutureTask {
            beforeRequest.set { request ->
                call.set(request)
                if (!continuation.isActive) throw CancellationException()
            }
            try {
                continuation.resumeWith(runCatching(block))
            } finally {
                beforeRequest.remove()
            }
        }
        continuation.invokeOnCancellation {
            task.cancel(true)
            call.get()?.cancel()
        }
        worker.execute(PrioritizedTask(task, urgent, sequence.incrementAndGet()))
    }

    private fun ensureInit() {
        if (initialized) return
        synchronized(NewPipeStrategy::class.java) {
            if (!initialized) {
                NewPipe.init(OkHttpDownloader(okHttp))
                initialized = true
            }
        }
    }

    private class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: Request): Response {
            val body = request.dataToSend()?.toRequestBody()
            val builder = okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(), body)
                .header("User-Agent", YouTubeClient.WEB_REMIX.userAgent)
            request.headers().forEach { (name, values) ->
                builder.removeHeader(name)
                values.forEach { builder.addHeader(name, it) }
            }
            val call = client.newCall(builder.build())
            beforeRequest.get()?.invoke(call)
            call.execute().use { response ->
                if (response.code == 429 || response.code in 500..599) {
                    throw StreamHttpException(response.code, response.header("Retry-After"))
                }
                return Response(
                    response.code, response.message, response.headers.toMultimap(),
                    response.body.string(), response.request.url.toString(),
                )
            }
        }
    }

    /** Orden de la cola: urgentes primero y, dentro de cada prioridad, por llegada. O(log n) por tarea. */
    private class PrioritizedTask(
        private val task: Runnable, private val urgent: Boolean, private val order: Long,
    ) : Runnable by task, Comparable<PrioritizedTask> {
        override fun compareTo(other: PrioritizedTask): Int =
            compareValuesBy(this, other, { !it.urgent }, { it.order })
    }

    private companion object {
        /** Con un tercio de extracciones marcadas, seis seguidas salen marcadas una vez de cada 700. */
        const val MAX_EXTRACTIONS = 6
        const val MAX_REFUSALS = 2
        const val REFUSAL_BACKOFF_MS = 600L
        val sequence = AtomicLong()
        val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, PriorityBlockingQueue<Runnable>()) { task ->
            Thread(task, "Ondara-NewPipe").apply { isDaemon = true }
        }
        val beforeRequest = ThreadLocal<(Call) -> Unit>()

        @Volatile var initialized = false
        val VIDEO_ID = Regex("""(?:[?&]v=|youtu\.be/)([\w-]{11})""")
    }
}

/**
 * Endpoint `player` de InnerTube para una o más identidades móviles.
 * Estos clientes devuelven URLs directas (sin cifrado de firma) y además la loudness de la pista.
 * O(c) peticiones en el peor caso con c clientes.
 */
class InnerTubeClientStrategy(
    private val client: InnerTubeClient,
    private val rotation: List<YouTubeClient> = YouTubeClient.PLAYER_ROTATION,
    override val name: String = "innertube",
) : StreamStrategy, VideoStreamStrategy, VideoSearchStrategy {

    /** Una petición al filtro de vídeos musicales; O(r) sobre los resultados. */
    override suspend fun searchVideos(query: String): Result<List<VideoSearchHit>> = resultOf {
        client.searchMusicVideos(query).items.filterIsInstance<MusicItem.SongItem>().map { (song) ->
            VideoSearchHit(song.id, song.title, song.artistLine, song.durationSec)
        }
    }

    /** Igual que [resolve] pero para las pistas de vídeo: O(c) peticiones en el peor caso con c clientes. */
    override suspend fun resolveVideo(videoId: String): Result<ResolvedVideo> {
        var last: Throwable = IllegalStateException("sin clientes")
        for (identity in rotation) {
            val attempt = resultOf { parseVideo(videoId, client.player(videoId, identity), identity.name) }
            attempt.onSuccess { return attempt }.onFailure { last = it }
        }
        return Result.failure(last)
    }

    /**
     * Extrae de la respuesta de `player` las pistas de solo vídeo (`adaptiveFormats`), las progresivas
     * (`formats`) y si es art track (`videoDetails.musicVideoType`). O(f) con f formatos.
     */
    internal fun parseVideo(videoId: String, json: JsonObject, clientName: String): ResolvedVideo {
        val status = json.path("playabilityStatus", "status").string
        check(status == "OK") { "$clientName: ${json.path("playabilityStatus", "reason").string ?: status}" }
        val details = json["videoDetails"]
        check(details["videoId"].string.let { it == null || it == videoId }) { "$clientName devolvió otro vídeo" }
        val adaptive = json.path("streamingData", "adaptiveFormats").array
        val audio = adaptive.mapNotNull { it.toAudioCandidate() }.pick(AudioQuality.HIGH)
        return VideoSelection.build(
            videoId = videoId,
            source = name,
            videoOnly = adaptive.mapNotNull { it.toVideoCandidate(hasAudio = false) },
            muxed = json.path("streamingData", "formats").array.mapNotNull { it.toVideoCandidate(hasAudio = true) },
            audioUrl = audio?.url,
            isArtTrack = VideoSelection.isArtTrack(details["musicVideoType"].string, details["author"].string, details["shortDescription"].string),
            durationSec = details["lengthSeconds"].string?.toIntOrNull() ?: details["lengthSeconds"].int ?: 0,
            author = details["author"].string,
        )
    }

    private fun JsonElement.toVideoCandidate(hasAudio: Boolean): VideoCandidate? {
        val mime = this["mimeType"].string?.takeIf { it.startsWith("video/") } ?: return null
        return VideoCandidate(
            url = this["url"].string ?: return null,
            mimeType = mime,
            width = this["width"].int ?: 0,
            height = this["height"].int ?: VideoSelection.heightOf(this["qualityLabel"].string),
            bitrate = this["averageBitrate"].int ?: this["bitrate"].int ?: 0,
            hasAudio = hasAudio,
        )
    }

    override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> =
        resultOf { candidates(videoId, quality).getOrThrow().first() }

    override suspend fun candidates(videoId: String, quality: AudioQuality): Result<List<ResolvedStream>> {
        var last: Throwable = StreamFormatException()
        for (identity in rotation) {
            val attempt = resultOf {
                parseCandidates(videoId, client.player(videoId, identity), quality, identity.name).map { stream ->
                    stream.copy(headers = mapOf(
                        "User-Agent" to identity.userAgent,
                        "Origin" to identity.host,
                        "Referer" to "${identity.host}/",
                    ))
                }
            }
            attempt.onSuccess { return attempt }.onFailure { last = it }
        }
        return Result.failure(last)
    }

    internal fun parse(videoId: String, json: JsonObject, quality: AudioQuality, clientName: String): ResolvedStream =
        parseCandidates(videoId, json, quality, clientName).first()

    internal fun parseCandidates(videoId: String, json: JsonObject, quality: AudioQuality, clientName: String): List<ResolvedStream> {
        val status = json.path("playabilityStatus", "status").string
        if (status != "OK") {
            val reason = json.path("playabilityStatus", "reason").string.orEmpty().lowercase()
            val problem = when {
                status == "AGE_CHECK_REQUIRED" || status == "AGE_VERIFICATION_REQUIRED" || listOf("age", "edad").any(reason::contains) ->
                    StreamAccessException.Kind.AGE
                listOf("country", "region", "país", "región").any(reason::contains) -> StreamAccessException.Kind.REGION
                status in setOf("UNPLAYABLE", "LOGIN_REQUIRED", "ERROR") -> StreamAccessException.Kind.UNAVAILABLE
                else -> StreamAccessException.Kind.TEMPORARY
            }
            throw StreamAccessException(problem)
        }
        check(json.path("videoDetails", "videoId").string.let { it == null || it == videoId }) { "$clientName devolvió otro vídeo" }
        val loudness = json.path("playerConfig", "audioConfig", "loudnessDb").double?.toFloat()
        val audio = json.path("streamingData", "adaptiveFormats").array.mapNotNull { it.toAudioCandidate(loudness) }.ranked(quality)
        val muxed = json.path("streamingData", "formats").array.mapNotNull {
            it.toAudioCandidate(loudness, muxed = true)
        }.sortedBy { it.bitrate }
        if (audio.isEmpty() && muxed.isEmpty()) throw StreamFormatException()
        return (audio + muxed).map { it.toResolved(videoId, name) }
    }

    private fun JsonElement.toAudioCandidate(loudness: Float? = null, muxed: Boolean = false): AudioCandidate? {
        val mime = this["mimeType"].string ?: return null
        if (muxed) {
            if (!mime.startsWith("video/mp4") || audioDecoderMime(mime) == null) return null
        } else if (!mime.startsWith("audio/")) return null
        return AudioCandidate(
            url = this["url"].string ?: return null,
            mimeType = mime,
            bitrate = this["bitrate"].int ?: 0,
            contentLength = this["contentLength"].long,
            loudnessDb = this["loudnessDb"].double?.toFloat() ?: loudness,
            itag = this["itag"].int,
            averageBitrate = this["averageBitrate"].int,
        )
    }
}

/**
 * Opcional: servidor externo configurado por el usuario (p. ej. audio a mayor bitrate).
 *
 * Contrato: `GET {endpoint}/stream?videoId=…&quality=LOW|HIGH|NORMAL|ALTA` →
 * `{"url": "...", "mimeType": "audio/flac", "bitrate": 900000, "expiresAt": 1730000000000, "loudnessDb": -1.2}`.
 * Sin endpoint configurado la estrategia queda deshabilitada.
 */
class ExtensionStrategy(private val http: HttpClient, private val endpoint: () -> String) : StreamStrategy {
    override val name = "extension"
    override val enabled: Boolean get() = endpoint().isNotBlank()

    override suspend fun resolve(videoId: String, quality: AudioQuality): Result<ResolvedStream> = resultOf {
        val base = endpoint().trim().trimEnd('/')
        check(base.startsWith("https://") || base.startsWith("http://")) { "extensión no configurada" }
        val json: JsonObject = try {
            http.get("$base/stream") {
                parameter("videoId", videoId)
                parameter("quality", quality.name)
            }.body()
        } catch (error: ResponseException) {
            val code = error.response.status.value
            if (code == 429 || code in 500..599) throw StreamHttpException(code, error.response.headers["Retry-After"])
            throw error
        }
        val url = json["url"].string ?: error("la extensión no devolvió url")
        ResolvedStream(
            videoId = videoId,
            url = url,
            mimeType = json["mimeType"].string ?: "audio/mpeg",
            bitrate = json["bitrate"].int ?: 0,
            expiresAtMs = json["expiresAt"].long ?: StreamUrls.expiresAtMs(url),
            loudnessDb = json["loudnessDb"].double?.toFloat(),
            contentLength = json["contentLength"].long,
            source = name,
        )
    }
}

internal fun AudioCandidate.toResolved(videoId: String, source: String) = ResolvedStream(
    videoId = videoId,
    url = url,
    mimeType = mimeType,
    bitrate = averageBitrate?.takeIf { it > 0 } ?: bitrate.takeIf { it > 0 } ?: rankingBitrate,
    expiresAtMs = StreamUrls.expiresAtMs(url),
    loudnessDb = loudnessDb,
    contentLength = contentLength,
    source = source,
    itag = itag,
)

/** Solo el aviso antibot o el «no disponible» genérico, que YouTube da a una identidad y no a la canción. O(1). */
internal fun Throwable.isTemporaryRefusal(): Boolean =
    this is SignInConfirmNotBotException || this.javaClass == ContentNotAvailableException::class.java

/**
 * Traduce el rechazo de NewPipe a [StreamAccessException] para que el reproductor distinga lo definitivo (edad,
 * región, privada, de pago) de lo pasajero. Un «no disponible» genérico queda como pasajero: YouTube lo usa también
 * para identidades que limita. O(1).
 */
internal fun ParsingException.asAccessFailure(): Exception {
    val kind = when {
        this is AgeRestrictedContentException -> StreamAccessException.Kind.AGE
        this is GeographicRestrictionException || this is UnsupportedContentInCountryException -> StreamAccessException.Kind.REGION
        this is PrivateContentException || this is PaidContentException || this is YoutubeMusicPremiumContentException ||
            this is AccountTerminatedException -> StreamAccessException.Kind.UNAVAILABLE
        isTemporaryRefusal() -> StreamAccessException.Kind.TEMPORARY
        // Un fallo de análisis (JS, firma) no es un rechazo de YouTube: se conserva tal cual.
        else -> return this
    }
    return StreamAccessException(kind, this)
}
