package app.ondara.connect

import app.ondara.core.connect.protocol.ConnectJson
import app.ondara.core.connect.protocol.Decoded
import app.ondara.core.connect.protocol.Event
import app.ondara.core.connect.protocol.Limits
import app.ondara.core.model.AlbumRef
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Lo que sale del aparato: solo ids públicos de YouTube y portadas permitidas. */
class ConnectTracksTest {
    private fun youtube(i: Int) = Song(
        id = "abcdefghi${i.toString().padStart(2, '0')}",
        title = "Canción $i",
        artists = listOf(ArtistRef("UC1", "Artista")),
        album = AlbumRef("MPREb_1", "Álbum"),
        durationSec = 200,
        thumbnailUrl = "https://lh3.googleusercontent.com/portada$i=w544-h544",
    )

    private val local = Song(id = "local:content%3A%2F%2Fmedia%2F1", title = "Del teléfono", thumbnailUrl = "content://media/external/audio/albumart/1")
    private val server = Song(id = "srv.jellyfin.42", title = "De mi servidor", thumbnailUrl = "https://192.168.1.5:8920/Items/42/Images/Primary?api_key=SECRETO")

    @Test fun cancionesPublicas() {
        val track = youtube(1).publicTrack()!!
        assertEquals("abcdefghi01", track.id)
        assertEquals("Artista", track.artist)
        assertEquals(200_000, track.durationMs)
        assertTrue(track.artworkUrl!!.startsWith("https://lh3.googleusercontent.com/"))
    }

    @Test fun nadaLocalNiDeServidoresSaleConIdOPortada() {
        assertNull(local.publicTrack())
        assertNull(server.publicTrack())
        val shown = server.displayTrack()
        assertNull(shown.id)
        assertNull(shown.artworkUrl)
        assertEquals("De mi servidor", shown.title)
        assertNull(local.displayTrack().artworkUrl)
        // El estado con esas pistas sigue siendo válido para el otro lado.
        val state = Event.State(1, track = shown, upcoming = listOf(local.displayTrack(), youtube(2).displayTrack()))
        assertTrue(ConnectJson.decodeEvent(ConnectJson.encode(state)) is Decoded.Ok)
    }

    @Test fun textosLargosOConControlesSeLimpian() {
        val song = youtube(3).copy(title = "a\u0000b".repeat(200), artists = listOf(ArtistRef(null, "x\ny")))
        val track = song.displayTrack()
        assertEquals(Limits.TITLE_CHARS, track.title.length)
        assertEquals("xy", track.artist)
    }

    @Test fun transferenciaSoloConLoPublico() {
        val queue = listOf(youtube(0), local, youtube(1), server, youtube(2))
        val transfer = PhoneConnect.transferOf(queue, currentIndex = 2, positionMs = 42_000)!!
        assertEquals(listOf("abcdefghi00", "abcdefghi01", "abcdefghi02"), transfer.items.map { it.id })
        assertEquals(1, transfer.index)
        assertEquals(42_000, transfer.positionMs)
        assertTrue(ConnectJson.decodeCommand(ConnectJson.encode(transfer)) is Decoded.Ok)
    }

    @Test fun siLaActualEsLocalEmpiezaPorLaSiguientePublica() {
        val transfer = PhoneConnect.transferOf(listOf(youtube(0), local, youtube(1)), currentIndex = 1, positionMs = 42_000)!!
        assertEquals(1, transfer.index)
        assertEquals("abcdefghi01", transfer.items[transfer.index].id)
        assertEquals(0, transfer.positionMs)
        assertNull(PhoneConnect.transferOf(listOf(local, server), 0, 0))
        assertNull(PhoneConnect.transferOf(emptyList(), 0, 0))
    }

    @Test fun colasLargasSeRecortanAlrededorDeLaActual() {
        val queue = List(500) { youtube(it % 100) }
        val transfer = PhoneConnect.transferOf(queue, currentIndex = 300, positionMs = 0)!!
        assertEquals(Limits.TRANSFER_ITEMS, transfer.items.size)
        assertEquals(10, transfer.index)
        val start = PhoneConnect.transferOf(queue, currentIndex = 3, positionMs = 0)!!
        assertEquals(3, start.index)
    }

    @Test fun pistaRecibidaACancion() {
        val song = youtube(4).publicTrack()!!.toSong()
        assertEquals("abcdefghi04", song.id)
        assertEquals("Artista", song.artistLine)
        assertEquals(200, song.durationSec)
    }
}
