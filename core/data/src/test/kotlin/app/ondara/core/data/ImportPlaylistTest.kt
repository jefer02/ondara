package app.ondara.core.data

import androidx.room.Room
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistPage
import app.ondara.core.model.Song
import app.ondara.source.innertube.InnerTubeClient
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportPlaylistTest {
    @Test
    fun `el mismo enlace conserva una sola lista y el orden de primera aparición`() = runTest {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), OndaraDatabase::class.java).build()
        try {
            val dao = db.libraryDao()
            val catalog = mockk<InnerTubeClient>()
            val songs = listOf(Song("b", "Segunda"), Song("a", "Primera"), Song("b", "Segunda"))
            coEvery { catalog.playlist("PLfixture", Int.MAX_VALUE) } returns PlaylistPage(Playlist("PLfixture", "Importada"), songs)
            val repository = ImportRepositoryImpl(catalog, db, dao)
            val first = repository.importYouTubePlaylist("https://music.youtube.com/playlist?list=PLfixture")
            val second = repository.importYouTubePlaylist("VLPLfixture")
            assertEquals(first.playlistId, second.playlistId)
            assertEquals(1, dao.allPlaylists().size)
            assertEquals(listOf("b", "a"), dao.playlistRows(first.playlistId).map { it.songId })
        } finally {
            db.close()
        }
    }
}
