package app.ondara.core.domain

import app.ondara.core.domain.taste.Candidate
import app.ondara.core.domain.taste.CandidateOrigin
import app.ondara.core.domain.taste.ListeningContext
import app.ondara.core.domain.taste.RankingWeights
import app.ondara.core.domain.taste.RecommendationRanker
import app.ondara.core.domain.taste.TasteRepository
import app.ondara.core.model.Song
import javax.inject.Inject
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/**
 * "Ondara Flow": cola automática con relacionadas del endpoint `next`, sin repetir lo reciente.
 *
 * Bloquea lo que ya está en cola ([exclude]), las últimas canciones del historial y otras versiones
 * de la misma canción (vídeo, letra, en vivo con el mismo título y artista). Si la radio se queda corta
 * prueba hasta dos semillas más y después lo más escuchado, barajado. Solo si no queda nada vuelve
 * a canciones del historial, empezando por las escuchadas hace más tiempo.
 *
 * Complejidad: O(n + l) tiempo y espacio, con n candidatas y l caracteres de sus títulos.
 */
class BuildFlowQueueUseCase @Inject constructor(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val taste: TasteRepository? = null,
) {
    internal var random: Random = Random.Default

    suspend operator fun invoke(seed: Song?, exclude: Collection<String>, limit: Int = 25): List<Song> {
        if (limit <= 0) return emptyList()
        val base = seed ?: library.mostPlayed(1).firstOrNull() ?: return emptyList()
        if (base.isLocal) return emptyList()
        val recent = safely { library.history(RECENT_WINDOW).first() }
        val picker = FlowPicker(base, exclude, limit).apply { block(recent) }
        val requested = HashSet<String>()
        var next: Song? = base
        while (next != null && requested.size < MAX_RADIOS && requested.add(next.id)) {
            val seedId = next.id
            val related = safely { catalog.radio(seedId) }
            picker.append(related)
            next = if (picker.enough) null else picker.nextSeed(related, requested)
        }
        if (!picker.enough) picker.append(library.mostPlayed(limit * 2).shuffled(random))
        if (picker.out.isEmpty()) {
            // Solo en una cola vacía se relaja el bloqueo, empezando por lo más antiguo.
            picker.block(recent.take(PROTECTED_WINDOW))
            picker.append(recent.drop(PROTECTED_WINDOW).asReversed())
        }
        return personalize(base, picker.out)
    }

    /**
     * v9: reordena las candidatas con el perfil musical. Pesos de Flow ≈ 60 % sesión (relacionadas + contexto),
     * 25 % perfil (artistas, recientes, biblioteca) y 15 % descubrimiento. Quita «No me interesa» y canciones
     * saltadas a menudo, y evita ráfagas del mismo artista (MMR). Sin perfil o si falla, conserva el orden. O(k·n).
     */
    private suspend fun personalize(seed: Song, songs: List<Song>): List<Song> {
        if (songs.size < 2) return songs
        val profile = try {
            taste?.profile() ?: return songs
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return songs
        }
        if (profile.isEmpty) return songs
        val seedArtist = seed.artists.firstOrNull()?.name?.let(::artistKey)
        val context = ListeningContext(sessionArtists = setOfNotNull(seedArtist))
        val candidates = songs.mapIndexed { i, song -> Candidate(song, CandidateOrigin.SESSION, i, seed.artists.firstOrNull()?.name) }
        val ranked = RecommendationRanker.rank(candidates, profile.copy(recentSongIds = emptySet()), songs.size, context = context, weights = FLOW_WEIGHTS)
        return ranked.map { it.song }.ifEmpty { songs }
    }

    /** Ejecuta una lectura que puede fallar sin red; la cancelación se propaga. */
    private suspend fun safely(block: suspend () -> List<Song>): List<Song> = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyList()
    }

    /** Acumula candidatas sin repetir id ni versión. Cada operación es O(1) por canción salvo su firma O(l). */
    private class FlowPicker(private val base: Song, private val exclude: Collection<String>, private val limit: Int) {
        private val ids = HashSet<String>()
        private val keys = HashSet<String>()
        val out = ArrayList<Song>(limit)
        val enough get() = out.size >= limit / 2

        fun block(history: List<Song>) {
            ids.clear()
            keys.clear()
            ids.addAll(exclude)
            remember(base)
            history.forEach(::remember)
            out.forEach(::remember)
        }

        fun append(candidates: List<Song>) {
            for (song in candidates) {
                if (out.size >= limit) break
                if (song.isLocal || song.id in ids) continue
                val key = song.identityKey()
                if (key != null && !keys.add(key)) continue
                ids.add(song.id)
                out += song
            }
        }

        fun nextSeed(related: List<Song>, requested: Set<String>): Song? =
            out.lastOrNull { it.id !in requested } ?: related.firstOrNull { !it.isLocal && it.id !in requested }

        private fun remember(song: Song) {
            ids.add(song.id)
            song.identityKey()?.let(keys::add)
        }
    }

    private companion object {
        val FLOW_WEIGHTS = RankingWeights(
            artist = 0.12f, related = 0.45f, recent = 0.08f, genre = 0.05f, library = 0.05f, context = 0.15f, discovery = 0.10f, novelty = 0f,
        )
        const val RECENT_WINDOW = 150
        const val PROTECTED_WINDOW = 30
        const val MAX_RADIOS = 3
    }
}

/** Parser mínimo de CSV (RFC 4180: comillas dobles, comas y saltos de línea dentro de campos). */
object CsvParser {
    /** Complejidad: O(n) tiempo y espacio sobre la longitud del texto. */
    fun parse(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row += field.toString(); field.setLength(0) }
                !quoted && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && text.getOrNull(i + 1) == '\n') i++
                    row += field.toString(); field.setLength(0)
                    if (row.any { it.isNotBlank() }) rows += row
                    row = ArrayList()
                }
                else -> field.append(c)
            }
            i++
        }
        row += field.toString()
        if (row.any { it.isNotBlank() }) rows += row
        return rows
    }

    data class Track(val title: String, val artist: String)

    /**
     * Extrae (título, artista) de un CSV. Reconoce las cabeceras de Exportify / Spotify
     * ("Track Name", "Artist Name(s)") y variantes en español; sin cabecera asume `título,artista`.
     */
    fun tracks(text: String): List<Track> {
        val rows = parse(text.removePrefix("﻿"))
        if (rows.isEmpty()) return emptyList()
        val header = rows.first().map { it.trim().lowercase() }
        val titleCol = header.indexOfFirst { it in TITLE_HEADERS }
        val artistCol = header.indexOfFirst { it in ARTIST_HEADERS }
        val hasHeader = titleCol >= 0
        val t = if (hasHeader) titleCol else 0
        val a = if (hasHeader) artistCol else 1
        return rows.drop(if (hasHeader) 1 else 0).mapNotNull { r ->
            val title = r.getOrNull(t)?.trim().orEmpty()
            if (title.isEmpty()) null else Track(title, r.getOrNull(a)?.trim().orEmpty().substringBefore(';'))
        }
    }

    private val TITLE_HEADERS = setOf("track name", "title", "name", "track", "song", "título", "titulo", "canción", "cancion")
    private val ARTIST_HEADERS = setOf("artist name(s)", "artist name", "artist", "artists", "artista", "artistas")
}
