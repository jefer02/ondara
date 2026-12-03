package app.ondara.source.servers

import app.ondara.core.model.isLosslessCodec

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
