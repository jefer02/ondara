package app.ondara.source.servers

import app.ondara.core.model.isLosslessCodec
import kotlinx.serialization.Serializable

/**
 * Servidor o extensión configurada por el usuario. El secreto (contraseña, token o API key) **no** va aquí:
 * se guarda cifrado con Android Keystore (`SecretStore`) bajo la clave [secretKey] y se pasa aparte.
 */
@Serializable
data class ServerConfig(
    val id: String,
    val kind: ServerKind,
    val name: String,
    val baseUrl: String,
    val username: String = "",
    val enabled: Boolean = true,
    /** Última prueba de conexión correcta (versión/nombre del servidor). */
    val serverVersion: String? = null,
) {
    val providerId: String get() = "srv.$id"
    val secretKey: String get() = "server.$id"
}

/**
 * - [SUBSONIC]: API Subsonic/OpenSubsonic. La hablan Navidrome, Gonic, Airsonic(-Advanced), Subsonic, Funkwhale y
 *   Ampache (su capa compatible `/rest`).
 * - [JELLYFIN]: API propia de Jellyfin (también Emby en su mayor parte).
 * - [ADDON]: extensión HTTP de terceros con el protocolo de addons (`manifest.json`, `/search`, `/stream`),
 *   compatible con el formato que usa Echo Music. Ondara no trae ninguna: el usuario añade la URL de una
 *   extensión a cuyo contenido tenga derecho.
 */
@Serializable
enum class ServerKind { SUBSONIC, JELLYFIN, ADDON }

/** Error con texto para la UI (en español). */
class ServerException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Normaliza la URL que escribe el usuario: añade https://, quita `/` final y sufijos conocidos. O(l). */
fun normalizeBaseUrl(raw: String): String {
    var url = raw.trim()
    if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) url = "https://$url"
    url = url.trimEnd('/')
    for (suffix in listOf("/manifest.json", "/rest", "/web/index.html", "/web")) {
        if (url.endsWith(suffix, ignoreCase = true)) url = url.dropLast(suffix.length)
    }
    return url.trimEnd('/')
}

/** Nombre de códec para la UI a partir de sufijo o MIME ("flac", "audio/x-flac" → "FLAC"). O(1). */
fun codecName(suffixOrMime: String?): String {
    val s = suffixOrMime.orEmpty().lowercase().substringAfterLast('/').removePrefix("x-")
    return when (s) {
        "flac" -> "FLAC"
        "alac", "m4a-alac" -> "ALAC"
        "wav", "wave", "vnd.wave" -> "WAV"
        "aif", "aiff" -> "AIFF"
        "ape", "monkeys-audio" -> "APE"
        "wv", "wavpack" -> "WavPack"
        "tta" -> "TTA"
        "dsf", "dff", "dsd" -> "DSD"
        "mp3", "mpeg" -> "MP3"
        "aac", "m4a", "mp4" -> "AAC"
        "opus" -> "Opus"
        "ogg", "oga", "vorbis" -> "Vorbis"
        "" -> "Desconocido"
        else -> s.uppercase()
    }
}

/** ¿El códec es sin pérdida? Delega en la regla común de las insignias. */
fun codecIsLossless(codec: String): Boolean = isLosslessCodec(codec)
