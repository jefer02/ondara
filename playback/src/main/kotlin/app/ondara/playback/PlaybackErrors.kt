package app.ondara.playback

import androidx.media3.common.PlaybackException

/** Política de errores de reproducción. Pura y O(1); probada en `PlaybackErrorsTest`. */
internal object PlaybackErrors {
    /** Tras tantos fallos seguidos sin sonar nada se deja de saltar: el problema no es de la canción. */
    const val MAX_CONSECUTIVE = 3

    /**
     * Errores de la salida de audio (5xxx, p. ej. una cadena de procesadores mal configurada): no dependen de la
     * canción y se repetirían con todas. Los del decodificador (4xxx) sí pueden ser de una canción concreta.
     */
    fun isPipelineError(code: Int): Boolean =
        code in PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED..PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED

    fun shouldSkip(songSpecific: Boolean, consecutiveFailures: Int): Boolean = songSpecific && consecutiveFailures < MAX_CONSECUTIVE
}
