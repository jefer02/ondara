package app.ondara.playback

import androidx.media3.common.PlaybackException
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackErrorsTest {
    @Test
    fun `un fallo de la salida de audio no es de la cancion`() {
        assertTrue(PlaybackErrors.isPipelineError(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertTrue(PlaybackErrors.isPipelineError(PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED))
        assertFalse(PlaybackErrors.isPipelineError(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS))
        assertFalse(PlaybackErrors.isPipelineError(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
    }

    @Test
    fun `se deja de saltar tras tres fallos seguidos`() {
        assertTrue(PlaybackErrors.shouldSkip(songSpecific = true, consecutiveFailures = 1))
        assertTrue(PlaybackErrors.shouldSkip(songSpecific = true, consecutiveFailures = 2))
        assertFalse(PlaybackErrors.shouldSkip(songSpecific = true, consecutiveFailures = 3))
        assertFalse(PlaybackErrors.shouldSkip(songSpecific = false, consecutiveFailures = 1))
    }
}
