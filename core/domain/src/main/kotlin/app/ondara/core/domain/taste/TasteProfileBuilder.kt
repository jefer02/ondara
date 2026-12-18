package app.ondara.core.domain.taste

import app.ondara.core.domain.artistKey
import app.ondara.core.domain.songKey
import app.ondara.core.model.PlayEvent
import app.ondara.core.model.Song
import app.ondara.core.model.TasteFeedback
import app.ondara.core.model.TasteProfile
import app.ondara.core.model.TasteSource
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** Canciones de una fuente de biblioteca con el peso que aporta cada una (antes de normalizar). */
data class LibrarySignal(val source: TasteSource, val songs: List<Song>, val weight: Float)

/** Artista seguido o guardado explícitamente (suscripciones de YouTube, artistas seguidos de Spotify, guardados). */
data class FollowedArtist(val name: String, val id: String?, val source: TasteSource)

/**
 * Construye el [TasteProfile] a partir de señales locales. Función pura y determinista: no hace E/S.
 *
 * - Historial con ponderación temporal: cada escucha aporta `exp(-edad/vidaMedia)`, con una vida media de
 *   largo plazo ([LONG_HALF_LIFE_MS]) y otra de corto plazo ([SHORT_HALF_LIFE_MS]).
 * - Las repeticiones de una misma canción se amortiguan con `ln(1 + x)`: escucharla 50 veces no anula todo lo demás.
 * - La biblioteca (favoritos, playlists propias, importaciones de YouTube Music y Spotify) usa el **máximo** por
 *   canción entre fuentes, no la suma: la misma canción en ambas cuentas no cuenta doble.
 * - Las señales negativas (no me interesa, menos de este artista, saltos tempranos repetidos) restan con un tope,
 *   de modo que una sola acción no vuelca el perfil.
 *
 * Complejidad: O(h + b + f) tiempo y O(u) espacio, con h escuchas, b canciones de biblioteca, f artistas seguidos
 * y u claves distintas.
 */
object TasteProfileBuilder {
    const val LONG_HALF_LIFE_MS = 120L * DAY_MS
    const val SHORT_HALF_LIFE_MS = 7L * DAY_MS
    private const val RECENT_SONGS = 40
    private const val FOLLOW_WEIGHT = 1.5f
    private const val SKIP_PENALTY = 0.15f
    private const val MAX_SKIP_PENALTY = 0.6f

    @Suppress("CyclomaticComplexMethod") // Tres pasadas lineales (historial, biblioteca, seguidos); ver KDoc del objeto.
    fun build(
        events: List<PlayEvent>,
        library: List<LibrarySignal>,
        followed: List<FollowedArtist>,
        feedback: TasteFeedback,
        now: Long,
        genresByArtist: Map<String, List<String>> = emptyMap(),
    ): TasteProfile {
        val names = HashMap<String, String>()
        val ids = HashMap<String, String>()
        val songRaw = HashMap<String, Float>()
        val artistLong = HashMap<String, Float>()
        val artistShort = HashMap<String, Float>()
        val sources = HashSet<TasteSource>()
        val usable = events.filter { it.playedAt >= feedback.resetAt && it.playedAt <= now + DAY_MS }
        if (usable.isNotEmpty()) sources += TasteSource.HISTORY
        for (event in usable) {
            val age = (now - event.playedAt).coerceAtLeast(0L).toDouble()
            val long = exp(-age * LN2 / LONG_HALF_LIFE_MS).toFloat()
            val short = exp(-age * LN2 / SHORT_HALF_LIFE_MS).toFloat()
            songRaw.merge(event.song.songKey(), long, Float::plus)
            for (artist in mainArtists(event.song)) {
                val key = artistKey(artist.name).ifEmpty { continue }
                names.putIfAbsent(key, artist.name)
                artist.id?.let { ids.putIfAbsent(key, it) }
                artistLong.merge(key, long, Float::plus)
                artistShort.merge(key, short, Float::plus)
            }
        }
        // Biblioteca: máximo por canción entre fuentes; el artista suma una sola vez por canción distinta.
        val librarySongs = HashMap<String, Pair<Song, Float>>()
        for (signal in library) {
            if (signal.songs.isEmpty()) continue
            sources += signal.source
            for (song in signal.songs) {
                val key = song.songKey()
                val previous = librarySongs[key]
                if (previous == null || previous.second < signal.weight) librarySongs[key] = song to signal.weight
            }
        }
        for ((key, pair) in librarySongs) {
            val (song, weight) = pair
            songRaw.merge(key, weight, Float::plus)
            for (artist in mainArtists(song)) {
                val artistKey = artistKey(artist.name).ifEmpty { continue }
                names.putIfAbsent(artistKey, artist.name)
                artist.id?.let { ids.putIfAbsent(artistKey, it) }
                artistLong.merge(artistKey, weight, Float::plus)
            }
        }
        val followedKeys = HashSet<String>()
        for (artist in followed) {
            val key = artistKey(artist.name).ifEmpty { continue }
            if (!followedKeys.add(key)) continue
            sources += artist.source
            names.putIfAbsent(key, artist.name)
            artist.id?.let { ids.putIfAbsent(key, it) }
            artistLong.merge(key, FOLLOW_WEIGHT, Float::plus)
        }
        applyFeedback(artistLong, artistShort, songRaw, feedback)
        val artists = normalize(artistLong)
        val genres = HashMap<String, Float>()
        for ((artist, weight) in artists) genresByArtist[artist]?.forEachIndexed { rank, tag ->
            genres.merge(tag, weight / (rank + 1), Float::plus)
        }
        return TasteProfile(
            artists = artists,
            recentArtists = normalize(artistShort),
            songs = normalize(songRaw),
            genres = normalize(genres),
            artistNames = names,
            artistIds = ids,
            recentSongIds = usable.asSequence().sortedByDescending { it.playedAt }.map { it.song.id }.distinct().take(RECENT_SONGS).toSet(),
            feedback = feedback,
            sources = sources,
            playCount = usable.size,
        )
    }

    /** Hasta dos artistas acreditados: el principal y un invitado. */
    private fun mainArtists(song: Song) = song.artists.take(2)

    private fun applyFeedback(
        artistLong: HashMap<String, Float>,
        artistShort: HashMap<String, Float>,
        songs: HashMap<String, Float>,
        feedback: TasteFeedback,
    ) {
        for (key in feedback.lessArtists.keys) {
            artistLong.computeIfPresent(key) { _, v -> v * LESS_FACTOR }
            artistShort.computeIfPresent(key) { _, v -> v * LESS_FACTOR }
        }
        for ((key, skips) in feedback.artistSkips) {
            val penalty = (skips * SKIP_PENALTY / 2).coerceAtMost(MAX_SKIP_PENALTY)
            artistLong.computeIfPresent(key) { _, v -> v * (1 - penalty) }
            artistShort.computeIfPresent(key) { _, v -> v * (1 - penalty) }
        }
        for (key in feedback.moreArtists.keys) {
            artistLong.merge(key, MORE_BOOST, Float::plus)
            artistShort.merge(key, MORE_BOOST, Float::plus)
        }
        for (key in feedback.dislikedSongs.keys) songs.remove(key)
    }

    /** Escala `ln(1+x)` y divide por el máximo para dejar todo en 0..1. O(n). */
    private fun normalize(raw: Map<String, Float>): Map<String, Float> {
        if (raw.isEmpty()) return emptyMap()
        val damped = raw.mapValues { (_, v) -> ln(1.0 + max(0f, v)).toFloat() }
        val top = damped.values.max().takeIf { it > 0f } ?: return emptyMap()
        return damped.mapValues { (_, v) -> v / top }.filterValues { it > MIN_WEIGHT }
    }

    private const val LN2 = 0.6931471805599453
    private const val LESS_FACTOR = 0.25f
    private const val MORE_BOOST = 2f
    private const val MIN_WEIGHT = 0.01f
}

internal const val DAY_MS = 24L * 3_600_000
