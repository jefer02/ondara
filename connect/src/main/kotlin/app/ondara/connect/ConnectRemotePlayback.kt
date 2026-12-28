package app.ondara.connect

import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Track
import app.ondara.core.connect.protocol.Volume
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.RemoteSession
import app.ondara.core.domain.RemoteVolume
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.StateFlow

/** [RemotePlayback] del teléfono: lo que suena en el televisor conectado (decisión 169). */
@Singleton
class ConnectRemotePlayback @Inject constructor(private val connect: PhoneConnect) : RemotePlayback {
    override val session: StateFlow<RemoteSession?> get() = connect.remoteSession
    override fun positionMs(): Long = connect.shownPositionMs()
    override fun skipTo(queueIndex: Int) = connect.skipToShown(queueIndex)
    override fun setVolume(level: Int) = connect.setTvVolume(level)
}

/**
 * Conversión del estado de la TV a lo que entiende la interfaz del teléfono (lógica pura, `RemoteDisplayTest`).
 * Nada se inventa: lo que la TV no cuenta (aleatorio, repetir, temporizador, calidad, contexto) queda en su valor
 * neutro y la interfaz lo oculta o desactiva durante la sesión.
 */
object RemoteDisplay {
    /**
     * Prefijo de las pistas que suenan en la TV sin id público (de un servidor propio): se tratan como no públicas
     * (`Song.isLocal`), así la interfaz no ofrece Me gusta, compartir, radio ni vídeo con un id que no es de YouTube.
     */
    const val PRIVATE_PREFIX = Song.LOCAL_PREFIX + "ondara-connect/"

    /** Sesión que muestra la interfaz, o `null` si la música suena en el teléfono. */
    fun sessionOf(state: PhoneConnectState, shown: RemoteTv?): RemoteSession? {
        val tv = state.targetTv ?: return null
        return RemoteSession(
            tv.name,
            reconnecting = state is PhoneConnectState.Connecting,
            player = shown?.state?.toPlayerState(),
            volume = shown?.state?.volume?.takeUnless { it.fixed }?.let { RemoteVolume(it.level, it.max) },
        )
    }

    /**
     * La actual y lo que viene (hasta 20) como cola de la interfaz, con la actual en la fila 0: la TV no manda lo que
     * ya sonó. [PhoneConnect.skipToShown] traduce la fila al índice absoluto de la cola de la TV.
     */
    fun Event.State.toPlayerState(): PlayerState {
        val current = track ?: return PlayerState(durationMs = durationMs)
        val queue = (listOf(current) + upcoming).mapIndexed { slot, item -> item.toDisplaySong(slot) }
        return PlayerState(
            queue = queue,
            currentIndex = 0,
            isPlaying = playing,
            isBuffering = buffering,
            durationMs = durationMs.takeIf { it > 0 } ?: current.durationMs,
            // «Siguiente» activo si la TV puede seguir aunque no mande más filas (su cola extensible).
            canExtendQueue = canNext && upcoming.isEmpty(),
        )
    }

    /** Sin álbum ni ids de artista: la TV solo manda sus nombres y un enlace a un álbum inventado no llevaría a nada. */
    fun Track.toDisplaySong(slot: Int): Song = toSong(fallbackId = "$PRIVATE_PREFIX$slot")

    /**
     * Nivel que se manda a la TV al pedir [level] (teclas, barra del sistema o deslizador): dentro de 0…máximo.
     * `null` si no hay que mandar nada: volumen fijo (la TV respondería UNSUPPORTED) o ya está en ese nivel.
     */
    fun volumeTarget(current: Volume, level: Int): Int? {
        if (current.fixed || current.max <= 0) return null
        return level.coerceIn(0, current.max).takeUnless { it == current.level }
    }

    /** Play/pausa optimista: la posición se fija en la de ahora para que no salte al cambiar de estado. */
    fun RemoteTv.withPlaying(playing: Boolean, nowMs: Long): RemoteTv =
        if (state.track == null) this else RemoteTv(state.copy(playing = playing, buffering = false), positionNow(nowMs), nowMs)

    /** Durante una reconexión se sigue viendo lo último que contó la TV, quieto (no se extrapola) y «cargando». */
    fun RemoteTv.frozen(nowMs: Long): RemoteTv =
        RemoteTv(state.copy(playing = false, buffering = true), positionNow(nowMs), nowMs)
}
