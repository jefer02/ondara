package app.ondara.connect

import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.connect.protocol.Protocol
import app.ondara.core.connect.protocol.Track
import app.ondara.core.domain.PlaybackAction
import app.ondara.core.domain.PlaybackRedirect
import app.ondara.core.model.Song
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/** `true` mientras el teléfono manda en un televisor: conectado o reconectando solo tras un corte de red. */
val PhoneConnectState.controlsTv: Boolean
    get() = this is PhoneConnectState.Connected || this is PhoneConnectState.Connecting && reconnecting

/** El televisor al que va la música, o `null` si suena en el teléfono. */
val PhoneConnectState.targetTv: TvDevice?
    get() = when {
        this is PhoneConnectState.Connected -> tv
        this is PhoneConnectState.Connecting && reconnecting -> tv
        else -> null
    }

/** Qué hacer con una orden de reproducción del teléfono mientras controla un televisor. */
sealed interface RedirectPlan {
    /** Mandar [command] (con cualquier `ref`: lo pone quien envía) y, si va, enseñar [notice]. */
    data class Send(val command: Command, val notice: String? = null) : RedirectPlan

    /** No puede ir al televisor: se avisa y **no** suena en el teléfono (la TV sigue con lo suyo). */
    data class Refuse(val notice: String) : RedirectPlan

    /** Nada que hacer (lista vacía). */
    data object Ignore : RedirectPlan
}

/**
 * Traduce las órdenes del reproductor a órdenes del protocolo (lógica pura; probada en `ConnectRedirectTest`).
 *
 * - Tocar una canción de una lista (búsqueda, álbum, playlist, Inicio, Biblioteca…) manda **la lista** con `transfer`
 *   (hasta 100 pistas públicas alrededor de la tocada): la TV conserva el contexto («Siguiente» sigue por la lista) y,
 *   con una sola canción, arma su cola extensible igual que el teléfono. `play_media` solo lleva un id y perdería la
 *   lista; para una canción suelta haría lo mismo que un `transfer` de una pista.
 * - Una radio va como `transfer` de una pista con `radio` (v2): la TV llama a su propio `startRadio`.
 * - Lo que no es público (`local:`, `srv.`) nunca sale del teléfono: si la canción tocada no puede ir, se avisa y no
 *   suena en ninguna parte; si van otras de la lista, las no públicas se saltan.
 */
object ConnectRedirectPlanner {
    const val LOCAL_ONLY = "Esta canción solo puede sonar en el teléfono."
    const val LOCAL_ONLY_MANY = "Estas canciones solo pueden sonar en el teléfono."
    const val SOME_LEFT_OUT = "Las canciones del teléfono o de tus servidores se quedaron fuera: solo pueden sonar aquí."
    const val UPDATE_TV = "Actualiza Ondara en el televisor para añadir canciones a su cola."

    // Una rama por orden del reproductor: partirla esconde la correspondencia sin simplificar nada.
    @Suppress("CyclomaticComplexMethod")
    fun plan(action: PlaybackAction, tv: Event.State?, tvVersion: Int, positionMs: Long, random: Random = Random.Default): RedirectPlan =
        when (action) {
            is PlaybackAction.Play -> play(action, random)
            is PlaybackAction.PlayNext -> queue(listOf(action.song), tv, tvVersion, next = true)
            is PlaybackAction.AddToQueue -> queue(action.songs, tv, tvVersion, next = false)
            is PlaybackAction.SetPlaying -> {
                val playing = action.playing ?: (tv?.playing != true && tv?.buffering != true)
                RedirectPlan.Send(if (playing) Command.Play(0) else Command.Pause(0))
            }
            PlaybackAction.Next -> RedirectPlan.Send(Command.Next(0))
            PlaybackAction.Previous -> RedirectPlan.Send(Command.Previous(0))
            is PlaybackAction.Seek -> seek(action.positionMs, tv)
            is PlaybackAction.SeekBy -> seek(saturatedAdd(positionMs, action.deltaMs), tv)
            // Algo intentó sonar aquí (p. ej. el sistema reanudó la cola): lo que se quería es que suene, allí.
            PlaybackAction.LocalStarted -> RedirectPlan.Send(Command.Play(0))
        }

    private fun play(action: PlaybackAction.Play, random: Random): RedirectPlan {
        val songs = action.songs
        val start = action.startIndex.coerceIn(0, (songs.size - 1).coerceAtLeast(0))
        val first = songs.getOrNull(start)?.publicTrack()
        return when {
            songs.isEmpty() -> RedirectPlan.Ignore
            action.shuffle && !action.keepFirst -> shuffleAll(songs, random)
            first == null -> RedirectPlan.Refuse(LOCAL_ONLY)
            action.radio -> RedirectPlan.Send(Command.Transfer(0, listOf(first), 0, 0, radio = true))
            action.keepFirst -> {
                // Aleatorio desde una fila: la tocada primero y el resto sorteado.
                val rest = songs.filterIndexed { i, _ -> i != start }.mapNotNull(Song::publicTrack)
                RedirectPlan.Send(Command.Transfer(0, listOf(first) + rest.shuffled(random).take(Limits.TRANSFER_ITEMS - 1), 0, 0))
            }
            else -> PhoneConnect.transferOf(songs, start, 0)?.let { RedirectPlan.Send(it) } ?: RedirectPlan.Refuse(LOCAL_ONLY)
        }
    }

    /** Aleatorio sobre la colección: se sortea también la primera, entre las que pueden ir. */
    private fun shuffleAll(songs: List<Song>, random: Random): RedirectPlan {
        val tracks = songs.mapNotNull(Song::publicTrack)
        if (tracks.isEmpty()) return RedirectPlan.Refuse(localOnly(songs.size))
        val items = tracks.shuffled(random).take(Limits.TRANSFER_ITEMS)
        return RedirectPlan.Send(Command.Transfer(0, items, 0, 0), SOME_LEFT_OUT.takeIf { tracks.size < songs.size })
    }

    private fun queue(songs: List<Song>, tv: Event.State?, tvVersion: Int, next: Boolean): RedirectPlan {
        if (songs.isEmpty()) return RedirectPlan.Ignore
        val public = songs.mapNotNull(Song::publicTrack)
        if (public.isEmpty()) return RedirectPlan.Refuse(localOnly(songs.size))
        val tracks: List<Track> = public.take(Limits.TRANSFER_ITEMS)
        val notice = SOME_LEFT_OUT.takeIf { public.size < songs.size }
        return when {
            tvVersion >= Protocol.QUEUE_VERSION ->
                RedirectPlan.Send(if (next) Command.QueueNext(0, tracks) else Command.QueueAdd(0, tracks), notice)
            // TV antigua sin nada sonando: empezar la cola es lo mismo que hace el teléfono con la suya vacía.
            tv != null && tv.track == null -> RedirectPlan.Send(Command.Transfer(0, tracks, 0, 0), notice)
            else -> RedirectPlan.Refuse(UPDATE_TV)
        }
    }

    private fun seek(target: Long, tv: Event.State?): RedirectPlan {
        val duration = tv?.durationMs?.takeIf { it > 0 } ?: Limits.MAX_POSITION_MS
        return RedirectPlan.Send(Command.Seek(0, target.coerceIn(0, duration.coerceAtMost(Limits.MAX_POSITION_MS))))
    }

    private fun localOnly(count: Int) = if (count == 1) LOCAL_ONLY else LOCAL_ONLY_MANY

    private fun saturatedAdd(a: Long, b: Long): Long {
        val sum = a + b
        return if ((a xor sum) and (b xor sum) < 0) (if (b > 0) Long.MAX_VALUE else 0) else sum
    }
}

/**
 * La [PlaybackRedirect] del teléfono. Fuera de una sesión con un televisor devuelve `false` y el teléfono suena como
 * siempre; dentro, toda orden va al televisor (o se rechaza con un aviso) y nunca suena aquí.
 */
class ConnectRedirector(
    private val session: () -> PhoneConnectState,
    private val remote: () -> Event.State?,
    private val remotePositionMs: () -> Long,
    private val tvVersion: () -> Int,
    private val send: (Command) -> Boolean,
    private val notify: (String) -> Unit,
    private val random: Random = Random.Default,
) : PlaybackRedirect {
    override fun redirect(action: PlaybackAction): Boolean {
        val state = session()
        val tv = state.targetTv ?: return false
        when (val plan = ConnectRedirectPlanner.plan(action, remote(), tvVersion(), remotePositionMs(), random)) {
            is RedirectPlan.Send -> if (send(plan.command)) {
                plan.notice?.let(notify)
            } else {
                notify(if (state is PhoneConnectState.Connecting) "Reconectando con ${tv.name}…" else "No se pudo enviar la orden a ${tv.name}.")
            }
            is RedirectPlan.Refuse -> notify(plan.notice)
            RedirectPlan.Ignore -> Unit
        }
        return true
    }
}

/** Lo que el teléfono tiene al conectarse y qué hacer con ello. */
sealed interface ConnectStart {
    /** Pasar la cola del teléfono (como `transferQueue`); el teléfono se pausa cuando la TV confirma. */
    data class Transfer(val command: Command.Transfer) : ConnectStart

    /** El teléfono no tiene nada: se adopta lo que suena en la TV. */
    data object Adopt : ConnectStart

    /** Lo del teléfono no puede salir (local o de servidores propios): se adopta lo de la TV y se avisa. */
    data class AdoptLocalOnly(val notice: String) : ConnectStart

    companion object {
        const val LOCAL_ONLY = "Lo que suena en el teléfono no puede pasar al televisor: son canciones del teléfono o de tus servidores."

        /** [playing]: el televisor sigue igual que el teléfono (sonando o en pausa, en la misma posición). */
        fun of(queue: List<Song>, currentIndex: Int, positionMs: Long, playing: Boolean): ConnectStart {
            if (queue.isEmpty() || currentIndex !in queue.indices) return Adopt
            val transfer = PhoneConnect.transferOf(queue, currentIndex, positionMs) ?: return AdoptLocalOnly(LOCAL_ONLY)
            return Transfer(transfer.copy(playing = playing))
        }
    }
}

/**
 * Transferir al conectarse, como al elegir un altavoz en Spotify: solo cuando el usuario elige el televisor (o lo
 * empareja); una reconexión automática de la misma sesión no vuelve a pasar la cola (la TV ya tiene la suya).
 */
class TransferOnConnect {
    private val armed = AtomicBoolean(false)

    /** El usuario eligió un televisor. */
    fun arm() = armed.set(true)

    /** Se desconectó o se canceló. */
    fun disarm() = armed.set(false)

    /** Al autenticarse: `true` solo la primera vez tras [arm]. */
    fun consume(): Boolean = armed.getAndSet(false)
}

/** Ref nuevo para una orden ya construida. */
internal fun Command.withRef(ref: Int): Command = when (this) {
    is Command.Play -> copy(ref = ref)
    is Command.Pause -> copy(ref = ref)
    is Command.Next -> copy(ref = ref)
    is Command.Previous -> copy(ref = ref)
    is Command.SkipTo -> copy(ref = ref)
    is Command.Seek -> copy(ref = ref)
    is Command.SetVolume -> copy(ref = ref)
    is Command.PlayMedia -> copy(ref = ref)
    is Command.Transfer -> copy(ref = ref)
    is Command.QueueAdd -> copy(ref = ref)
    is Command.QueueNext -> copy(ref = ref)
    is Command.SearchText -> copy(ref = ref)
    is Command.StateRequest -> copy(ref = ref)
}
