package app.ondara.core.connect

import app.ondara.core.connect.protocol.Command
import app.ondara.core.connect.protocol.ConnectJson
import app.ondara.core.connect.protocol.Decoded
import app.ondara.core.connect.protocol.ErrorCode
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Handshake
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.connect.protocol.MediaKind
import app.ondara.core.connect.protocol.PairingGuard
import app.ondara.core.connect.protocol.Protocol
import app.ondara.core.connect.protocol.PublicIds
import app.ondara.core.connect.protocol.Track
import app.ondara.core.connect.protocol.Volume
import app.ondara.core.connect.protocol.cleanDeviceName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProtocolTest {
    private val song = Track("dQw4w9WgXcQ", "Canción", "Artista", "Álbum", "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", 213_000)

    private fun rejected(text: String) = (ConnectJson.decodeCommand(text) as? Decoded.Rejected)?.code

    @Test fun idaYVueltaDeOrdenes() {
        val commands = listOf(
            Command.Play(1), Command.Pause(2), Command.Next(3), Command.Previous(4), Command.SkipTo(5, 7), Command.Seek(6, 90_000),
            Command.SetVolume(7, 30), Command.PlayMedia(8, MediaKind.ALBUM, "MPREb_abc123"), Command.PlayMedia(9, MediaKind.SONG, song.id!!, song),
            Command.Transfer(10, listOf(song, song.copy(id = "abcdefghijk")), 1, 5_000), Command.SearchText(11, "rosalía"), Command.StateRequest(12),
            Command.Transfer(13, listOf(song), 0, 0, radio = true), Command.QueueAdd(14, listOf(song)), Command.QueueNext(15, listOf(song, song)),
        )
        commands.forEach { command ->
            val text = ConnectJson.encode(command)
            assertEquals(Decoded.Ok(command), ConnectJson.decodeCommand(text), text)
        }
        assertEquals("""{"t":"play","ref":1}""", ConnectJson.encode(Command.Play(1)))
        assertEquals("""{"t":"play_media","ref":8,"kind":"album","id":"MPREb_abc123"}""", ConnectJson.encode(Command.PlayMedia(8, MediaKind.ALBUM, "MPREb_abc123")))
    }

    @Test fun idaYVueltaDeEventosYSaludo() {
        val state = Event.State(3, song, 0, 12, playing = true, positionMs = 1_000, durationMs = 213_000, canNext = true, upcoming = listOf(song), lyrics = true, volume = Volume(12, 15))
        assertEquals(Decoded.Ok(state), ConnectJson.decodeEvent(ConnectJson.encode(state)))
        val hello = Handshake.Hello(1, 1, "0123456789abcdef0123456789abcdef", "Sala", "A".repeat(43) + "=")
        assertEquals(Decoded.Ok(hello), ConnectJson.decodeHandshake(ConnectJson.encode(hello)))
        assertEquals(Decoded.Ok(Handshake.PairOk), ConnectJson.decodeHandshake("""{"t":"pair_ok"}"""))
    }

    @Test fun tiposDesconocidosYJsonRoto() {
        assertEquals(ErrorCode.UNKNOWN_TYPE, rejected("""{"t":"format_disk","ref":1}"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"ref":1}"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":1,"ref":1}"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""["play"]"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":"play","ref":1"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":"seek","ref":1,"positionMs":"diez"}"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":"seek","ref":1}"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("[".repeat(50_000)))
        // Un tipo de otra fase tampoco vale: un saludo no es una orden.
        assertEquals(ErrorCode.UNKNOWN_TYPE, rejected("""{"t":"auth_ok","proof":"x"}"""))
        // Campos nuevos de versiones menores se ignoran.
        assertEquals(Decoded.Ok(Command.Play(1)), ConnectJson.decodeCommand("""{"t":"play","ref":1,"extra":true}"""))
    }

    @Test fun rangos() {
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"play","ref":-1}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"seek","ref":1,"positionMs":-5}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"seek","ref":1,"positionMs":${Limits.MAX_POSITION_MS + 1}}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"skip_to","ref":1,"index":10000}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"volume","ref":1,"level":101}"""))
        assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":"volume","ref":1,"level":1e99}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"search_text","ref":1,"text":"   "}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"search_text","ref":1,"text":"a\u0007b"}"""))
        assertEquals(ErrorCode.INVALID, rejected("""{"t":"search_text","ref":1,"text":"${"a".repeat(Limits.SEARCH_CHARS + 1)}"}"""))
    }

    @Test fun soloIdsPublicos() {
        fun media(kind: MediaKind, id: String) = ConnectJson.decodeCommand(ConnectJson.encode(Command.PlayMedia(1, kind, id)))
        assertTrue(media(MediaKind.SONG, "dQw4w9WgXcQ") is Decoded.Ok)
        assertTrue(media(MediaKind.PLAYLIST, "PLx0sYbCqOb8TBPRdmBHs5Iftvv9TPboYG") is Decoded.Ok)
        for (bad in listOf("local:content%3A%2F%2Fmedia", "srv.jellyfin.123", "dQw4w9WgXc", "dQw4w9WgXcQQ", "../../etc", "")) {
            assertTrue(media(MediaKind.SONG, bad) is Decoded.Rejected, bad)
        }
        assertTrue(media(MediaKind.ALBUM, "PL123") is Decoded.Rejected)
        assertTrue(media(MediaKind.PLAYLIST, "local:x") is Decoded.Rejected)
        // La pista que acompaña a la canción debe ser la misma.
        val other = Command.PlayMedia(1, MediaKind.SONG, "dQw4w9WgXcQ", song.copy(id = "abcdefghijk"))
        assertTrue(ConnectJson.decodeCommand(ConnectJson.encode(other)) is Decoded.Rejected)
    }

    @Test fun portadasPermitidas() {
        assertTrue(PublicIds.isArtworkUrl("https://lh3.googleusercontent.com/abc=w544-h544"))
        assertTrue(PublicIds.isArtworkUrl("https://i.ytimg.com/vi/x/hq.jpg"))
        assertTrue(PublicIds.isArtworkUrl("https://yt3.ggpht.com/a"))
        assertTrue(PublicIds.isArtworkUrl("https://i.scdn.co/image/ab67"))
        for (bad in listOf(
            "http://i.ytimg.com/vi/x.jpg", "https://192.168.1.10:8096/Items/1/Images/Primary?api_key=secreto",
            "https://user:pass@i.ytimg.com/x", "https://i.ytimg.com.evil.example/x", "https://evilytimg.com/x",
            "https://i.ytimg.com:8443/x", "file:///sdcard/a.jpg", "content://media/1", "javascript:alert(1)",
            "https://i.ytimg.com/" + "a".repeat(Limits.URL_CHARS),
        )) {
            assertFalse(PublicIds.isArtworkUrl(bad), bad)
        }
    }

    @Test fun transferencias() {
        fun transfer(items: List<Track>, index: Int = 0) = ConnectJson.decodeCommand(ConnectJson.encode(Command.Transfer(1, items, index, 0)))
        assertTrue(transfer(List(Limits.TRANSFER_ITEMS) { song }) is Decoded.Ok)
        assertTrue(transfer(List(Limits.TRANSFER_ITEMS + 1) { song }) is Decoded.Rejected)
        assertTrue(transfer(emptyList()) is Decoded.Rejected)
        assertTrue(transfer(listOf(song), index = 1) is Decoded.Rejected)
        assertTrue(transfer(listOf(song.copy(id = null))) is Decoded.Rejected)
        assertTrue(transfer(listOf(song.copy(artworkUrl = "https://10.0.0.2/a.jpg"))) is Decoded.Rejected)
        assertTrue(transfer(listOf(song.copy(title = "x".repeat(Limits.TITLE_CHARS + 1)))) is Decoded.Rejected)
        // Una cola de 100 pistas con textos al máximo cabe en un mensaje de sesión.
        val worst = Track("dQw4w9WgXcQ", "ñ".repeat(Limits.TITLE_CHARS), "ñ".repeat(Limits.TITLE_CHARS), null, "https://i.ytimg.com/" + "a".repeat(Limits.URL_CHARS - 20), Limits.MAX_POSITION_MS)
        assertTrue(ConnectJson.encode(Command.Transfer(Int.MAX_VALUE, List(Limits.TRANSFER_ITEMS) { worst }, 99, 0)).toByteArray().size < Limits.SESSION_BYTES)
    }

    @Test fun ordenesDeColaV2() {
        // Versión: la 2 añade órdenes de cola; las TV y teléfonos v1 siguen entendiéndose con los v2.
        assertEquals(2, Protocol.VERSION)
        assertEquals(1, Protocol.MIN_VERSION)
        assertTrue(Protocol.QUEUE_VERSION in Protocol.MIN_VERSION + 1..Protocol.VERSION)
        assertEquals(
            """{"t":"queue_add","ref":3,"items":[{"id":"dQw4w9WgXcQ","title":"Canción","artist":"","durationMs":0,"video":false}]}""",
            ConnectJson.encode(Command.QueueAdd(3, listOf(Track("dQw4w9WgXcQ", "Canción")))),
        )
        for (type in listOf("queue_add", "queue_next")) {
            fun queue(items: List<Track>) = ConnectJson.decodeCommand(
                ConnectJson.encode(if (type == "queue_add") Command.QueueAdd(1, items) else Command.QueueNext(1, items)),
            )
            assertTrue(queue(listOf(song)) is Decoded.Ok, type)
            assertTrue(queue(List(Limits.TRANSFER_ITEMS) { song }) is Decoded.Ok, type)
            assertTrue(queue(List(Limits.TRANSFER_ITEMS + 1) { song }) is Decoded.Rejected, type)
            assertTrue(queue(emptyList()) is Decoded.Rejected, type)
            // Sin id público no se puede reproducir en la TV (local o de un servidor propio).
            assertTrue(queue(listOf(song.copy(id = null))) is Decoded.Rejected, type)
            assertTrue(queue(listOf(song.copy(artworkUrl = "https://192.168.1.5/a.jpg?api_key=x"))) is Decoded.Rejected, type)
            assertTrue(queue(listOf(song.copy(title = "a\u0000b"))) is Decoded.Rejected, type)
            assertEquals(ErrorCode.INVALID, rejected("""{"t":"$type","ref":-1,"items":[{"id":"dQw4w9WgXcQ","title":"x"}]}"""))
            assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":"$type","ref":1,"items":"dQw4w9WgXcQ"}"""))
            assertEquals(ErrorCode.BAD_MESSAGE, rejected("""{"t":"$type","ref":1}"""))
            assertEquals(ErrorCode.INVALID, rejected("""{"t":"$type","ref":1,"items":[{"id":"local:1","title":"x"}]}"""))
        }
        // La radio solo arranca desde una pista.
        assertTrue(ConnectJson.decodeCommand(ConnectJson.encode(Command.Transfer(1, listOf(song, song), 0, 0, radio = true))) is Decoded.Rejected)
        // Un teléfono v1 no manda `radio`: vale como falso.
        assertEquals(
            Decoded.Ok(Command.Transfer(1, listOf(Track("dQw4w9WgXcQ", "x")), 0, 0)),
            ConnectJson.decodeCommand("""{"t":"transfer","ref":1,"items":[{"id":"dQw4w9WgXcQ","title":"x"}],"index":0,"positionMs":0}"""),
        )
    }

    @Test fun estadoDeLaTv() {
        fun event(state: Event.State) = ConnectJson.decodeEvent(ConnectJson.encode(state))
        assertTrue(event(Event.State(0)) is Decoded.Ok)
        assertTrue(event(Event.State(0, upcoming = List(Limits.UPCOMING_ITEMS + 1) { song })) is Decoded.Rejected)
        assertTrue(event(Event.State(0, volume = Volume(16, 15))) is Decoded.Rejected)
        assertTrue(event(Event.State(0, index = -2)) is Decoded.Rejected)
        // Una pista de un servidor propio viaja sin id ni portada.
        assertTrue(event(Event.State(0, track = Track(null, "De mi servidor"))) is Decoded.Ok)
    }

    @Test fun saludoYEmparejamiento() {
        fun hs(text: String) = ConnectJson.decodeHandshake(text)
        assertTrue(hs("""{"t":"pair_request","v":1,"id":"0123456789ABCDEF0123456789abcdef","name":"Mi teléfono"}""") is Decoded.Rejected)
        assertTrue(hs("""{"t":"pair_request","v":1,"id":"0123456789abcdef0123456789abcdef","name":""}""") is Decoded.Rejected)
        assertTrue(hs("""{"t":"pair_request","v":1,"id":"0123456789abcdef0123456789abcdef","name":"${"a".repeat(41)}"}""") is Decoded.Rejected)
        assertTrue(hs("""{"t":"pair_spake","msg":"AAAA"}""") is Decoded.Rejected)
        assertTrue(hs("""{"t":"pair_confirm","confirm":"no es base64!"}""") is Decoded.Rejected)
        assertTrue(hs("""{"t":"error","code":"locked","retryAfterMs":30000}""") is Decoded.Ok)
        assertTrue(hs("""{"t":"error","code":"<script>"}""") is Decoded.Rejected)
        assertEquals("Mi TV", cleanDeviceName("  Mi\u0000 TV\n", "x"))
        assertEquals("x", cleanDeviceName("\u0001", "x"))
    }

    @Test fun limiteDeIntentos() {
        var now = 0L
        val guard = PairingGuard { now }
        repeat(4) { guard.failure() }
        assertEquals(0, guard.retryAfterMs())
        guard.failure()
        assertEquals(30_000, guard.retryAfterMs())
        now += 30_000
        assertEquals(0, guard.retryAfterMs())
        repeat(5) { guard.failure() }
        assertEquals(60_000, guard.retryAfterMs())
        now += 60_000
        repeat(5 * 20) { guard.failure() }
        assertEquals(PairingGuard.MAX_LOCK_MS, guard.retryAfterMs())
        guard.success()
        assertEquals(0, guard.retryAfterMs())
        repeat(5) { guard.failure() }
        assertEquals(30_000, guard.retryAfterMs())
    }
}
