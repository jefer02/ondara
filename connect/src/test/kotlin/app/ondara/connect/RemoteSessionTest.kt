package app.ondara.connect

import app.ondara.connect.RemoteDisplay.frozen
import app.ondara.connect.RemoteDisplay.toPlayerState
import app.ondara.connect.RemoteDisplay.withPlaying
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Track
import app.ondara.core.connect.protocol.Volume
import app.ondara.core.domain.RemoteVolume
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * El reproductor de siempre con la TV (decisión 169), «Este teléfono» (173), el volumen (174) y la vuelta al abrir la
 * app (178): lógica pura, sin red.
 */
class RemoteSessionTest {
    private val tv = TvDevice("0123456789abcdef0123456789abcdef", "TV del dormitorio", "192.168.1.23", 8765, paired = true)
    private fun yt(i: Int) = Track(id = "abcdefghi${i.toString().padStart(2, '0')}", title = "Canción $i", artist = "Artista", artworkUrl = "https://lh3.googleusercontent.com/p$i", durationMs = 200_000)
    private val privateTrack = Track(title = "De mi servidor", artist = "Yo")
    private fun state(
        track: Track? = yt(1),
        upcoming: List<Track> = listOf(yt(2), yt(3)),
        playing: Boolean = true,
        volume: Volume? = Volume(12, 30),
    ) = Event.State(rev = 1, track = track, index = 4, queueSize = 7, playing = playing, positionMs = 60_000, durationMs = 180_000, canNext = true, canPrevious = true, upcoming = upcoming, volume = volume)

    // ---- Conversión (Track.toSong) ----

    @Test fun laColaDeLaTvEmpiezaEnLaActual() {
        val player = state().toPlayerState()
        assertEquals(listOf("abcdefghi01", "abcdefghi02", "abcdefghi03"), player.queue.map { it.id })
        assertEquals(0, player.currentIndex)
        assertTrue(player.isPlaying)
        assertEquals(180_000, player.durationMs)
        assertEquals("Artista", player.current?.artistLine)
        assertEquals("https://lh3.googleusercontent.com/p1", player.current?.thumbnailUrl)
        // Hay filas siguientes: «Siguiente» no depende de que la cola se extienda.
        assertFalse(player.canExtendQueue)
    }

    @Test fun lasPistasSinIdPublicoNoSeTratanComoDeYoutube() {
        val player = state(track = privateTrack, upcoming = listOf(privateTrack)).toPlayerState()
        assertTrue(player.queue.all { it.id.startsWith(RemoteDisplay.PRIVATE_PREFIX) && it.isLocal })
        assertEquals(2, player.queue.map { it.id }.distinct().size)
        assertNull(player.current?.thumbnailUrl)
    }

    @Test fun sinFilasSiguientesPeroConSiguienteLaColaSeExtiende() {
        assertTrue(state(upcoming = emptyList()).toPlayerState().canSkipNext)
    }

    @Test fun nadaSonandoEnLaTvEsUnReproductorVacio() {
        val player = state(track = null, upcoming = emptyList()).toPlayerState()
        assertNull(player.current)
        assertFalse(player.isPlaying)
    }

    @Test fun laSesionSoloExisteConLaTvElegida() {
        val shown = RemoteTv(state(), 60_000, 0)
        assertNull(RemoteDisplay.sessionOf(PhoneConnectState.Idle, shown))
        assertNull(RemoteDisplay.sessionOf(PhoneConnectState.Connecting(tv), shown))
        assertNull(RemoteDisplay.sessionOf(PhoneConnectState.Failed(tv, "x"), shown))
        val session = RemoteDisplay.sessionOf(PhoneConnectState.Connected(tv), shown)!!
        assertEquals("Sonando en TV del dormitorio", session.label)
        assertEquals(RemoteVolume(12, 30), session.volume)
        val reconnecting = RemoteDisplay.sessionOf(PhoneConnectState.Connecting(tv, reconnecting = true), shown.frozen(5_000))!!
        assertTrue(reconnecting.reconnecting)
        assertTrue(reconnecting.player!!.isBuffering)
        assertFalse(reconnecting.player!!.isPlaying)
        // Sin estado aún: sesión sin reproductor (la interfaz no inventa nada).
        assertNull(RemoteDisplay.sessionOf(PhoneConnectState.Connected(tv), null)!!.player)
    }

    @Test fun duranteLaReconexionLaPosicionQuedaQuieta() {
        val frozen = RemoteTv(state(), 60_000, 1_000).frozen(3_000)
        assertEquals(62_000, frozen.positionNow(3_000))
        assertEquals(62_000, frozen.positionNow(60_000))
    }

    @Test fun playPausaOptimistaSinSaltosDePosicion() {
        val paused = RemoteTv(state(playing = false), 60_000, 1_000)
        val playing = paused.withPlaying(true, 5_000)
        assertTrue(playing.state.playing)
        assertEquals(60_000, playing.positionNow(5_000))
        assertEquals(61_000, playing.positionNow(6_000))
        val again = playing.withPlaying(false, 8_000)
        assertFalse(again.state.playing)
        assertEquals(63_000, again.positionNow(20_000))
        // Sin nada sonando no se inventa un «sonando».
        val empty = RemoteTv(state(track = null, upcoming = emptyList(), playing = false), 0, 0)
        assertFalse(empty.withPlaying(true, 1_000).state.playing)
    }

    // ---- Volumen ----

    @Test fun volumenFijoNoSeEnsenaNiSeManda() {
        val fixed = Volume(10, 30, fixed = true)
        assertNull(RemoteDisplay.sessionOf(PhoneConnectState.Connected(tv), RemoteTv(state(volume = fixed), 0, 0))!!.volume)
        assertNull(RemoteDisplay.volumeTarget(fixed, 11))
    }

    @Test fun volumenDentroDeSuRango() {
        val volume = Volume(12, 30)
        assertEquals(13, RemoteDisplay.volumeTarget(volume, 13))
        assertEquals(30, RemoteDisplay.volumeTarget(volume, 99))
        assertEquals(0, RemoteDisplay.volumeTarget(volume, -4))
        assertNull(RemoteDisplay.volumeTarget(volume, 12))
        assertNull(RemoteDisplay.volumeTarget(Volume(0, 0), 1))
    }

    // ---- «Este teléfono» ----

    @Test fun recuperarLaMusicaConservaPosicionYPausa() {
        val back = TakeBack.of(state(playing = false), 61_500)!!
        assertEquals(listOf("abcdefghi01", "abcdefghi02", "abcdefghi03"), back.songs.map { it.id })
        assertEquals(0, back.startIndex)
        assertEquals(61_500, back.positionMs)
        assertFalse(back.playing)
        assertTrue(TakeBack.of(state(playing = true), 0)!!.playing)
        assertTrue(TakeBack.of(state(playing = false).copy(buffering = true), 0)!!.playing)
    }

    @Test fun recuperarSoloConIdsPublicos() {
        val back = TakeBack.of(state(track = privateTrack, upcoming = listOf(yt(2), privateTrack, yt(3))), 61_500)!!
        assertEquals(listOf("abcdefghi02", "abcdefghi03"), back.songs.map { it.id })
        // La actual no viaja: se empieza la siguiente desde el principio.
        assertEquals(0, back.positionMs)
        assertNull(TakeBack.of(state(track = privateTrack, upcoming = listOf(privateTrack)), 1_000))
        assertNull(TakeBack.of(state(track = null, upcoming = emptyList()), 0))
        assertNull(TakeBack.of(null, 0))
    }

    // ---- Recuperar el control al abrir la app ----

    @Test fun alAbrirSoloSeAdoptaSiLaTvSuenaYElTelefonoCalla() {
        assertTrue(ResumePolicy.adopt(state(playing = true), phonePlaying = false))
        assertTrue(ResumePolicy.adopt(state(playing = false).copy(buffering = true), phonePlaying = false))
        assertFalse(ResumePolicy.adopt(state(playing = false), phonePlaying = false))
        assertFalse(ResumePolicy.adopt(state(track = null, upcoming = emptyList()), phonePlaying = false))
        assertFalse(ResumePolicy.adopt(state(playing = true), phonePlaying = true))
    }

    @Test fun cuandoProbar() {
        val id = tv.id
        assertTrue(ResumePolicy.shouldTry(PhoneConnectState.Idle, id, phonePlaying = false))
        assertFalse(ResumePolicy.shouldTry(PhoneConnectState.Idle, null, phonePlaying = false))
        assertFalse(ResumePolicy.shouldTry(PhoneConnectState.Idle, id, phonePlaying = true))
        assertFalse(ResumePolicy.shouldTry(PhoneConnectState.Connected(tv), id, phonePlaying = false))
        // Tras un corte con esa TV sí; tras un código equivocado o con otra TV, no.
        assertTrue(ResumePolicy.shouldTry(PhoneConnectState.Failed(tv, "x", lost = true), id, phonePlaying = false))
        assertFalse(ResumePolicy.shouldTry(PhoneConnectState.Failed(tv, "x", canPair = true), id, phonePlaying = false))
        assertFalse(ResumePolicy.shouldTry(PhoneConnectState.Failed(tv.copy(id = "f".repeat(32)), "x", lost = true), id, phonePlaying = false))
    }

    @Test fun losReintentosEsperanCadaVezMasHastaDosMinutos() {
        val waits = (0..7).map(ResumePolicy::retryDelayMs)
        assertEquals(listOf(15_000L, 30_000L, 60_000L, 120_000L, 120_000L, 120_000L, 120_000L, 120_000L), waits)
    }
}
