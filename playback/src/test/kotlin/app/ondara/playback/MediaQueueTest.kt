package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.ondara.core.domain.BuildFlowQueueUseCase
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.model.Song
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
class MediaQueueTest {
    private val tracks = listOf(Song("a", "A"), Song("b", "B"), Song("a", "Otra A"), Song("c", "C"))
    private val queue = MediaQueue(Random(170))

    @Test
    fun `Media3 recibe una sola cola ya barajada antes de preparar y reproducir`() = withEngine { player ->
        val items = tracks.map(Song::queueItem)
        var last: String? = null
        player.shuffleModeEnabled = true
        repeat(12) {
            player.calls.clear()
            queue.start(player, items, null, true) { player.calls.add("toque-$it") }
            val id = player.currentMediaItem!!.mediaId
            assertNotEquals(last, id)
            last = id
            assertEquals(listOf("toque-$id", "cola-$id", "preparar-$id", "play-$id"), player.calls)
            assertFalse(player.shuffleModeEnabled)
            assertEquals(0, player.currentMediaItemIndex)
            assertEquals(tracks.toSet(), player.songs().toSet())
        }
        queue.start(player, items, 2, false) {}
        assertEquals(2, player.currentMediaItemIndex)
        assertEquals(tracks, player.songs())
    }

    @Test
    fun `activar y restaurar mantiene la segunda aparición con su posición y permite ir y volver`() = withEngine { player ->
        queue.start(player, tracks.map(Song::queueItem), 2, false) {}
        player.seekTo(2, 12_345)
        player.calls.clear()
        val before = player.currentMediaItem
        assertTrue(queue.toggle(player))
        assertEquals(before, player.currentMediaItem)
        assertEquals(12_345L, player.currentPosition)
        assertEquals(0, player.currentMediaItemIndex)
        val next = player.songs()[1]
        player.seekToNextMediaItem()
        assertEquals(next, player.currentMediaItem?.queuedSong)
        player.seekToPreviousMediaItem()
        assertEquals(before, player.currentMediaItem)
        player.seekTo(4_567)
        assertFalse(queue.toggle(player))
        assertEquals(tracks, player.songs())
        assertEquals(2, player.currentMediaItemIndex)
        assertEquals(4_567L, player.currentPosition)
        assertEquals(1, player.previousMediaItemIndex)
        assertEquals(3, player.nextMediaItemIndex)
        assertTrue(player.calls.isEmpty())
    }

    @Test
    fun `al restaurar conserva duplicados añadidos y descarta solo la ocurrencia retirada`() = withEngine { player ->
        queue.start(player, tracks.map(Song::queueItem), 2, true) {}
        assertEquals(tracks[2], player.currentMediaItem?.queuedSong)
        player.removeMediaItem(player.songs().indexOf(tracks.first()))
        player.addMediaItem(tracks[2].queueItem())
        player.addMediaItem(tracks[2].queueItem())
        assertFalse(queue.toggle(player))
        assertEquals(tracks.drop(1) + tracks[2] + tracks[2], player.songs())
        assertEquals(1, player.currentMediaItemIndex)
    }

    @Test
    fun `sin pistas no arranca y con una sola el interruptor permite volver al orden normal`() = withEngine { player ->
        queue.start(player, emptyList(), null, true) {}
        assertTrue(player.calls.isEmpty())
        val songs = listOf(Song("", "Sin id"), Song("local:incorrecto", "Rota")) + tracks
        val items = songs.playableItems { it.id != "a" && it.id != "b" }
        assertEquals(listOf(tracks.last()), items.map { it.queuedSong })
        queue.start(player, items, null, true) {}
        assertFalse(queue.toggle(player))
        assertTrue(queue.toggle(player))
        player.addMediaItem(tracks.first().queueItem())
        assertFalse(queue.toggle(player))
        assertEquals(listOf(tracks.last(), tracks.first()), player.songs())
    }

    @Test
    fun `Flow respeta el ajuste y solo propone relacionadas ajenas al historial y a la cola`() = withEngine { player ->
        runTest {
            val seed = tracks[1]
            queue.start(player, listOf(seed.queueItem()), 0, false) {}
            val catalog = mockk<CatalogRepository>()
            val library = mockk<LibraryRepository>()
            val related = List(12) { Song("r$it", "Recomendación $it") }
            every { library.history(any()) } returns flowOf(tracks)
            coEvery { catalog.radio(seed.id, null) } returns tracks + related
            val build = BuildFlowQueueUseCase(catalog, library)
            assertNull(player.flowAdditions(seed, build) { allowsFlow(seed, false, false, player.repeatMode, null) })
            coVerify(exactly = 0) { catalog.radio(any(), any()) }
            assertEquals(related, player.flowAdditions(seed, build) { allowsFlow(seed, true, false, player.repeatMode, null) })
            assertEquals(listOf(seed), player.songs())
        }
    }

    @Test
    fun `una recomendación tardía se desecha incluso al volver a elegir el mismo id`() = withEngine { player ->
        runTest {
            val seed = tracks[1]
            queue.start(player, listOf(seed.queueItem()), 0, false) {}
            val build = mockk<BuildFlowQueueUseCase>()
            val loading = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            coEvery { build(seed, listOf(seed.id), 25) } coAnswers {
                loading.complete(Unit)
                release.await()
                listOf(tracks.first())
            }
            val old = async { player.flowAdditions(seed, build) { true } }
            loading.await()
            queue.start(player, listOf(seed.queueItem()), 0, false) {}
            release.complete(Unit)
            assertNull(old.await())
        }
    }

    @Test
    fun `una sola canción puede recibir Flow según ajuste origen repetición y disponibilidad`() {
        val song = tracks.first()
        val off = Player.REPEAT_MODE_OFF
        assertTrue(allowsFlow(song, true, false, off, null))
        assertFalse(allowsFlow(song, false, false, off, null))
        assertTrue(allowsFlow(song, false, true, off, null))
        assertFalse(allowsFlow(song.copy(id = "local:x"), true, false, off, null))
        assertFalse(allowsFlow(song, true, false, Player.REPEAT_MODE_ALL, null))
        assertFalse(allowsFlow(song, true, false, Player.REPEAT_MODE_ONE, null))
        assertFalse(allowsFlow(song, true, false, off, song.id))
        assertFalse(allowsFlow(null, true, false, off, null))
    }

    private fun Player.songs() = List(mediaItemCount) { getMediaItemAt(it).queuedSong }

    private fun withEngine(test: (RecordingPlayer) -> Unit) {
        val player = RecordingPlayer(ExoPlayer.Builder(RuntimeEnvironment.getApplication()).build())
        try {
            test(player)
        } finally {
            player.release()
        }
    }

    /** La línea de tiempo, los cambios de cola y los saltos usan ExoPlayer real. Evita abrir el stream. */
    private class RecordingPlayer(player: Player) : ForwardingPlayer(player) {
        val calls = mutableListOf<String>()

        override fun setMediaItems(mediaItems: List<MediaItem>, startIndex: Int, startPositionMs: Long) {
            calls.add("cola-${mediaItems[startIndex].mediaId}")
            super.setMediaItems(mediaItems, startIndex, startPositionMs)
        }

        override fun prepare() {
            calls.add("preparar-${currentMediaItem?.mediaId}")
        }

        override fun play() {
            calls.add("play-${currentMediaItem?.mediaId}")
        }
    }
}
