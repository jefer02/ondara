package app.ondara.playback

import androidx.media3.common.PlaybackException
import app.ondara.playback.PlaybackErrors.Action
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackErrorsTest {
    @Test
    fun `conserva la pista ante cortes de red y fallos ambiguos del resolvedor`() {
        for (code in listOf(
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        )) {
            assertEquals(Action.KEEP, PlaybackErrors.action(code, null, local = false, alreadyRetried = false))
        }
    }

    @Test
    fun `un servidor saturado no hace cambiar de pista ni de estrategia`() {
        for (status in listOf(null, 408, 429, 500, 502, 503, 504)) {
            assertEquals(Action.KEEP, httpAction(status))
        }
    }

    @Test
    fun `solo renueva una vez y distingue recurso ausente de acceso denegado`() {
        for (status in listOf(403, 404, 410, 416)) assertEquals(Action.REFRESH_URL, httpAction(status))
        for (status in listOf(404, 410)) assertEquals(Action.SKIP, httpAction(status, retried = true))
        for (status in listOf(403, 416)) assertEquals(Action.KEEP, httpAction(status, retried = true))
    }

    @Test
    fun `los fallos confirmados de una pista permiten saltar`() {
        val missing = PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
        assertEquals(Action.SKIP, PlaybackErrors.action(missing, null, local = true, alreadyRetried = false))
        assertEquals(Action.KEEP, PlaybackErrors.action(missing, null, local = false, alreadyRetried = false))
        assertEquals(Action.SKIP, PlaybackErrors.action(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null, false, false))
    }

    @Test
    fun `respeta pausa y limite de tres fallos seguidos`() {
        assertTrue(PlaybackErrors.shouldAdvance(Action.SKIP, 1, true))
        assertTrue(PlaybackErrors.shouldAdvance(Action.SKIP, 2, true))
        assertFalse(PlaybackErrors.shouldAdvance(Action.SKIP, 3, true))
        assertFalse(PlaybackErrors.shouldAdvance(Action.SKIP, 1, false))
        assertFalse(PlaybackErrors.shouldAdvance(Action.KEEP, 1, true))
    }

    @Test
    fun `reintenta un fallo de resolución una vez en la misma canción`() {
        val code = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        assertEquals(Action.RETRY_RESOLUTION, PlaybackErrors.action(code, null, false, false, resolutionFailed = true))
        assertEquals(Action.KEEP, PlaybackErrors.action(code, null, false, true, resolutionFailed = true))
    }

    private fun httpAction(status: Int?, retried: Boolean = false) =
        PlaybackErrors.action(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, status, local = false, alreadyRetried = retried)
}
