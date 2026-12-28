package app.ondara.core.domain

import app.ondara.core.model.Song
import javax.inject.Inject
import javax.inject.Singleton

/** Una orden de reproducción tal como la pidió una pantalla (o la notificación, el widget, los auriculares). */
sealed interface PlaybackAction {
    /**
     * Empezar [songs] en [startIndex]. [shuffle]: aleatorio con la primera también sorteada; [keepFirst]: aleatorio que
     * conserva la fila tocada al principio (`playShuffledFrom`); [radio]: una canción que arranca su radio.
     */
    data class Play(
        val songs: List<Song>,
        val startIndex: Int = 0,
        val shuffle: Boolean = false,
        val keepFirst: Boolean = false,
        val radio: Boolean = false,
    ) : PlaybackAction

    data class PlayNext(val song: Song) : PlaybackAction
    data class AddToQueue(val songs: List<Song>) : PlaybackAction

    /** Reanudar (`true`), pausar (`false`) o alternar (`null`). */
    data class SetPlaying(val playing: Boolean?) : PlaybackAction
    data object Next : PlaybackAction
    data object Previous : PlaybackAction
    data class Seek(val positionMs: Long) : PlaybackAction
    data class SeekBy(val deltaMs: Long) : PlaybackAction

    /** El reproductor de este aparato se puso a sonar por un camino que no pasó por el controlador. */
    data object LocalStarted : PlaybackAction
}

/**
 * Gancho para que la reproducción pedida en este aparato suene en otro (Ondara Connect: el teléfono manda al
 * televisor, como Spotify Connect). [PlayerController] lo consulta en cada orden que haría sonar o mover la música;
 * si [redirect] devuelve `true`, la orden ya se atendió (o se rechazó con un aviso) y **no** se aplica en el
 * reproductor local. Se llama en el hilo principal y debe volver enseguida (nada de red bloqueante).
 */
fun interface PlaybackRedirect {
    fun redirect(action: PlaybackAction): Boolean

    companion object {
        /** Sin otro aparato: nada se redirige y todo suena aquí, igual que siempre. */
        val None = PlaybackRedirect { false }
    }
}

/**
 * Dónde se instala la redirección. Es un objeto del proceso (y no un enlace de Hilt) para que la TV y las pruebas,
 * que no tienen Ondara Connect en modo mando, sigan con [PlaybackRedirect.None] sin configurar nada, y para no crear
 * un ciclo (el mando también usa el [PlayerController]).
 */
@Singleton
class PlaybackRedirectSlot @Inject constructor() {
    @Volatile var current: PlaybackRedirect = PlaybackRedirect.None

    fun redirect(action: PlaybackAction): Boolean = current.redirect(action)
}
