package app.ondara.playback

import androidx.media3.common.PlaybackException
import app.ondara.playback.PlaybackErrors.Action
import app.ondara.source.resolver.StreamAccessException
import app.ondara.source.resolver.StreamUnavailableException
import java.util.concurrent.TimeoutException
import java.io.IOException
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
    fun `recupera la fuente de un vídeo oficial una vez ante 403 410 o formato incompatible`() {
        val unsupported = PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
        for (status in listOf(null, 403, 410)) {
            assertEquals(Action.REFRESH_URL, PlaybackErrors.action(unsupported, status, false, false, musicVideo = true))
        }
        assertEquals(Action.KEEP, PlaybackErrors.action(unsupported, null, false, true, musicVideo = true))
    }

    @Test
    fun `la carga entrega un fallo de resolución envuelto al controlador`() {
        val failure = StreamUnavailableException("id", listOf(IOException("detalle interno")))
        assertTrue(PlaybackErrors.needsNewSource(IOException(failure)))
        assertFalse(PlaybackErrors.needsNewSource(IOException("sin conexión")))
        val code = PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        assertEquals("La reproducción falló temporalmente. Toca reproducir para reintentar.", PlaybackErrors.message(code, 403, null))
        assertEquals("El contenido no está disponible. Toca reproducir para reintentar.", PlaybackErrors.message(code, 410, null))
    }

    @Test
    fun `un cliente que rechaza el video no lo declara indisponible si otra fuente agoto su plazo`() {
        val code = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        val unavailable = StreamAccessException(StreamAccessException.Kind.UNAVAILABLE)
        val mixed = StreamUnavailableException("id", listOf(unavailable, TimeoutException("audio/newpipe")))
        assertEquals("La reproducción falló temporalmente. Toca reproducir para reintentar.", PlaybackErrors.message(code, null, mixed))
        val all = StreamUnavailableException("id", listOf(unavailable, StreamAccessException(StreamAccessException.Kind.UNAVAILABLE)))
        assertEquals("El contenido no está disponible. Toca reproducir para reintentar.", PlaybackErrors.message(code, null, all))
    }

    private fun httpAction(status: Int?, retried: Boolean = false) =
        PlaybackErrors.action(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, status, local = false, alreadyRetried = retried)

    @Test
    fun `sin enlace de audio pasa a la siguiente salvo sin conexion`() {
        assertEquals(Action.SKIP, PlaybackErrors.unresolvedAction(StreamUnavailableException("id", listOf(TimeoutException()))))
        assertEquals(Action.SKIP, PlaybackErrors.unresolvedAction(StreamUnavailableException("id", emptyList())))
        val offline = IOException("red", java.net.UnknownHostException("www.youtube.com"))
        assertEquals(Action.KEEP, PlaybackErrors.unresolvedAction(StreamUnavailableException("id", listOf(offline))))
    }

    @Test
    fun `nunca cambia sola la cancion que eligio el usuario`() {
        assertFalse(PlaybackErrors.shouldAdvance(Action.SKIP, 1, true, chosenByUser = true))
        assertTrue(PlaybackErrors.shouldAdvance(Action.SKIP, 1, true, chosenByUser = false))
    }

    @Test
    fun `reintenta solo lo pasajero y no lo que impide la propia cancion`() {
        val code = PlaybackException.ERROR_CODE_IO_UNSPECIFIED
        fun unresolved(vararg errors: Throwable) = StreamUnavailableException("id", errors.toList())
        val bot = StreamAccessException(StreamAccessException.Kind.TEMPORARY)
        val age = StreamAccessException(StreamAccessException.Kind.AGE)
        assertTrue(PlaybackErrors.retryable(code, null, local = false, resolution = unresolved(bot)))
        assertTrue(PlaybackErrors.retryable(code, null, local = false, resolution = unresolved(TimeoutException())))
        assertTrue(PlaybackErrors.retryable(code, null, local = false, resolution = unresolved()))
        assertTrue(PlaybackErrors.retryable(code, 403, local = false, resolution = null))
        assertTrue(PlaybackErrors.retryable(PlaybackException.ERROR_CODE_UNSPECIFIED, null, local = false, resolution = null))
        assertFalse(PlaybackErrors.retryable(code, null, local = false, resolution = unresolved(age)))
        assertFalse(PlaybackErrors.retryable(code, null, local = false, resolution = unresolved(age, StreamAccessException(StreamAccessException.Kind.REGION))))
        assertTrue(PlaybackErrors.retryable(code, null, local = false, resolution = unresolved(age, TimeoutException())))
        assertFalse(PlaybackErrors.retryable(code, 404, local = false, resolution = null))
        assertFalse(PlaybackErrors.retryable(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, null, local = false, resolution = null))
        assertFalse(PlaybackErrors.retryable(code, null, local = true, resolution = null))
    }

    @Test
    fun `el aviso antibot no se presenta como contenido no disponible`() {
        val bot = StreamUnavailableException("id", listOf(StreamAccessException(StreamAccessException.Kind.TEMPORARY)))
        assertEquals(
            "La reproducción falló temporalmente. Toca reproducir para reintentar.",
            PlaybackErrors.message(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null, bot),
        )
        assertFalse(PlaybackErrors.definitive(bot))
    }

    @Test
    fun `los reintentos automaticos se agotan y se renuevan si la cancion avanza`() {
        val budget = RetryBudget(longArrayOf(10, 20))
        assertEquals(10L, budget.next(0))
        assertEquals(20L, budget.next(500))
        assertEquals(null, budget.next(900))
        assertEquals(10L, budget.next(40_000))
        budget.reset()
        assertEquals(10L, budget.next(40_100))
    }
}
