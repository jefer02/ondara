package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import app.ondara.source.resolver.StreamUnavailableException
import app.ondara.source.resolver.StreamAccessException
import app.ondara.source.resolver.StreamFormatException
import java.net.UnknownHostException
import java.net.ConnectException

/** Política de errores de reproducción después de los reintentos de carga de Media3. O(1). */
internal object PlaybackErrors {
    enum class Action { KEEP, REFRESH_URL, SKIP }

    private val refreshableStatus = setOf(403, 404, 410, 416)

    /** O(d) sobre la cadena de d excepciones que envuelven el error de carga. */
    @OptIn(UnstableApi::class)
    fun needsNewSource(error: Throwable): Boolean = generateSequence(error) { it.cause }.any {
        it is StreamUnavailableException ||
            it is HttpDataSource.InvalidResponseCodeException && it.responseCode in refreshableStatus
    }

    private fun incompatible(code: Int): Boolean = code in setOf(
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    )

    fun message(code: Int, httpStatus: Int?, resolution: StreamUnavailableException?): String {
        val errors = resolution?.errors.orEmpty()
        val causes = errors.flatMap { generateSequence(it) { cause -> cause.cause }.toList() }
        // Un cliente que rechaza el vídeo no lo hace indisponible si otra fuente falló por otro motivo.
        val definitive = errors.isNotEmpty() && errors.all { error ->
            generateSequence(error) { it.cause }.any { it is StreamAccessException }
        }
        val restrictions = if (definitive) causes.filterIsInstance<StreamAccessException>().map { it.kind } else emptyList()
        val message = when {
            StreamAccessException.Kind.AGE in restrictions -> "El contenido tiene una restricción de edad."
            StreamAccessException.Kind.REGION in restrictions -> "El contenido no está disponible en tu región."
            httpStatus == 404 || httpStatus == 410 || code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND ||
                StreamAccessException.Kind.UNAVAILABLE in restrictions -> "El contenido no está disponible."
            code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                causes.any { it is UnknownHostException || it is ConnectException } -> "Sin conexión a Internet."
            incompatible(code) || (causes.isNotEmpty() && causes.all { it is StreamFormatException }) ->
                "El formato de audio no es compatible."
            else -> "La reproducción falló temporalmente."
        }
        return "$message Toca reproducir para reintentar."
    }

    /**
     * Ninguna fuente dio audio ni tras reintentar: se pasa a la siguiente canción, salvo sin conexión, donde todas
     * fallarían igual. O(d) sobre las causas.
     */
    fun unresolvedAction(failure: StreamUnavailableException): Action {
        val causes = failure.errors.flatMap { generateSequence(it) { cause -> cause.cause }.toList() }
        return if (causes.any { it is UnknownHostException || it is ConnectException }) Action.KEEP else Action.SKIP
    }

    fun action(code: Int, httpStatus: Int?, local: Boolean, alreadyRetried: Boolean, musicVideo: Boolean = false): Action = when {
        !local && !alreadyRetried && (httpStatus in refreshableStatus || (musicVideo && incompatible(code))) -> Action.REFRESH_URL
        httpStatus == 404 || httpStatus == 410 -> Action.SKIP
        code == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND && local -> Action.SKIP
        !musicVideo && code == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> Action.SKIP
        code == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED && local -> Action.SKIP
        else -> Action.KEEP
    }

    /** Media3 conserva la posición y la intención de reproducir al preparar la fuente renovada. */
    fun resumeAfterRefresh(player: Player, error: PlaybackException, mediaId: String) {
        if (player.playerError === error && player.currentMediaItem?.mediaId == mediaId) player.prepare()
    }

    fun shouldAdvance(action: Action, consecutiveFailures: Int, playWhenReady: Boolean): Boolean =
        action == Action.SKIP && consecutiveFailures < 3 && playWhenReady
}

/** Envía el fallo al controlador cuando repetir la misma petición volvería a usar la URL rechazada. */
@OptIn(UnstableApi::class)
internal class AudioLoadErrors : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long =
        if (PlaybackErrors.needsNewSource(loadErrorInfo.exception)) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
}
