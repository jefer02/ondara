package app.ondara.core.model

/**
 * Límites y estado del gestor de descargas. Se copian los topes de Spotify (10.000 pistas por
 * dispositivo) pero configurables, porque Ondara no tiene cuenta ni servidor que los imponga.
 */
data class DownloadUsage(
    val songs: Int = 0,
    val bytes: Long = 0,
    /** 0 = sin límite. */
    val limitSongs: Int = 0,
    /** 0 = sin límite. */
    val limitBytes: Long = 0,
) {
    val hasSongLimit: Boolean get() = limitSongs > 0
    val hasByteLimit: Boolean get() = limitBytes > 0
    val songLimitReached: Boolean get() = hasSongLimit && songs >= limitSongs
    val byteLimitReached: Boolean get() = hasByteLimit && bytes >= limitBytes
    val songsLeft: Int get() = if (!hasSongLimit) Int.MAX_VALUE else (limitSongs - songs).coerceAtLeast(0)
    val bytesLeft: Long get() = if (!hasByteLimit) Long.MAX_VALUE else (limitBytes - bytes).coerceAtLeast(0)
}

/** Motivo por el que una descarga no se encoló. [NONE] = todo aceptado. */
enum class DownloadRejection { NONE, OFFLINE, SONG_LIMIT, STORAGE_LIMIT, NO_SPACE }

data class DownloadEnqueueResult(
    val accepted: Int = 0,
    val rejected: Int = 0,
    val reason: DownloadRejection = DownloadRejection.NONE,
) {
    val limited: Boolean get() = reason == DownloadRejection.SONG_LIMIT || reason == DownloadRejection.STORAGE_LIMIT
}
