package app.ondara.playback

import androidx.annotation.OptIn
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.room.Room
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Song
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.random.Random

/** B1: la cola sobrevive a un reinicio de la app, sin enlaces de audio. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
class QueuePersistenceTest {
    private val app = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, OndaraDatabase::class.java).allowMainThreadQueries().build()
    private val store = QueueStore(db.queueDao())

    @After fun close() = db.close()

    private fun snapshot(songs: List<Song>, index: Int = 0, original: List<Int>? = null) = QueueSnapshot(
        songs, index, 42_000, Player.REPEAT_MODE_ALL, original != null, original, PlaybackContext("Playlist", "Mi lista", "p1"), radio = false,
    )

    @Test fun `una cola vacía borra la guardada y no restaura nada`() = runBlocking {
        store.save(snapshot(listOf(Song("a", "A"))))
        store.save(snapshot(emptyList()))
        assertNull(store.load())
        assertEquals(0, db.queueDao().items().size)
    }

    @Test fun `hasSaved indica si hay cola para restaurar al abrir la app`() = runBlocking {
        assertFalse(store.hasSaved())
        store.save(snapshot(listOf(Song("a", "A"))))
        assertTrue(store.hasSaved())
        store.save(snapshot(emptyList()))
        assertFalse(store.hasSaved())
    }

    @Test fun `conserva canciones repetidas, posición, repetición y contexto`() = runBlocking {
        val songs = listOf(Song("a", "A"), Song("b", "B"), Song("a", "A"))
        store.save(snapshot(songs, index = 2))
        val loaded = store.load()!!
        assertEquals(songs, loaded.songs)
        assertEquals(2, loaded.currentIndex)
        assertEquals(42_000, loaded.positionMs)
        assertEquals(Player.REPEAT_MODE_ALL, loaded.repeatMode)
        assertEquals(PlaybackContext("Playlist", "Mi lista", "p1"), loaded.context)

        store.savePosition(1, 7_000, Player.REPEAT_MODE_ONE, shuffle = false)
        val moved = store.load()!!
        assertEquals(1, moved.currentIndex)
        assertEquals(7_000, moved.positionMs)
        assertEquals(Player.REPEAT_MODE_ONE, moved.repeatMode)
    }

    @Test fun `no guarda enlaces de audio`() = runBlocking {
        store.save(snapshot(listOf(Song("srv.casa:1", "Uno", thumbnailUrl = "ondara-cover://srv.casa/1"))))
        val stored = db.queueDao().items().single().json
        assertEquals(false, stored.contains("googlevideo") || stored.contains("stream.view") || stored.contains("\"url\""))
    }

    @Test fun `una cola de 10 000 canciones ida y vuelta`() = runBlocking {
        val songs = List(10_000) { Song("id$it", "Canción $it", durationSec = it % 300) }
        val order = (0 until 10_000).reversed().toList()
        val start = System.nanoTime()
        store.save(snapshot(songs, index = 9_999, original = order))
        val loaded = store.load()!!
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(songs, loaded.songs)
        assertEquals(order, loaded.originalOrder)
        assertEquals(9_999, loaded.currentIndex)
        println("10 000 canciones: guardar + leer en $ms ms")
    }

    @Test fun `el orden previo a Aleatorio se recupera tras restaurar`() = runBlocking {
        val songs = listOf(Song("a", "A"), Song("b", "B"), Song("a", "A otra vez"), Song("c", "C"), Song("d", "D"))
        val first = ExoPlayer.Builder(app).build()
        val second = ExoPlayer.Builder(app).build()
        try {
            val queue = MediaQueue(Random(7))
            queue.start(first, songs.map(Song::queueItem), 1, shuffle = true) {}
            first.pause()
            val physical = List(first.mediaItemCount) { first.getMediaItemAt(it).queuedSong!! }
            store.save(snapshot(physical, index = first.currentMediaItemIndex, original = queue.originalPositions(first)))

            val loaded = store.load()!!
            val restored = MediaQueue(Random(7))
            val items = loaded.songs.map(Song::queueItem)
            second.setMediaItems(items, loaded.currentIndex, loaded.positionMs)
            restored.restoreOriginal(items, loaded.originalOrder)
            restored.toggle(second)
            assertEquals(songs, List(second.mediaItemCount) { second.getMediaItemAt(it).queuedSong })
        } finally {
            first.release()
            second.release()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun `no guarda nada antes de restaurar y agrupa los cambios`() {
        val scope = TestScope()
        val fake = mockk<QueueStore>(relaxed = true)
        val saver = QueueSaver(scope, fake) { snapshot(emptyList()) }
        saver.queueChanged()
        saver.playingChanged(false)
        scope.advanceTimeBy(60_000)
        coVerify(exactly = 0) { fake.save(any()) }
        coVerify(exactly = 0) { fake.savePosition(any(), any(), any(), any()) }

        saver.enable()
        repeat(5) { saver.queueChanged() }
        scope.advanceTimeBy(QueueSaver.QUEUE_DEBOUNCE_MS + 1)
        scope.runCurrent()
        coVerify(exactly = 1) { fake.save(any()) }

        saver.playingChanged(true)
        scope.advanceTimeBy(QueueSaver.TICK_MS * 3 + 1)
        scope.runCurrent()
        coVerify(exactly = 3) { fake.savePosition(any(), any(), any(), any()) }
        saver.playingChanged(false)
        scope.runCurrent()
        coVerify(exactly = 4) { fake.savePosition(any(), any(), any(), any()) }
        scope.advanceTimeBy(QueueSaver.TICK_MS * 3)
        coVerify(exactly = 4) { fake.savePosition(any(), any(), any(), any()) }
    }
}
