// Adaptado de Echo Music (https://github.com/EchoMusicApp/Echo-Music), GPL-3.0.
package app.ondara.playback

import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PerfLog
import app.ondara.core.model.Canvas
import app.ondara.core.model.CanvasSource
import app.ondara.core.model.Song
import app.ondara.source.canvas.*
import app.ondara.source.resolver.ResolvedVideo
import app.ondara.source.resolver.StreamResolver
import app.ondara.source.resolver.VideoSearchHit
import java.text.Normalizer
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/** Respaldo independiente del audio; busca el vídeo oficial mientras comprueba el ID de la canción. */
class YouTubeCanvasProvider(
    private val resolver: StreamResolver,
    private val lyrics: LyricsRepository,
    /** Altura máxima del clip (0 = sin tope); en el modo ligero 540/720p. */
    private val maxHeight: () -> Int = { 0 },
    private val allowed: () -> Boolean,
) : CanvasProvider {
    // Búsqueda + NewPipe (JS + Rhino): en un móvil puede pasar de 6 s. No bloquea nada: el canvas entra al llegar.
    override val timeoutMs = 20_000L

    /** O(r log r) candidatos; O(n) líneas de letra local. Ambas rutas de vídeo arrancan juntas. */
    override suspend fun resolve(song: Song): CanvasResult? {
        if (!allowed()) return null
        val event = PerfLog.event(song.id)
        val start = PerfLog.now()
        val video = findMusicVideo(resolver, song)
        PerfLog.record(song.id, "resolucion_video", event, PerfLog.now() - start)
        video ?: return null
        val stream = video.streamFor(maxHeight()) ?: return null
        val words = withTimeoutOrNull(300) { canvasAttempt { lyrics.cachedLyrics(song.id) } }
        val clip = canvasClip(video.durationSec * 1000L, words)
        return CanvasResult(
            Canvas(song.id, stream.url, CanvasSource.YOUTUBE_CLIP, clip.first, clip.second, stream.width, stream.height),
            song.artistLine, video.expiresAtMs,
        )
    }
}

/** Vídeo musical de [song] (el propio id o el oficial encontrado por búsqueda). Lo reutiliza el modo vídeo. */
internal suspend fun findMusicVideo(resolver: StreamResolver, song: Song): ResolvedVideo? = coroutineScope {
    val direct = async { resolveCandidate(resolver, song, song.id) }
    val official = async {
        resolver.searchVideos("${song.title} ${song.artistLine}")
            .filter { it.videoId != song.id && canvasArtistMatches(song, it.author) }
            .map { it to VideoSearchScore.score(song, it) }.filter { it.second > 0 }.sortedByDescending { it.second }
            .distinctBy { it.first.videoId }.firstNotNullOfOrNull { resolveCandidate(resolver, song, it.first.videoId) }
    }
    try {
        select {
            official.onAwait { it ?: direct.await() }
            direct.onAwait { it ?: official.await() }
        }
    } finally {
        direct.cancel()
        official.cancel()
    }
}

private suspend fun resolveCandidate(resolver: StreamResolver, song: Song, id: String): ResolvedVideo? = resolver.resolveVideo(id, song.id)?.takeIf { video ->
    video.hasVideo && !video.isArtTrack && video.durationSec > 0 &&
        (video.author?.let { canvasArtistMatches(song, it) } ?: (id != song.id))
}

object VideoSearchScore {
    private val marks = Regex("\\p{Mn}+")
    private val separators = Regex("[^\\p{L}\\p{N}]+")
    private val decoration = setOf("official", "oficial", "video", "music", "hd", "4k")

    private fun words(text: String): Set<String> = separators.split(
        marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase(),
    ).filter { it.isNotBlank() && it !in decoration }.toSet()

    /**
     * Cobertura del título (mínimo 80 %) y penalización por palabras ajenas y duración.
     * Rechaza duraciones desconocidas o diferencias >8 s. Las palabras del artista pueden aparecer
     * en el título del vídeo. O(n+m) tiempo y espacio con n/m caracteres de canción/candidato.
     */
    fun score(song: Song, hit: VideoSearchHit): Double {
        val delta = abs(song.durationSec.toLong() - hit.durationSec)
        if (song.durationSec <= 0 || hit.durationSec <= 0 || delta > 8) return 0.0
        val title = words(song.title)
        val candidate = words(hit.title)
        if (title.isEmpty()) return 0.0
        val coverage = title.count { it in candidate }.toDouble() / title.size
        if (coverage < 0.8) return 0.0
        val allowed = title + words(song.artistLine)
        val precision = candidate.count { it in allowed }.toDouble() / candidate.size.coerceAtLeast(1)
        if (precision < 0.6) return 0.0
        return coverage * 0.6 + precision * 0.25 + (1 - delta / 8.0) * 0.15
    }
}
