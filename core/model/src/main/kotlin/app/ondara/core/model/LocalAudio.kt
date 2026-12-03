package app.ondara.core.model

/** Nombre del códec a partir del tipo de muestra, O(1). Un contenedor MP4 no identifica el códec. */
fun audioCodec(mime: String): String = when (mime.lowercase()) {
    "audio/flac", "audio/x-flac" -> "FLAC"
    "audio/alac" -> "ALAC"
    "audio/raw" -> "PCM"
    "audio/mpeg" -> "MP3"
    "audio/mp4a-latm", "audio/aac" -> "AAC"
    "audio/opus" -> "Opus"
    "audio/vorbis" -> "Vorbis"
    "audio/ape", "audio/x-ape" -> "APE"
    "audio/wavpack", "audio/x-wavpack" -> "WavPack"
    "audio/dsd", "audio/x-dsf", "audio/x-dff" -> "DSD"
    else -> mime.substringAfter('/')
}
