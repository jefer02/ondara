package app.ondara.core.connect.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Mensajes de Ondara Connect, versión 2 (la 1 sin `queue_add`/`queue_next` ni `transfer.radio`; se sigue aceptando). JSON con el tipo en el campo `t`. Dos fases:
 * - **[Handshake]**: en claro (tramas de texto ≤ 4 KiB), solo saludo, autenticación y emparejamiento;
 * - **[Command]** (teléfono → TV) y **[Event]** (TV → teléfono): cifrados con la sesión (tramas binarias).
 * Un tipo desconocido o un campo fuera de rango se rechaza (ver [Validation]). Nunca viajan cookies, contraseñas ni
 * tokens: solo ids públicos de YouTube Music, títulos, posiciones y órdenes.
 */
object Protocol {
    /** v2 añade `queue_add`, `queue_next` y `transfer.radio`. Un teléfono v2 no manda esas órdenes a una TV v1. */
    const val VERSION = 2
    const val MIN_VERSION = 1

    /** Primera versión con `queue_add` y `queue_next`. */
    const val QUEUE_VERSION = 2
    const val SERVICE_TYPE = "_ondara._tcp"
    const val DEFAULT_PORT = 47_810
}

@Serializable
sealed interface Handshake {
    /** TV → teléfono al abrir: quién es y el desafío de esta conexión. */
    @Serializable @SerialName("hello")
    data class Hello(val v: Int, val min: Int, val id: String, val name: String, val nonce: String) : Handshake

    /** Teléfono → TV: prueba con el secreto del emparejamiento. */
    @Serializable @SerialName("auth")
    data class Auth(val v: Int, val id: String, val name: String, val nonce: String, val proof: String) : Handshake

    /** TV → teléfono: la TV también prueba que conoce el secreto. Desde aquí todo va cifrado. */
    @Serializable @SerialName("auth_ok")
    data class AuthOk(val proof: String) : Handshake

    /** Teléfono → TV: pide emparejar; la TV enseña un código de 6 dígitos. */
    @Serializable @SerialName("pair_request")
    data class PairRequest(val v: Int, val id: String, val name: String) : Handshake

    /** TV → teléfono: el código está en pantalla durante [expiresInMs]. */
    @Serializable @SerialName("pair_shown")
    data class PairShown(val expiresInMs: Long) : Handshake

    /** Teléfono → TV: mensaje SPAKE2 T (punto P-256 SEC1 sin comprimir, base64). */
    @Serializable @SerialName("pair_spake")
    data class PairSpake(val msg: String) : Handshake

    /** TV → teléfono: mensaje SPAKE2 S y confirmación de la TV. */
    @Serializable @SerialName("pair_spake_reply")
    data class PairSpakeReply(val msg: String, val confirm: String) : Handshake

    /** Teléfono → TV: confirmación del teléfono. */
    @Serializable @SerialName("pair_confirm")
    data class PairConfirm(val confirm: String) : Handshake

    @Serializable @SerialName("pair_ok")
    data object PairOk : Handshake

    @Serializable @SerialName("pair_cancel")
    data object PairCancel : Handshake

    /** Rechazo. Tras un error de esta fase la TV cierra la conexión. */
    @Serializable @SerialName("error")
    data class Error(val code: String, val retryAfterMs: Long? = null) : Handshake
}

/** Códigos de error (estables: la app de webOS los traduce). */
object ErrorCode {
    const val UNPAIRED = "unpaired"
    const val BAD_AUTH = "bad_auth"
    const val LOCKED = "locked"
    const val BUSY = "busy"
    const val BAD_CODE = "bad_code"
    const val EXPIRED = "expired"
    const val CANCELLED = "cancelled"
    const val VERSION = "version"
    const val BAD_MESSAGE = "bad_message"
    const val UNKNOWN_TYPE = "unknown_type"
    const val INVALID = "invalid"
    const val UNAVAILABLE = "unavailable"
    const val NOT_FOUND = "not_found"
    const val UNSUPPORTED = "unsupported"
    const val FULL = "full"
}

/** Pista que cruza la red: solo datos públicos. [id] es un videoId público de YouTube o `null` si no lo es. */
@Serializable
data class Track(
    val id: String? = null,
    val title: String,
    val artist: String = "",
    val album: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0,
    val video: Boolean = false,
)

@Serializable
data class Volume(val level: Int, val max: Int, val fixed: Boolean = false)

@Serializable
enum class MediaKind {
    @SerialName("song") SONG,

    @SerialName("video") VIDEO,

    @SerialName("album") ALBUM,

    @SerialName("playlist") PLAYLIST,
}

/** Órdenes del teléfono. [ref] lo elige el teléfono y vuelve en el [Event.Ack]. */
@Serializable
sealed interface Command {
    val ref: Int

    @Serializable @SerialName("play")
    data class Play(override val ref: Int) : Command

    @Serializable @SerialName("pause")
    data class Pause(override val ref: Int) : Command

    @Serializable @SerialName("next")
    data class Next(override val ref: Int) : Command

    @Serializable @SerialName("previous")
    data class Previous(override val ref: Int) : Command

    /** Salta a la posición absoluta [index] de la cola de la TV. */
    @Serializable @SerialName("skip_to")
    data class SkipTo(override val ref: Int, val index: Int) : Command

    @Serializable @SerialName("seek")
    data class Seek(override val ref: Int, val positionMs: Long) : Command

    /** Volumen del televisor de 0 a [Volume.max] (si [Volume.fixed], se responde `unsupported`). */
    @Serializable @SerialName("volume")
    data class SetVolume(override val ref: Int, val level: Int) : Command

    /** Reproduce contenido público de YouTube Music por id. Los textos solo sirven para mostrarlo al momento. */
    @Serializable @SerialName("play_media")
    data class PlayMedia(override val ref: Int, val kind: MediaKind, val id: String, val track: Track? = null) : Command

    /**
     * Pasa la cola del teléfono a la TV y sigue en [index] y [positionMs]. [radio] (v2): una sola pista que arranca una
     * radio como en el teléfono; una TV v1 lo ignora y la reproduce con su cola extensible de siempre.
     */
    @Serializable @SerialName("transfer")
    data class Transfer(
        override val ref: Int,
        val items: List<Track>,
        val index: Int,
        val positionMs: Long,
        val playing: Boolean = true,
        val radio: Boolean = false,
    ) : Command

    /** v2: añade [items] al final de la cola de la TV (si no tiene cola, empieza a sonar). */
    @Serializable @SerialName("queue_add")
    data class QueueAdd(override val ref: Int, val items: List<Track>) : Command

    /** v2: «Reproducir a continuación»: [items], en su orden, justo después de la actual. */
    @Serializable @SerialName("queue_next")
    data class QueueNext(override val ref: Int, val items: List<Track>) : Command

    /** Escribe [text] en Buscar del televisor. */
    @Serializable @SerialName("search_text")
    data class SearchText(override val ref: Int, val text: String) : Command

    /** Pide el estado completo (p. ej. al volver la app al frente). */
    @Serializable @SerialName("state_request")
    data class StateRequest(override val ref: Int) : Command
}

/** Mensajes de la TV. */
@Serializable
sealed interface Event {
    /** Estado completo. Se manda al autenticar, en cada cambio (agrupados) y cuando se pide. */
    @Serializable @SerialName("state")
    data class State(
        val rev: Long,
        val track: Track? = null,
        val index: Int = -1,
        val queueSize: Int = 0,
        val playing: Boolean = false,
        val buffering: Boolean = false,
        val positionMs: Long = 0,
        val durationMs: Long = 0,
        val canNext: Boolean = false,
        val canPrevious: Boolean = false,
        /** Siguientes de la cola; el primero está en la posición absoluta `index + 1`. */
        val upcoming: List<Track> = emptyList(),
        val lyrics: Boolean = false,
        val videoOn: Boolean = false,
        val volume: Volume? = null,
    ) : Event

    /** Avance de la canción: una vez por segundo mientras suena (y al buscar). */
    @Serializable @SerialName("position")
    data class Position(val positionMs: Long, val durationMs: Long, val playing: Boolean) : Event

    /** Respuesta a una orden. [error] es un [ErrorCode] si no se pudo. */
    @Serializable @SerialName("ack")
    data class Ack(val ref: Int, val ok: Boolean, val error: String? = null) : Event

    /** Error sin orden asociada (mensaje ilegible, tipo desconocido). */
    @Serializable @SerialName("error")
    data class Error(val code: String) : Event
}
