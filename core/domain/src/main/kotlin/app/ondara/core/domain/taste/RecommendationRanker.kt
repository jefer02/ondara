package app.ondara.core.domain.taste

import app.ondara.core.domain.artistKey
import app.ondara.core.domain.identityKey
import app.ondara.core.domain.songKey
import app.ondara.core.model.PersonalizationSettings
import app.ondara.core.model.RecommendationReason
import app.ondara.core.model.RecommendedSong
import app.ondara.core.model.Song
import app.ondara.core.model.TasteProfile

/** Por qué una canción llegó a la lista de candidatas. */
enum class CandidateOrigin {
    /** Radio o relacionadas de la canción que suena o de la sesión. */
    SESSION,

    /** Relacionadas de una semilla del perfil (artistas o canciones favoritas). */
    PROFILE,

    /** Novedades de artistas del perfil. */
    NEW_RELEASE,

    /** Catálogo general o tendencias: aporta descubrimiento. */
    DISCOVERY,
}

/**
 * Candidata a recomendación. [position] es su puesto dentro de la fuente (0 = más relacionada).
 */
data class Candidate(val song: Song, val origin: CandidateOrigin, val position: Int = 0, val seedArtist: String? = null)

/**
 * Pesos de las señales; se renormalizan con las que realmente tienen datos. Los valores iniciales siguen la
 * propuesta de v9 y son configurables para pruebas.
 */
data class RankingWeights(
    val artist: Float = 0.25f,
    val related: Float = 0.20f,
    val recent: Float = 0.15f,
    val genre: Float = 0.10f,
    val library: Float = 0.10f,
    val context: Float = 0.10f,
    val discovery: Float = 0.05f,
    val novelty: Float = 0.05f,
)

/** Contexto de la sesión: artistas que han sonado en los últimos minutos (claves normalizadas). */
data class ListeningContext(val sessionArtists: Set<String> = emptySet(), val sessionGenres: Set<String> = emptySet())

/**
 * Clasificación híbrida + diversificación MMR.
 *
 * 1. Filtra: canciones locales, rechazadas, ya en [exclude], escuchadas hace muy poco y versiones repetidas
 *    (identidad de título y artista: la misma canción en vídeo, letra o en vivo solo entra una vez).
 * 2. Puntúa cada candidata con la suma ponderada de señales disponibles (pesos renormalizados).
 * 3. Penaliza artistas con «menos de este artista» y canciones saltadas a menudo.
 * 4. Selecciona con Maximal Marginal Relevance: `λ·puntuación − (1−λ)·similitud`, donde la similitud es
 *    1 con el mismo artista y decae con la distancia en la lista, lo que evita ráfagas del mismo artista.
 *
 * Complejidad: O(n) puntuar + O(k·n) seleccionar, con n candidatas y k resultados (k ≤ 50 en la práctica).
 * La deduplicación solo se aplica a recomendaciones: nunca toca playlists del usuario.
 */
object RecommendationRanker {
    private const val SAME_ARTIST_RUN = 2
    private const val LESS_ARTIST_FACTOR = 0.2f
    private const val SKIP_FACTOR = 0.2f
    private const val POSITION_DECAY = 0.04f

    data class Scored(val candidate: Candidate, val score: Float, val reason: RecommendationReason, val reasonArtist: String?)

    fun rank(
        candidates: List<Candidate>,
        profile: TasteProfile,
        limit: Int,
        exclude: Collection<String> = emptyList(),
        context: ListeningContext = ListeningContext(),
        settings: PersonalizationSettings = PersonalizationSettings(),
        weights: RankingWeights = RankingWeights(),
        genresByArtist: Map<String, List<String>> = emptyMap(),
    ): List<RecommendedSong> = select(score(candidates, profile, exclude, context, settings, weights, genresByArtist), limit, settings)
        .map { RecommendedSong(it.candidate.song, it.reason, it.reasonArtist) }

    /** Puntúa y filtra; O(n). */
    fun score(
        candidates: List<Candidate>,
        profile: TasteProfile,
        exclude: Collection<String> = emptyList(),
        context: ListeningContext = ListeningContext(),
        settings: PersonalizationSettings = PersonalizationSettings(),
        weights: RankingWeights = RankingWeights(),
        genresByArtist: Map<String, List<String>> = emptyMap(),
    ): List<Scored> {
        val blockedIds = HashSet(exclude).apply { addAll(profile.recentSongIds) }
        val seenKeys = HashSet<String>()
        val active = activeWeights(profile, context, candidates, weights, settings, genresByArtist)
        val out = ArrayList<Scored>(candidates.size)
        for (candidate in candidates) {
            val song = candidate.song
            if (song.isLocal || song.id in blockedIds) continue
            val key = song.songKey()
            if (key in profile.feedback.dislikedSongs) continue
            if (!seenKeys.add(song.identityKey() ?: song.id)) continue
            out += scoreOne(candidate, profile, context, active, genresByArtist)
        }
        return out
    }

    @Suppress("CyclomaticComplexMethod") // Suma lineal de ocho señales; cada rama es una señal documentada.
    private fun scoreOne(
        candidate: Candidate,
        profile: TasteProfile,
        context: ListeningContext,
        w: RankingWeights,
        genresByArtist: Map<String, List<String>>,
    ): Scored {
        val song = candidate.song
        val artist = song.artists.firstOrNull()?.name?.let(::artistKey).orEmpty()
        val artistAffinity = profile.artists[artist] ?: 0f
        val recentAffinity = profile.recentArtists[artist] ?: 0f
        val songAffinity = profile.songs[song.songKey()] ?: 0f
        val related = when (candidate.origin) {
            CandidateOrigin.SESSION, CandidateOrigin.PROFILE -> (1f - candidate.position * POSITION_DECAY).coerceAtLeast(0.1f)
            else -> 0f
        }
        val genreAffinity = genresByArtist[artist].orEmpty().maxOfOrNull { profile.genres[it] ?: 0f } ?: 0f
        val contextMatch = when {
            artist in context.sessionArtists -> 1f
            genresByArtist[artist].orEmpty().any { it in context.sessionGenres } -> 0.6f
            candidate.origin == CandidateOrigin.SESSION -> 0.5f
            else -> 0f
        }
        val discovery = if (artistAffinity == 0f && songAffinity == 0f) 1f else 0f
        val novelty = if (candidate.origin == CandidateOrigin.NEW_RELEASE) 1f else 0f
        val parts = floatArrayOf(
            w.artist * artistAffinity,
            w.related * related,
            w.recent * recentAffinity,
            w.genre * genreAffinity,
            w.library * songAffinity,
            w.context * contextMatch,
            w.discovery * discovery,
            w.novelty * novelty,
        )
        var score = parts.sum()
        if (artist in profile.feedback.lessArtists) score *= LESS_ARTIST_FACTOR
        val skips = profile.feedback.songSkips[song.songKey()] ?: 0
        if (skips >= 2) score *= SKIP_FACTOR
        val reason = reasonFor(parts, candidate, songAffinity)
        val reasonArtist = if (reason == RecommendationReason.ARTIST) {
            candidate.seedArtist ?: profile.artistNames[artist] ?: song.artists.firstOrNull()?.name
        } else {
            null
        }
        return Scored(candidate, score, reason, reasonArtist)
    }

    /** La razón es la señal que más aportó, para que el texto refleje el cálculo real. */
    private fun reasonFor(parts: FloatArray, candidate: Candidate, songAffinity: Float): RecommendationReason {
        val best = parts.indices.maxByOrNull { parts[it] } ?: return RecommendationReason.DISCOVERY
        if (parts[best] <= 0f) return RecommendationReason.DISCOVERY
        return when (best) {
            0 -> RecommendationReason.ARTIST
            1 -> if (candidate.origin == CandidateOrigin.SESSION) RecommendationReason.SESSION else RecommendationReason.ARTIST
            2 -> RecommendationReason.SESSION
            3 -> RecommendationReason.LIBRARY
            4 -> if (songAffinity >= 0.5f) RecommendationReason.REPLAY else RecommendationReason.FAVORITES
            5 -> RecommendationReason.SESSION
            7 -> RecommendationReason.NEW_RELEASE
            else -> RecommendationReason.DISCOVERY
        }
    }

    /**
     * Anula las señales sin datos y escala el resto para que sumen 1. El nivel de descubrimiento multiplica el
     * peso de descubrimiento (×0,4 / ×1 / ×3).
     */
    internal fun activeWeights(
        profile: TasteProfile,
        context: ListeningContext,
        candidates: List<Candidate>,
        base: RankingWeights,
        settings: PersonalizationSettings,
        genresByArtist: Map<String, List<String>>,
    ): RankingWeights {
        val discoveryFactor = when (settings.discovery) {
            PersonalizationSettings.DISCOVERY_LOW -> 0.4f
            PersonalizationSettings.DISCOVERY_HIGH -> 3f
            else -> 1f
        }
        val hasRelated = candidates.any { it.origin == CandidateOrigin.SESSION || it.origin == CandidateOrigin.PROFILE }
        val w = RankingWeights(
            artist = if (profile.artists.isEmpty()) 0f else base.artist,
            related = if (hasRelated) base.related else 0f,
            recent = if (profile.recentArtists.isEmpty()) 0f else base.recent,
            genre = if (profile.genres.isEmpty() || genresByArtist.isEmpty()) 0f else base.genre,
            library = if (profile.songs.isEmpty()) 0f else base.library,
            context = if (context.sessionArtists.isEmpty() && !hasRelated) 0f else base.context,
            discovery = base.discovery * discoveryFactor,
            novelty = if (candidates.any { it.origin == CandidateOrigin.NEW_RELEASE }) base.novelty else 0f,
        )
        val total = w.artist + w.related + w.recent + w.genre + w.library + w.context + w.discovery + w.novelty
        if (total <= 0f) return RankingWeights(0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        return RankingWeights(
            w.artist / total, w.related / total, w.recent / total, w.genre / total,
            w.library / total, w.context / total, w.discovery / total, w.novelty / total,
        )
    }

    /**
     * MMR voraz con λ según el nivel de descubrimiento y un tope duro de [SAME_ARTIST_RUN] seguidas del mismo
     * artista. O(k·n).
     */
    @Suppress("CyclomaticComplexMethod") // MMR con tope de rachas; mantener el bucle junto facilita auditar O(k·n).
    fun select(scored: List<Scored>, limit: Int, settings: PersonalizationSettings = PersonalizationSettings()): List<Scored> {
        if (limit <= 0 || scored.isEmpty()) return emptyList()
        val lambda = when (settings.discovery) {
            PersonalizationSettings.DISCOVERY_LOW -> 0.85f
            PersonalizationSettings.DISCOVERY_HIGH -> 0.6f
            else -> 0.72f
        }
        val pool = scored.toMutableList()
        val picked = ArrayList<Scored>(minOf(limit, pool.size))
        val artistCount = HashMap<String, Int>()
        while (picked.size < limit && pool.isNotEmpty()) {
            val lastArtists = picked.takeLast(SAME_ARTIST_RUN).map { artistOf(it) }
            val run = lastArtists.size == SAME_ARTIST_RUN && lastArtists.distinct().size == 1
            var bestIndex = -1
            var bestValue = Float.NEGATIVE_INFINITY
            for (i in pool.indices) {
                val artist = artistOf(pool[i])
                if (run && artist == lastArtists.first() && pool.any { artistOf(it) != artist }) continue
                val similarity = ((artistCount[artist] ?: 0) / (1f + (artistCount[artist] ?: 0))).coerceAtMost(1f)
                val value = lambda * pool[i].score - (1 - lambda) * similarity
                if (value > bestValue) {
                    bestValue = value
                    bestIndex = i
                }
            }
            if (bestIndex < 0) break
            val chosen = pool.removeAt(bestIndex)
            artistCount.merge(artistOf(chosen), 1, Int::plus)
            picked += chosen
        }
        return picked
    }

    private fun artistOf(scored: Scored): String = scored.candidate.song.artists.firstOrNull()?.name?.let(::artistKey).orEmpty()
}
