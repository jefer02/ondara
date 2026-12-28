package app.ondara.core.domain

import app.ondara.core.model.PlayerState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/**
 * La música suena en otro aparato (Ondara Connect: un televisor) y la interfaz de siempre la muestra.
 * [player] es lo que contó ese aparato en forma de estado del reproductor, o `null` mientras no llegó nada.
 */
data class RemoteSession(
    val deviceName: String,
    val reconnecting: Boolean = false,
    val player: PlayerState? = null,
    /** Volumen del otro aparato si se puede cambiar desde aquí; `null` si es fijo o aún no se sabe. */
    val volume: RemoteVolume? = null,
) {
    /** Indicador tipo Spotify: «Sonando en TV del dormitorio» o «Reconectando con …». */
    val label: String get() = if (reconnecting) "Reconectando con $deviceName…" else "Sonando en $deviceName"
}

/** Volumen del otro aparato: [level] de 0 a [max]. */
data class RemoteVolume(val level: Int, val max: Int)

/**
 * Lo que suena en otro aparato, para que el reproductor, la barra mini, la cola y la letra del teléfono lo muestren
 * en lugar del reproductor local (decisión 169). Las órdenes no pasan por aquí: van por [PlaybackRedirect]. La
 * implementación por defecto ([None]) nunca tiene sesión: sin televisor todo se ve como siempre.
 */
interface RemotePlayback {
    /** `null` = suena en este aparato. */
    val session: StateFlow<RemoteSession?>

    /** Posición en el otro aparato (extrapolada entre sus avisos). Solo tiene sentido con [session]. */
    fun positionMs(): Long

    /** Saltar a la fila [queueIndex] de `session.player.queue` (la que ve la interfaz). */
    fun skipTo(queueIndex: Int)

    /** Volumen del otro aparato (teclas del teléfono, barra del sistema y deslizador). Se ajusta a 0..max. */
    fun setVolume(level: Int)

    companion object {
        val None: RemotePlayback = object : RemotePlayback {
            override val session: StateFlow<RemoteSession?> = MutableStateFlow<RemoteSession?>(null).asStateFlow()
            override fun positionMs(): Long = 0
            override fun skipTo(queueIndex: Int) = Unit
            override fun setVolume(level: Int) = Unit
        }
    }
}

/**
 * Estado que muestra la interfaz: el del otro aparato si hay sesión (vacío mientras no llegó nada: no se enseña la
 * canción del teléfono, que está en pausa y no es la que suena), si no el local tal cual. El temporizador de sueño es
 * del teléfono (al acabar pausa al otro aparato), así que se conserva.
 */
fun displayedPlayer(local: PlayerState, remote: RemoteSession?): PlayerState = when {
    remote == null -> local
    else -> (remote.player ?: PlayerState()).copy(sleepTimerEndsAtMs = local.sleepTimerEndsAtMs)
}

/** [displayedPlayer] como flujo. */
fun RemotePlayback.displayed(local: Flow<PlayerState>): Flow<PlayerState> = combine(local, session, ::displayedPlayer)

/** Posición que muestra la interfaz: la del otro aparato con sesión; si no, la local (hilo principal). */
fun RemotePlayback.displayedPositionMs(player: PlayerController): Long =
    if (session.value != null) positionMs() else player.positionMs()

/**
 * Posición cada [periodMs] para la interfaz. Sin sesión es exactamente el flujo local de siempre; solo al empezar o
 * terminar una sesión se cambia de fuente (no en cada aviso de la TV).
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun RemotePlayback.displayedPositionFlow(player: PlayerController, periodMs: Long): Flow<Long> =
    session.map { it != null }.distinctUntilChanged().flatMapLatest { remote ->
        if (!remote) {
            player.positionFlow(periodMs)
        } else {
            flow {
                while (true) {
                    emit(positionMs())
                    delay(periodMs)
                }
            }
        }
    }
