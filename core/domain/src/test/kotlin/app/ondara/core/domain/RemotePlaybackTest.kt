package app.ondara.core.domain

import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

/** Qué estado enseña el reproductor del teléfono: el local sin televisor, el de la TV con sesión (decisión 169). */
class RemotePlaybackTest {
    private val local = PlayerState(
        queue = listOf(Song(id = "abcdefghi01", title = "En el teléfono")),
        currentIndex = 0,
        isPlaying = true,
        sleepTimerEndsAtMs = 99_000,
    )
    private val tv = PlayerState(queue = listOf(Song(id = "abcdefghi02", title = "En la TV")), currentIndex = 0, isPlaying = false)

    @Test fun sinTelevisorSeVeElLocalTalCual() {
        assertSame(local, displayedPlayer(local, null))
    }

    @Test fun conSesionSeVeLoDeLaTvConElTemporizadorDelTelefono() {
        val shown = displayedPlayer(local, RemoteSession("TV del dormitorio", player = tv))
        assertEquals("En la TV", shown.current?.title)
        assertEquals(false, shown.isPlaying)
        assertEquals(99_000L, shown.sleepTimerEndsAtMs)
    }

    @Test fun sinEstadoRecibidoNoSeEnsenaLaCancionDelTelefono() {
        val shown = displayedPlayer(local, RemoteSession("TV", player = null))
        assertNull(shown.current)
        assertEquals(false, shown.isPlaying)
        assertEquals(99_000L, shown.sleepTimerEndsAtMs)
    }

    @Test fun reconectandoSeSigueViendoLoUltimoYElIndicadorLoDice() {
        val session = RemoteSession("TV del salón", reconnecting = true, player = tv)
        assertEquals("En la TV", displayedPlayer(local, session).current?.title)
        assertEquals("Reconectando con TV del salón…", session.label)
        assertEquals("Sonando en TV del salón", session.copy(reconnecting = false).label)
    }

    @Test fun porDefectoNuncaHaySesion() = runTest {
        assertNull(RemotePlayback.None.session.value)
        assertSame(local, RemotePlayback.None.displayed(flowOf(local)).first())
    }

    @Test fun laPosicionSaleDeLaTvSoloConSesion() = runTest {
        val sessions = MutableStateFlow<RemoteSession?>(null)
        val remote = object : RemotePlayback {
            override val session = sessions
            override fun positionMs() = 42_000L
            override fun skipTo(queueIndex: Int) = Unit
            override fun setVolume(level: Int) = Unit
        }
        val player = mockk<PlayerController>()
        every { player.positionMs() } returns 7_000L
        every { player.positionFlow(any()) } returns flowOf(7_000L)
        assertEquals(7_000L, remote.displayedPositionMs(player))
        assertEquals(listOf(7_000L), remote.displayedPositionFlow(player, 250).take(1).toList())
        sessions.value = RemoteSession("TV", player = tv)
        assertEquals(42_000L, remote.displayedPositionMs(player))
        assertEquals(listOf(42_000L), remote.displayedPositionFlow(player, 250).take(1).toList())
    }
}
