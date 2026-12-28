package app.ondara.connect

import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.ConnectJson
import app.ondara.core.connect.protocol.Decoded
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.domain.PlaybackAction
import app.ondara.core.domain.PlaybackRedirect
import app.ondara.core.domain.PlaybackRedirectSlot
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.Song
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** El gancho que manda al televisor lo que se toca en el teléfono (decisiones 163–165). */
class ConnectRedirectTest {
    private fun youtube(i: Int) = Song(
        id = "abcdefghi${i.toString().padStart(2, '0')}",
        title = "Canción $i",
        artists = listOf(ArtistRef("UC1", "Artista")),
        durationSec = 200,
        thumbnailUrl = "https://lh3.googleusercontent.com/portada$i=w544-h544",
    )

    private val local = Song(id = "local:content%3A%2F%2Fmedia%2F1", title = "Del teléfono")
    private val server = Song(id = "srv.jellyfin.42", title = "De mi servidor", thumbnailUrl = "https://192.168.1.5:8920/x?api_key=SECRETO")
    private val tv = TvDevice("0123456789abcdef0123456789abcdef", "TV del dormitorio", "192.168.1.20", 47_810, paired = true)
    private val playingOnTv = Event.State(1, youtube(50).displayTrack(), index = 0, queueSize = 1, playing = true, durationMs = 200_000)

    /** Redirección con un televisor simulado: guarda lo que se manda y los avisos. */
    private inner class Harness(
        var session: PhoneConnectState = PhoneConnectState.Connected(tv),
        var remote: Event.State? = playingOnTv,
        var version: Int = 2,
        var online: Boolean = true,
    ) {
        val sent = mutableListOf<Command>()
        val notices = mutableListOf<String>()
        val redirect = ConnectRedirector(
            session = { session },
            remote = { remote },
            remotePositionMs = { 30_000 },
            tvVersion = { version },
            send = { command -> online.also { if (it) sent += command } },
            notify = { notices += it },
            random = Random(7),
        )

        fun run(action: PlaybackAction) = redirect.redirect(action)
    }

    private fun plan(action: PlaybackAction, tv: Event.State? = playingOnTv, version: Int = 2) =
        ConnectRedirectPlanner.plan(action, tv, version, 30_000, Random(7))

    @Test fun sinTelevisorNadaSeRedirige() {
        assertFalse(PlaybackRedirect.None.redirect(PlaybackAction.Next))
        assertFalse(PlaybackRedirectSlot().redirect(PlaybackAction.Play(listOf(youtube(1)))))
        for (state in listOf(
            PhoneConnectState.Idle,
            PhoneConnectState.Connecting(tv),
            PhoneConnectState.AwaitingCode(tv, 0),
            PhoneConnectState.Failed(tv, "x"),
        )) {
            val harness = Harness(session = state)
            for (action in listOf(PlaybackAction.Play(listOf(youtube(1))), PlaybackAction.SetPlaying(null), PlaybackAction.LocalStarted)) {
                assertFalse(harness.run(action), "$state $action")
            }
            assertTrue(harness.sent.isEmpty())
            assertTrue(harness.notices.isEmpty())
        }
    }

    @Test fun conectadoTodoVaAlTelevisor() {
        val harness = Harness()
        val results = listOf(youtube(0), youtube(1), youtube(2))
        assertTrue(harness.run(PlaybackAction.Play(results, startIndex = 1)))
        val transfer = harness.sent.single() as Command.Transfer
        assertEquals(results.map { it.id }, transfer.items.map { it.id })
        assertEquals(1, transfer.index)
        assertEquals(0, transfer.positionMs)
        assertTrue(transfer.playing)
        assertTrue(harness.notices.isEmpty())
        // Con la slot instalada, el reproductor ve la misma respuesta.
        val slot = PlaybackRedirectSlot().apply { current = harness.redirect }
        assertTrue(slot.redirect(PlaybackAction.Next))
        assertEquals(Command.Next(0), harness.sent.last())
    }

    @Test fun reconectandoSigueYendoAlTelevisorYAvisa() {
        val harness = Harness(session = PhoneConnectState.Connecting(tv, reconnecting = true), remote = null, online = false)
        assertTrue(harness.run(PlaybackAction.Play(listOf(youtube(1)))))
        assertEquals(listOf("Reconectando con TV del dormitorio…"), harness.notices)
        // Conectado pero con la orden sin salir: se avisa, y tampoco suena en el teléfono.
        val offline = Harness(online = false)
        assertTrue(offline.run(PlaybackAction.Next))
        assertEquals(listOf("No se pudo enviar la orden a TV del dormitorio."), offline.notices)
    }

    @Test fun cancionesQueNoPuedenSalirDelTelefono() {
        val harness = Harness()
        for (song in listOf(local, server)) {
            assertTrue(harness.run(PlaybackAction.Play(listOf(youtube(1), song), startIndex = 1)))
            assertTrue(harness.run(PlaybackAction.Play(listOf(song), radio = true)))
            assertTrue(harness.run(PlaybackAction.PlayNext(song)))
        }
        assertTrue(harness.run(PlaybackAction.AddToQueue(listOf(local, server))))
        assertTrue(harness.run(PlaybackAction.Play(listOf(local, server), shuffle = true)))
        // Nada salió (ni ids ni portadas con tokens) y cada intento se explicó.
        assertTrue(harness.sent.isEmpty())
        assertEquals(ConnectRedirectPlanner.LOCAL_ONLY, harness.notices.first())
        assertEquals(ConnectRedirectPlanner.LOCAL_ONLY_MANY, harness.notices.last())
        assertEquals(8, harness.notices.size)
    }

    @Test fun lasNoPublicasSeSaltanSiLaTocadaPuedeIr() {
        val transfer = (plan(PlaybackAction.Play(listOf(local, youtube(1), server, youtube(2)), startIndex = 1)) as RedirectPlan.Send).command as Command.Transfer
        assertEquals(listOf("abcdefghi01", "abcdefghi02"), transfer.items.map { it.id })
        assertEquals(0, transfer.index)
        assertTrue(ConnectJson.decodeCommand(ConnectJson.encode(transfer)) is Decoded.Ok)
        val added = plan(PlaybackAction.AddToQueue(listOf(youtube(3), local))) as RedirectPlan.Send
        assertEquals(Command.QueueAdd(0, listOf(youtube(3).publicTrack()!!)), added.command)
        assertEquals(ConnectRedirectPlanner.SOME_LEFT_OUT, added.notice)
    }

    @Test fun aleatorioYRadio() {
        val songs = List(150) { youtube(it % 100) } + local
        val shuffled = (plan(PlaybackAction.Play(songs, shuffle = true)) as RedirectPlan.Send)
        val transfer = shuffled.command as Command.Transfer
        assertEquals(Limits.TRANSFER_ITEMS, transfer.items.size)
        assertEquals(0, transfer.index)
        assertEquals(ConnectRedirectPlanner.SOME_LEFT_OUT, shuffled.notice)
        // Aleatorio desde una fila: la tocada va primero.
        val fromRow = (plan(PlaybackAction.Play(songs.take(20), startIndex = 7, shuffle = true, keepFirst = true)) as RedirectPlan.Send).command as Command.Transfer
        assertEquals(youtube(7).id, fromRow.items.first().id)
        assertEquals(20, fromRow.items.size)
        assertEquals(songs.take(20).map { it.id }.toSet(), fromRow.items.map { it.id }.toSet())
        val radio = (plan(PlaybackAction.Play(listOf(youtube(4)), radio = true)) as RedirectPlan.Send).command
        assertEquals(Command.Transfer(0, listOf(youtube(4).publicTrack()!!), 0, 0, radio = true), radio)
    }

    @Test fun colaYAContinuacion() {
        assertEquals(Command.QueueNext(0, listOf(youtube(1).publicTrack()!!)), (plan(PlaybackAction.PlayNext(youtube(1))) as RedirectPlan.Send).command)
        val many = List(130) { youtube(it % 100) }
        val add = (plan(PlaybackAction.AddToQueue(many)) as RedirectPlan.Send).command as Command.QueueAdd
        assertEquals(Limits.TRANSFER_ITEMS, add.items.size)
        // Una TV v1 no entiende las órdenes de cola: con algo sonando se avisa; sin nada, empieza la cola.
        assertEquals(RedirectPlan.Refuse(ConnectRedirectPlanner.UPDATE_TV), plan(PlaybackAction.PlayNext(youtube(1)), version = 1))
        val empty = Event.State(2)
        assertEquals(
            Command.Transfer(0, listOf(youtube(1).publicTrack()!!), 0, 0),
            (plan(PlaybackAction.AddToQueue(listOf(youtube(1))), tv = empty, version = 1) as RedirectPlan.Send).command,
        )
    }

    @Test fun transporteSegunElEstadoDeLaTv() {
        assertEquals(Command.Pause(0), (plan(PlaybackAction.SetPlaying(null)) as RedirectPlan.Send).command)
        assertEquals(Command.Play(0), (plan(PlaybackAction.SetPlaying(null), tv = playingOnTv.copy(playing = false)) as RedirectPlan.Send).command)
        assertEquals(Command.Pause(0), (plan(PlaybackAction.SetPlaying(null), tv = playingOnTv.copy(playing = false, buffering = true)) as RedirectPlan.Send).command)
        assertEquals(Command.Play(0), (plan(PlaybackAction.SetPlaying(true)) as RedirectPlan.Send).command)
        assertEquals(Command.Previous(0), (plan(PlaybackAction.Previous) as RedirectPlan.Send).command)
        assertEquals(Command.Play(0), (plan(PlaybackAction.LocalStarted) as RedirectPlan.Send).command)
        // Buscar: relativo a la posición extrapolada de la TV y dentro de la duración.
        assertEquals(Command.Seek(0, 40_000), (plan(PlaybackAction.SeekBy(10_000)) as RedirectPlan.Send).command)
        assertEquals(Command.Seek(0, 0), (plan(PlaybackAction.SeekBy(-60_000)) as RedirectPlan.Send).command)
        assertEquals(Command.Seek(0, 200_000), (plan(PlaybackAction.SeekBy(Long.MAX_VALUE)) as RedirectPlan.Send).command)
        assertEquals(Command.Seek(0, 200_000), (plan(PlaybackAction.Seek(999_999)) as RedirectPlan.Send).command)
        assertEquals(RedirectPlan.Ignore, plan(PlaybackAction.Play(emptyList())))
    }

    @Test fun alConectarSeTransfiereUnaSolaVez() {
        val once = TransferOnConnect()
        assertFalse(once.consume())
        once.arm()
        assertTrue(once.consume())
        // La reconexión automática de la misma sesión vuelve a autenticarse sin pasar la cola otra vez.
        assertFalse(once.consume())
        once.arm()
        once.disarm()
        assertFalse(once.consume())
    }

    @Test fun queSePasaAlConectar() {
        val queue = listOf(youtube(0), youtube(1), local)
        val playing = ConnectStart.of(queue, currentIndex = 1, positionMs = 42_000, playing = true) as ConnectStart.Transfer
        assertEquals(1, playing.command.index)
        assertEquals(42_000, playing.command.positionMs)
        assertTrue(playing.command.playing)
        // En pausa, la TV queda igual: misma canción y posición, en pausa.
        assertFalse((ConnectStart.of(queue, 1, 42_000, playing = false) as ConnectStart.Transfer).command.playing)
        assertEquals(ConnectStart.Adopt, ConnectStart.of(emptyList(), -1, 0, playing = false))
        assertEquals(ConnectStart.AdoptLocalOnly(ConnectStart.LOCAL_ONLY), ConnectStart.of(listOf(local, server), 0, 5_000, playing = true))
    }

    @Test fun estadoCombinadoParaLaInterfaz() {
        assertNull(TvNowPlaying.of(PhoneConnectState.Idle, null))
        assertNull(TvNowPlaying.of(PhoneConnectState.Connecting(tv), null))
        assertNull(TvNowPlaying.of(PhoneConnectState.AwaitingCode(tv, 0), null))
        val remote = RemoteTv(playingOnTv.copy(positionMs = 50_000), positionMs = 50_000, positionAtMs = 1_000)
        val now = TvNowPlaying.of(PhoneConnectState.Connected(tv), remote)!!
        assertEquals("Sonando en TV del dormitorio", now.label)
        assertEquals("Canción 50", now.track?.title)
        assertTrue(now.playing)
        assertTrue(now.received)
        // Progreso en vivo: la posición avanza con el reloj mientras suena.
        assertEquals(60_000, now.positionMs(11_000))
        assertEquals(0.3f, now.progress(11_000), 0.001f)
        val paused = TvNowPlaying.of(PhoneConnectState.Connected(tv), remote.copy(state = remote.state.copy(playing = false)))!!
        assertFalse(paused.playing)
        assertEquals(50_000, paused.positionMs(99_000))
        // Reconectando: sigue siendo el televisor, pero sin inventar el estado viejo.
        val reconnecting = TvNowPlaying.of(PhoneConnectState.Connecting(tv, reconnecting = true), remote)!!
        assertEquals("Reconectando con TV del dormitorio…", reconnecting.label)
        assertFalse(reconnecting.received)
        assertNull(reconnecting.track)
        assertEquals(0f, reconnecting.progress(11_000))
        // Sin estado aún: nada sonando, no se inventa.
        val waiting = TvNowPlaying.of(PhoneConnectState.Connected(tv), null)!!
        assertFalse(waiting.playing)
        assertFalse(waiting.received)
    }
}
