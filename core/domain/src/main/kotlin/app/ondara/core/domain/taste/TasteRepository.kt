package app.ondara.core.domain.taste

import app.ondara.core.model.Song
import app.ondara.core.model.TasteFeedback
import app.ondara.core.model.TasteProfile
import kotlinx.coroutines.flow.StateFlow

/**
 * Perfil musical local y señales explícitas del usuario. Todo se calcula y guarda en el dispositivo:
 * no hay backend ni telemetría.
 */
interface TasteRepository {
    /** Señales explícitas; cambia con cada acción del usuario. */
    val feedback: StateFlow<TasteFeedback>

    /** Perfil actual (en memoria con caducidad corta; se reconstruye desde Room y DataStore). */
    suspend fun profile(forceRefresh: Boolean = false): TasteProfile

    /** «No me interesa»: la canción y sus versiones dejan de recomendarse. */
    suspend fun dislike(song: Song)

    /** «Recomendar menos este artista». */
    suspend fun lessOfArtist(name: String)

    /** «Recomendar más contenido similar». */
    suspend fun moreLike(song: Song)

    /**
     * Salto voluntario. Solo cuenta si el usuario pulsó «siguiente» en los primeros [EARLY_SKIP_MS] de una canción
     * de más de un minuto; errores, pérdidas de red, llamadas o cambios de salida no deben llegar aquí.
     */
    suspend fun recordSkip(song: Song, playedMs: Long, durationMs: Long)

    /** Olvida las señales explícitas y lo escuchado hasta ahora para el perfil; el historial no se borra. */
    suspend fun reset()

    /** Vuelve a leer las señales guardadas (tras restaurar un backup). */
    suspend fun reload() = Unit

    companion object {
        const val EARLY_SKIP_MS = 30_000L
        const val MIN_SKIPPABLE_MS = 60_000L
    }
}
