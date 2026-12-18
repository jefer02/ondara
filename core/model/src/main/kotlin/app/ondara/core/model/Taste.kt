package app.ondara.core.model

import kotlinx.serialization.Serializable

/**
 * Preferencias de personalización (v9). Viven en [UserSettings.personalization]; son independientes del tema visual.
 *
 * @property learnFromHistory si es `false`, el historial local deja de alimentar el perfil (se conserva, no se borra).
 * @property useYouTubeLibrary incluir Me gusta, playlists y suscripciones importadas de YouTube Music.
 * @property useSpotifyLibrary incluir canciones, playlists y artistas importados de Spotify.
 * @property discovery nivel de descubrimiento: 0 = poco, 1 = equilibrado, 2 = mucho.
 */
@Serializable
data class PersonalizationSettings(
    val learnFromHistory: Boolean = true,
    val useYouTubeLibrary: Boolean = true,
    val useSpotifyLibrary: Boolean = true,
    val discovery: Int = DISCOVERY_BALANCED,
) {
    companion object {
        const val DISCOVERY_LOW = 0
        const val DISCOVERY_BALANCED = 1
        const val DISCOVERY_HIGH = 2
    }
}

/**
 * Señales explícitas del usuario sobre las recomendaciones. Se guardan en local y nunca salen del dispositivo.
 * Las claves de artista son `artistKey` normalizadas; las de canción, `songKey` (identidad de título y artista).
 *
 * @property resetAt momento del último «Restablecer perfil»: lo escuchado antes deja de contar (no se borra).
 */
@Serializable
data class TasteFeedback(
    val dislikedSongs: Map<String, Long> = emptyMap(),
    val lessArtists: Map<String, Long> = emptyMap(),
    /** «Más contenido similar»: artistas a reforzar. */
    val moreArtists: Map<String, Long> = emptyMap(),
    /** Saltos voluntarios en los primeros segundos, por canción. */
    val songSkips: Map<String, Int> = emptyMap(),
    /** Saltos voluntarios acumulados por artista. */
    val artistSkips: Map<String, Int> = emptyMap(),
    val resetAt: Long = 0,
    /** Cambia con cada modificación para invalidar cachés derivadas. */
    val version: Long = 0,
)

/** Reproducción con su instante, base de la ponderación temporal del perfil. */
data class PlayEvent(val song: Song, val playedAt: Long)

/** Origen de una canción de la biblioteca que alimenta el perfil. */
enum class TasteSource { HISTORY, FAVORITES, ONDARA_LIBRARY, YOUTUBE, SPOTIFY }

/**
 * Perfil musical calculado en el dispositivo. Todos los pesos están normalizados a 0..1.
 *
 * @property artists afinidad de largo plazo por artista (clave normalizada).
 * @property recentArtists afinidad de corto plazo (últimos días) por artista.
 * @property songs afinidad por canción (clave [songKey]: identidad de título y artista, o id si no hay metadatos).
 * @property genres afinidad por etiqueta de género, cuando hay etiquetas conocidas.
 * @property artistNames nombre visible de cada clave de artista.
 * @property recentSongIds canciones escuchadas muy recientemente (no se recomiendan de nuevo).
 * @property sources fuentes que aportaron señales.
 */
data class TasteProfile(
    val artists: Map<String, Float> = emptyMap(),
    val recentArtists: Map<String, Float> = emptyMap(),
    val songs: Map<String, Float> = emptyMap(),
    val genres: Map<String, Float> = emptyMap(),
    val artistNames: Map<String, String> = emptyMap(),
    val artistIds: Map<String, String> = emptyMap(),
    val recentSongIds: Set<String> = emptySet(),
    val feedback: TasteFeedback = TasteFeedback(),
    val sources: Set<TasteSource> = emptySet(),
    val playCount: Int = 0,
) {
    val isEmpty: Boolean get() = artists.isEmpty() && songs.isEmpty()

    /** Artistas por afinidad de largo plazo, de más a menos. O(a log a). */
    fun topArtists(limit: Int): List<String> = artists.entries.sortedByDescending { it.value }.take(limit).map { it.key }
}

/** Razón visible de una recomendación; corresponde a la señal que más aportó a su puntuación. */
enum class RecommendationReason(val label: String) {
    ARTIST("Porque escuchaste a"),
    FAVORITES("Basado en tus favoritos"),
    SESSION("Similar a tus últimas canciones"),
    NEW_RELEASE("Nuevos lanzamientos de tus artistas"),
    REPLAY("Vuelve a escuchar"),
    LIBRARY("Recomendado según tu biblioteca"),
    DISCOVERY("Descubre algo nuevo"),
}

/** Canción recomendada con su razón. [reasonArtist] completa «Porque escuchaste a …». */
@Serializable
data class RecommendedSong(
    val song: Song,
    val reason: RecommendationReason,
    val reasonArtist: String? = null,
) {
    val reasonText: String get() = if (reason == RecommendationReason.ARTIST && reasonArtist != null) "${reason.label} $reasonArtist" else reason.label
}
