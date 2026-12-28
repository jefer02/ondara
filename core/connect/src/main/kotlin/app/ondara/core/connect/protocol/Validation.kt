package app.ondara.core.connect.protocol

import java.net.URI
import java.util.Base64

/** Límites del protocolo (iguales en la especificación). Todo lo que los pase se rechaza. */
object Limits {
    /** Trama y mensaje antes de autenticar. */
    const val HANDSHAKE_BYTES = 4 * 1024

    /** Trama y mensaje cifrado tras autenticar: una cola de 100 pistas con todos los textos al máximo (~190 KB) cabe. */
    const val SESSION_BYTES = 256 * 1024
    const val NAME_CHARS = 40
    const val TITLE_CHARS = 300
    const val URL_CHARS = 600
    const val SEARCH_CHARS = 120
    const val TRANSFER_ITEMS = 100
    const val UPCOMING_ITEMS = 20
    const val MAX_INDEX = 9_999
    const val MAX_POSITION_MS = 24L * 60 * 60 * 1000
    const val MAX_VOLUME = 100
    const val MAX_PAIR_WINDOW_MS = 10L * 60 * 1000
    const val NONCE_BYTES = 32
    const val PROOF_BYTES = 32
    const val POINT_BYTES = 65
    const val ERROR_CHARS = 32
}

/** Ids y direcciones que pueden cruzar la red. Nada de ids locales (`local:`) ni de servidores propios (`srv.`). */
object PublicIds {
    private val VIDEO = Regex("[A-Za-z0-9_-]{11}")
    private val ALBUM = Regex("MPREb_[A-Za-z0-9_-]{1,60}")
    private val PLAYLIST = Regex("[A-Za-z0-9_-]{2,80}")
    private val DEVICE = Regex("[0-9a-f]{32}")
    private val ERROR = Regex("[a-z_]{1,${Limits.ERROR_CHARS}}")

    /** Portadas públicas de YouTube, Google y Spotify. Nunca direcciones de la red local ni con credenciales. */
    private const val HTTPS_PORT = 443
    private val ARTWORK_HOSTS = listOf("ytimg.com", "googleusercontent.com", "ggpht.com", "scdn.co")

    fun isVideoId(id: String) = VIDEO.matches(id)
    fun isAlbumId(id: String) = ALBUM.matches(id)
    fun isPlaylistId(id: String) = PLAYLIST.matches(id)
    fun isDeviceId(id: String) = DEVICE.matches(id)
    fun isErrorCode(code: String) = ERROR.matches(code)

    fun isMediaId(kind: MediaKind, id: String) = when (kind) {
        MediaKind.SONG, MediaKind.VIDEO -> isVideoId(id)
        MediaKind.ALBUM -> isAlbumId(id)
        MediaKind.PLAYLIST -> isPlaylistId(id)
    }

    fun isArtworkUrl(url: String): Boolean {
        if (url.length > Limits.URL_CHARS) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val safe = uri.scheme.equals("https", ignoreCase = true) && uri.rawUserInfo == null && uri.port in setOf(-1, HTTPS_PORT)
        val host = uri.host?.lowercase() ?: return false
        return safe && ARTWORK_HOSTS.any { host == it || host.endsWith(".$it") }
    }

    /** Portada que se puede mandar, o `null`. */
    fun artworkOrNull(url: String?): String? = url?.takeIf(::isArtworkUrl)
}

/** Texto visible: sin caracteres de control y dentro del límite. */
internal fun String.isCleanText(max: Int): Boolean =
    length <= max && none { it.isISOControl() || it == '\u2028' || it == '\u2029' }

/** Nombre de un aparato tal como se muestra en la otra pantalla. */
fun cleanDeviceName(raw: String, fallback: String): String {
    val clean = raw.filterNot { it.isISOControl() }.trim().take(Limits.NAME_CHARS)
    return clean.ifBlank { fallback }
}

/**
 * Validación de tipo, tamaño y rango de cada mensaje ya decodificado. Devuelve `null` si vale o el [ErrorCode].
 * O(n) en la longitud del mensaje.
 */
object Validation {
    // Tabla plana de reglas por tipo: partirla esconde la regla de cada mensaje sin simplificar nada.
    @Suppress("CyclomaticComplexMethod")
    fun handshake(message: Handshake): String? = when (message) {
        is Handshake.Hello -> check(
            message.v in 1..MAX_VERSION && message.min in 1..message.v && PublicIds.isDeviceId(message.id) &&
                isName(message.name) && bytes(message.nonce) == Limits.NONCE_BYTES,
        )
        is Handshake.Auth -> check(
            message.v in 1..MAX_VERSION && PublicIds.isDeviceId(message.id) && isName(message.name) &&
                bytes(message.nonce) == Limits.NONCE_BYTES && bytes(message.proof) == Limits.PROOF_BYTES,
        )
        is Handshake.AuthOk -> check(bytes(message.proof) == Limits.PROOF_BYTES)
        is Handshake.PairRequest -> check(message.v in 1..MAX_VERSION && PublicIds.isDeviceId(message.id) && isName(message.name))
        is Handshake.PairShown -> check(message.expiresInMs in 1..Limits.MAX_PAIR_WINDOW_MS)
        is Handshake.PairSpake -> check(bytes(message.msg) == Limits.POINT_BYTES)
        is Handshake.PairSpakeReply -> check(bytes(message.msg) == Limits.POINT_BYTES && bytes(message.confirm) == Limits.PROOF_BYTES)
        is Handshake.PairConfirm -> check(bytes(message.confirm) == Limits.PROOF_BYTES)
        Handshake.PairOk, Handshake.PairCancel -> null
        is Handshake.Error -> check(PublicIds.isErrorCode(message.code) && (message.retryAfterMs ?: 0) in 0..ONE_DAY_MS)
    }

    // Tabla plana de reglas por tipo: partirla esconde la regla de cada mensaje sin simplificar nada.
    @Suppress("CyclomaticComplexMethod")
    fun command(command: Command): String? {
        if (command.ref < 0) return ErrorCode.INVALID
        return when (command) {
            is Command.Play, is Command.Pause, is Command.Next, is Command.Previous, is Command.StateRequest -> null
            is Command.SkipTo -> check(command.index in 0..Limits.MAX_INDEX)
            is Command.Seek -> check(command.positionMs in 0..Limits.MAX_POSITION_MS)
            is Command.SetVolume -> check(command.level in 0..Limits.MAX_VOLUME)
            is Command.PlayMedia -> check(
                PublicIds.isMediaId(command.kind, command.id) && (command.track?.let(::isTrack) ?: true) &&
                    (command.track?.id == null || command.track.id == command.id),
            )
            is Command.Transfer -> check(
                isPlayableList(command.items) && command.index in command.items.indices &&
                    command.positionMs in 0..Limits.MAX_POSITION_MS && (!command.radio || command.items.size == 1),
            )
            is Command.QueueAdd -> check(isPlayableList(command.items))
            is Command.QueueNext -> check(isPlayableList(command.items))
            is Command.SearchText -> check(command.text.isNotBlank() && command.text.isCleanText(Limits.SEARCH_CHARS))
        }
    }

    // Tabla plana de reglas por tipo: partirla esconde la regla de cada mensaje sin simplificar nada.
    @Suppress("CyclomaticComplexMethod")
    fun event(event: Event): String? = when (event) {
        is Event.State -> check(
            event.rev >= 0 && event.index in -1..Limits.MAX_INDEX && event.queueSize in 0..Limits.MAX_INDEX + 1 &&
                event.positionMs in 0..Limits.MAX_POSITION_MS && event.durationMs in 0..Limits.MAX_POSITION_MS &&
                event.upcoming.size <= Limits.UPCOMING_ITEMS && (event.track?.let(::isTrack) ?: true) &&
                event.upcoming.all(::isTrack) && (event.volume?.let(::isVolume) ?: true),
        )
        is Event.Position -> check(event.positionMs in 0..Limits.MAX_POSITION_MS && event.durationMs in 0..Limits.MAX_POSITION_MS)
        is Event.Ack -> check(event.ref >= 0 && (event.error?.let(PublicIds::isErrorCode) ?: true))
        is Event.Error -> check(PublicIds.isErrorCode(event.code))
    }

    fun isTrack(track: Track): Boolean =
        (track.id == null || PublicIds.isVideoId(track.id)) &&
            track.title.isCleanText(Limits.TITLE_CHARS) && track.artist.isCleanText(Limits.TITLE_CHARS) &&
            (track.album?.isCleanText(Limits.TITLE_CHARS) ?: true) &&
            (track.artworkUrl?.let(PublicIds::isArtworkUrl) ?: true) &&
            track.durationMs in 0..Limits.MAX_POSITION_MS

    /** 1–100 pistas, todas con id público (lo que la TV puede reproducir). */
    private fun isPlayableList(items: List<Track>) =
        items.size in 1..Limits.TRANSFER_ITEMS && items.all { it.id != null && isTrack(it) }

    private fun isVolume(volume: Volume) = volume.max in 1..Limits.MAX_VOLUME && volume.level in 0..volume.max

    private fun isName(name: String) = name.isNotBlank() && name.isCleanText(Limits.NAME_CHARS)

    /** Longitud en bytes de un base64 estándar, o -1 si no lo es. */
    private fun bytes(base64: String): Int =
        if (base64.length > MAX_BASE64_CHARS) -1 else runCatching { Base64.getDecoder().decode(base64).size }.getOrDefault(-1)

    private fun check(valid: Boolean): String? = if (valid) null else ErrorCode.INVALID

    private const val MAX_VERSION = 99
    private const val MAX_BASE64_CHARS = 128
    private const val ONE_DAY_MS = 24L * 60 * 60 * 1000
}
