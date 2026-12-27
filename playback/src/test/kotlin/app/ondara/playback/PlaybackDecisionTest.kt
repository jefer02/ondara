package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.ExoPlaybackException
import app.ondara.playback.PlaybackErrors.Action
import app.ondara.playback.PlaybackErrors.Decision
import app.ondara.source.resolver.StreamAccessException
import app.ondara.source.resolver.StreamUnavailableException
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
@OptIn(UnstableApi::class)
class PlaybackDecisionTest {
    private fun sourceError(cause: Throwable, code: Int = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS) =
        ExoPlaybackException.createForSource(IOException(cause), code)

    private fun http(status: Int) = HttpDataSource.InvalidResponseCodeException(
        status, null, null, emptyMap(), DataSpec.Builder().setUri("https://test.invalid").build(), ByteArray(0),
    )

    @Test
    fun `un 403 renueva el enlace y al agotar las renovaciones se muestra y se reintenta solo`() {
        val forbidden = sourceError(http(403))
        assertEquals(Decision.Refresh, PlaybackErrors.decide(forbidden, local = false, musicVideo = false, refreshesExhausted = false))
        val shown = PlaybackErrors.decide(forbidden, local = false, musicVideo = false, refreshesExhausted = true) as Decision.Fail
        assertEquals(Action.KEEP, shown.action)
        assertTrue(shown.retryable)
    }

    @Test
    fun `un 404 no se reintenta`() {
        val missing = PlaybackErrors.decide(sourceError(http(404)), local = false, musicVideo = false, refreshesExhausted = true) as Decision.Fail
        assertEquals(Action.SKIP, missing.action)
        assertFalse(missing.retryable)
    }

    @Test
    fun `sin enlace se reintenta la resolucion y lo definitivo no se repite solo`() {
        val bot = sourceError(StreamUnavailableException("id", listOf(StreamAccessException(StreamAccessException.Kind.TEMPORARY))))
        assertEquals(Decision.Refresh, PlaybackErrors.decide(bot, local = false, musicVideo = false, refreshesExhausted = false))
        val age = StreamUnavailableException("id", listOf(StreamAccessException(StreamAccessException.Kind.AGE)))
        val failed = PlaybackErrors.afterFailedRefresh(sourceError(age), age)
        assertEquals(Action.SKIP, failed.action)
        assertFalse(failed.retryable)
        assertEquals("El contenido tiene una restricción de edad. Toca reproducir para reintentar.", failed.message)
        assertTrue(PlaybackErrors.afterFailedRefresh(bot, IOException("red")).retryable)
    }
}
