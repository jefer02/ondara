package app.ondara.core.model

import kotlinx.serialization.Serializable

/** Tarjeta grande de "Top Picks": un elemento con la razón por la que se recomienda. */
@Serializable
data class TopPick(val label: String, val item: MusicItem)

/**
 * Secciones personales del Inicio, calculadas a partir del historial local y de las cuentas conectadas.
 * Los mixes son playlists con id `mix_*` (ver [MixIds]); su portada la genera Ondara.
 */
@Serializable
data class PersonalHome(
    val topPicks: List<TopPick> = emptyList(),
    val mixes: List<Playlist> = emptyList(),
    val releases: List<MusicItem> = emptyList(),
    val stations: List<Artist> = emptyList(),
    val replay: List<Song> = emptyList(),
    val replayYear: Int = 0,
    /** «Canciones que podrían gustarte»: candidatas clasificadas por el perfil y diversificadas (v9). */
    val forYou: List<RecommendedSong> = emptyList(),
    /** «Joyas olvidadas»: canciones muy escuchadas que no suenan desde hace semanas (v9). */
    val forgotten: List<Song> = emptyList(),
    /** Versión de las señales explícitas con la que se calculó; si cambia, Inicio se recalcula. */
    val feedbackVersion: Long = 0,
)

/** Ids reservados de playlists virtuales (no viven en Room ni en YouTube). */
object MixIds {
    const val PREFIX = "mix_"
    const val FAVORITES_MIX = "mix_favoritos"
    const val NEW = "mix_novedades"
    const val CALM = "mix_calma"
    const val DISCOVER = "mix_descubrir"
    const val REPLAY = "mix_replay"

    /** Acceso a Ondara Flow en el tema Spotify (ocupa el lugar del DJ de Spotify). */
    const val FLOW = "mix_ondara"

    /** "Tus me gusta": la lista de favoritos expuesta como playlist. */
    const val FAVORITES = "favorites"

    /** Clave del elemento de «Tus me gusta» en la biblioteca (`MusicItem.PlaylistItem.key`). */
    const val FAVORITES_KEY = "p:$FAVORITES"

    /** Prefijo de una estación de artista: `station_<browseId>`. */
    const val STATION_PREFIX = "station_"

    fun isVirtual(id: String) = id.startsWith(PREFIX) || id == FAVORITES || id.startsWith(STATION_PREFIX)
}

/**
 * «Tus me gusta» como playlist virtual: contador y pila de hasta cuatro portadas.
 *
 * Complejidad: O(n) tiempo y O(1) espacio extra (n canciones favoritas).
 */
fun likesPlaylist(favorites: List<Song>): Playlist = Playlist(
    id = MixIds.FAVORITES,
    title = "Tus me gusta",
    songCount = favorites.size,
    artworkUrls = favorites.asSequence().mapNotNull { it.thumbnailUrl }.filter { it.isNotBlank() }.distinct().take(4).toList(),
)

/** Estado de ánimo dominante de lo escuchado; elige la carita del perfil. */
enum class Mood { HAPPY, CALM, ENERGETIC, MELANCHOLY, NEUTRAL }

data class ListeningStats(
    val minutesThisMonth: Int = 0,
    val topGenre: String? = null,
    val mood: Mood = Mood.NEUTRAL,
    val songOfTheDay: Song? = null,
)

/** Elemento guardado en la biblioteca (álbum o artista seguido) con su fecha. */
data class SavedItem(val item: MusicItem, val addedAtMs: Long)

@Serializable
data class YouTubeAccount(val id: String, val name: String, val handle: String? = null, val avatarUrl: String? = null)

@Serializable
data class SpotifyAccount(val id: String, val name: String, val avatarUrl: String? = null, val experimental: Boolean = false)

data class AccountsState(
    val youtube: List<YouTubeAccount> = emptyList(),
    val activeYouTubeId: String? = null,
    val spotify: SpotifyAccount? = null,
    /** Las sesiones guardadas no se pudieron leer (almacén dañado): hay que volver a iniciar sesión. */
    val sessionsLost: Boolean = false,
) {
    val activeYouTube: YouTubeAccount? get() = youtube.firstOrNull { it.id == activeYouTubeId }
    val anyConnected: Boolean get() = youtube.isNotEmpty() || spotify != null
}

/** Progreso de una importación/sincronización de cuentas ("Importando 120 de 340 canciones…"). */
data class SyncProgress(
    val running: Boolean = false,
    val message: String = "",
    val done: Int = 0,
    val total: Int = 0,
    val error: String? = null,
    /** Resumen de una importación terminada sin errores; `null` mientras corre o si no hubo nada que contar. */
    val summary: String? = null,
) {
    val fraction: Float get() = if (total > 0) done.toFloat() / total else 0f
}

/** Canción de Spotify para la que no se encontró equivalente fiable en YouTube Music. */
data class UnmatchedTrack(val spotifyId: String, val title: String, val artist: String, val durationMs: Long)
