package app.ondara.playback

import androidx.media3.common.PlaybackException

/** Política de errores de reproducción después de los reintentos de carga de Media3. O(1). */
internal object PlaybackErrors {
    enum class Action { KEEP, REFRESH_URL, RETRY_RESOLUTION, SKIP }

    private val refreshableStatus = setOf(403, 404, 410, 416)

    fun action(code: Int, httpStatus: Int?, local: Boolean, alreadyRetried: Boolean, resolutionFailed: Boolean = false): Action = when {
        resolutionFailed && !local && !alreadyRetried -> Action.RETRY_RESOLUTION
        !local && httpStatus in refreshableStatus && !alreadyRetried -> Action.REFRESH_URL
        httpStatus == 404 || httpStatus == 410 -> Action.SKIP
        code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND && local -> Action.SKIP
        code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> Action.SKIP
        code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && local -> Action.SKIP
        // La red, el servidor, la salida de audio o una causa desconocida pueden afectar a toda la cola.
        else -> Action.KEEP
    }

    fun shouldAdvance(action: Action, consecutiveFailures: Int, playWhenReady: Boolean): Boolean =
        action == Action.SKIP && consecutiveFailures < 3 && playWhenReady
}
