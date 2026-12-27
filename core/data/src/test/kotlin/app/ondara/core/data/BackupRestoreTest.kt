package app.ondara.core.data

import androidx.room.Room
import app.ondara.core.database.FavoriteEntity
import app.ondara.core.database.HistoryEntity
import app.ondara.core.database.LibraryDao
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.database.PageCacheEntity
import app.ondara.core.database.PinEntity
import app.ondara.core.database.PlaylistEntity
import app.ondara.core.database.SavedItemEntity
import app.ondara.core.database.toEntity
import app.ondara.core.domain.CustomThemeArchive
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.domain.taste.TasteRepository
import app.ondara.core.model.Song
import app.ondara.core.model.TasteFeedback
import app.ondara.core.model.UserSettings
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.spyk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A4: restaurar es todo o nada, conserva lo propio del teléfono y lee backups v1 y `ONDARA1`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackupRestoreTest {
    private val app = RuntimeEnvironment.getApplication()
    private val source = Room.inMemoryDatabaseBuilder(app, OndaraDatabase::class.java).allowMainThreadQueries().build()
    private val target = Room.inMemoryDatabaseBuilder(app, OndaraDatabase::class.java).allowMainThreadQueries().build()
    private val servers = mockk<ServerRepository> {
        every { artworkOwners() } returns emptyMap()
        coEvery { awaitLoaded() } just Runs
    }

    @After fun close() {
        source.close()
        target.close()
    }

    /** Ajustes en memoria con el mismo contrato que DataStore. */
    private class FakeSettings(initial: UserSettings) : SettingsRepository {
        override val settings = MutableStateFlow(initial)
        var updates = 0
        override suspend fun update(transform: (UserSettings) -> UserSettings) {
            updates++
            settings.value = transform(settings.value)
        }
    }

    private class FakeThemes(var stored: List<String> = emptyList()) : CustomThemeArchive {
        override suspend fun exportThemes() = stored
        override fun check(themes: List<String>) = themes.forEach { require(it.startsWith("{")) { "tema dañado" } }
        override suspend fun importThemes(themes: List<String>) { stored = themes }
    }

    private fun repo(
        db: OndaraDatabase,
        settings: SettingsRepository,
        themes: CustomThemeArchive = FakeThemes(),
        taste: TasteRepository = mockk(relaxed = true),
        dao: LibraryDao = db.libraryDao(),
    ) = BackupRepositoryImpl(db, dao, db.cacheDao(), settings, servers, themes, taste)

    private val phoneA = UserSettings(
        themeId = "vinilo", crossfadeSeconds = 9, youtubeCookie = "SAPISID=secreto", avatarPath = "/data/user/0/app/files/a.jpg",
        perfLastTier = "LIGHT", perfLastJankPercent = 12f, blurProbeJankPercent = 4f,
    )
    private val phoneB = UserSettings(youtubeCookie = "SAPISID=del-b", avatarPath = "/b.jpg", perfLastTier = "FULL", perfLastJankPercent = 1f)
    private val feedback = TasteFeedback(dislikedSongs = mapOf("s1" to 5L), moreArtists = mapOf("ana" to 6L), version = 3)

    private suspend fun fill(db: OndaraDatabase) {
        val dao = db.libraryDao()
        dao.upsertSongs(listOf(
            Song("a", "Uno", thumbnailUrl = "https://i.ytimg.com/a.jpg"),
            Song("b", "Dos", thumbnailUrl = "file:///data/user/0/app/files/covers/b.jpg"),
        ).map { it.toEntity() })
        dao.addFavorite(FavoriteEntity("a", 10L))
        dao.upsertPlaylist(PlaylistEntity("p1", "De YouTube", 20L, source = "YOUTUBE", remoteId = "PLx", thumbnailUrl = "https://i.ytimg.com/p.jpg", author = "Ana"))
        dao.replacePlaylistSongs("p1", listOf("b", "a"))
        dao.addHistoryAll(listOf(HistoryEntity(songId = "a", playedAt = 30L), HistoryEntity(songId = "b", playedAt = 31L)))
        dao.addPin(PinEntity("album:x", """{"id":"x","title":"Disco"}""", 40L))
        dao.addSaved(SavedItemEntity("artist:y", """{"id":"y","name":"Ana"}""", 41L))
        db.cacheDao().putPage(PageCacheEntity(TASTE_FEEDBACK_KEY, Json.encodeToString(TasteFeedback.serializer(), feedback), 1L))
    }

    @Test fun `ida y vuelta completa con contraseña`() = runTest {
        fill(source)
        val themes = FakeThemes(listOf("""{"id":"mio","name":"Mío"}"""))
        val bytes = repo(source, FakeSettings(phoneA), themes).export("clave larga")
        assertTrue(String(bytes.copyOfRange(0, 7)) == "ONDARA2")

        val settingsB = FakeSettings(phoneB)
        val themesB = FakeThemes()
        val taste = mockk<TasteRepository>(relaxed = true)
        repo(target, settingsB, themesB, taste).import(bytes, "clave larga")

        val dao = target.libraryDao()
        assertEquals(setOf("a", "b"), dao.librarySongs().map { it.id }.toSet())
        assertNull("la portada local del teléfono A no viaja", dao.song("b")!!.thumbnailUrl)
        assertEquals(listOf("a"), dao.allFavorites().map { it.songId })
        val playlist = dao.allPlaylists().single()
        assertEquals(PlaylistEntity("p1", "De YouTube", 20L, "YOUTUBE", "PLx", "https://i.ytimg.com/p.jpg", "Ana"), playlist)
        assertEquals(listOf("b", "a"), dao.playlistRows("p1").map { it.songId })
        assertEquals(setOf(30L, 31L), dao.allHistory().map { it.playedAt }.toSet())
        assertEquals(listOf("album:x"), dao.allPins().map { it.key })
        assertEquals(listOf("artist:y"), dao.allSaved().map { it.key })
        val restored = Json.decodeFromString(TasteFeedback.serializer(), target.cacheDao().page(TASTE_FEEDBACK_KEY)!!.json)
        assertEquals(feedback.dislikedSongs, restored.dislikedSongs)
        assertEquals(feedback.moreArtists, restored.moreArtists)
        coVerify { taste.reload() }
        assertEquals(themes.stored, themesB.stored)

        val after = settingsB.settings.value
        assertEquals("vinilo", after.themeId)
        assertEquals(9, after.crossfadeSeconds)
        // Lo propio del teléfono B se conserva; lo del A no llega.
        assertEquals("SAPISID=del-b", after.youtubeCookie)
        assertEquals("/b.jpg", after.avatarPath)
        assertEquals("FULL", after.perfLastTier)
        assertEquals(1f, after.perfLastJankPercent)
    }

    @Test fun `el archivo exportado no lleva datos del teléfono`() = runTest {
        fill(source)
        val text = repo(source, FakeSettings(phoneA)).export(null).decodeToString()
        listOf("SAPISID", "/data/user/0", "files/a.jpg", "LIGHT", "covers/b.jpg").forEach { assertFalse(it, text.contains(it)) }
        assertTrue(text.contains("\"version\":2"))
    }

    @Test fun `lee un backup v1 y respeta el origen de las playlists que ya existen`() = runTest {
        val dao = target.libraryDao()
        dao.upsertPlaylist(PlaylistEntity("p1", "Vieja", 1L, source = "SPOTIFY", remoteId = "sp1", author = "Yo"))
        val v1 = """{"version":1,"settings":{"themeId":"neon","avatarPath":"/otro/telefono.jpg","youtubeCookie":"x"},
            |"songs":[{"id":"a","title":"Uno"}],"favorites":[{"songId":"a","addedAt":1}],
            |"playlists":[{"id":"p1","name":"Renombrada","createdAt":2,"songIds":["a"]},{"id":"p2","name":"Nueva","createdAt":3,"songIds":[]}],
            |"history":[{"songId":"a","playedAt":5}]}""".trimMargin()
        val settings = FakeSettings(phoneB)
        val encrypted = BackupCrypto.encrypt(v1.toByteArray(), "pw", BackupCrypto.Header.V1)
        assertEquals("ONDARA1", String(encrypted.copyOfRange(0, 7)))
        repo(target, settings).import(encrypted, "pw")

        val playlists = dao.allPlaylists().associateBy { it.id }
        assertEquals("Renombrada", playlists["p1"]!!.name)
        assertEquals("SPOTIFY", playlists["p1"]!!.source)
        assertEquals("sp1", playlists["p1"]!!.remoteId)
        assertEquals("ONDARA", playlists["p2"]!!.source)
        assertEquals(listOf("a"), dao.playlistRows("p1").map { it.songId })
        assertEquals("neon", settings.settings.value.themeId)
        assertEquals("/b.jpg", settings.settings.value.avatarPath)
        assertEquals("SAPISID=del-b", settings.settings.value.youtubeCookie)
    }

    @Test fun `un fallo a mitad deja la base de datos intacta`() = runTest {
        fill(target)
        val before = snapshot(target)
        fill(source)
        source.libraryDao().upsertSongs(listOf(Song("c", "Tres").toEntity()))
        source.libraryDao().addFavorite(FavoriteEntity("c", 99L))
        val bytes = repo(source, FakeSettings(phoneA)).export(null)

        val settings = FakeSettings(phoneB)
        val themes = FakeThemes()
        val failing = spyk(target.libraryDao())
        coEvery { failing.addHistoryAll(any()) } throws IllegalStateException("disco lleno")
        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { repo(target, settings, themes, dao = failing).import(bytes, null) }
        }

        assertEquals(before, snapshot(target))
        assertEquals("los ajustes no se tocan si falla la base de datos", 0, settings.updates)
        assertTrue(themes.stored.isEmpty())
    }

    @Test fun `un archivo inválido se rechaza antes de escribir nada`() = runTest {
        fill(target)
        val before = snapshot(target)
        val settings = FakeSettings(phoneB)
        val broken = """{"version":2,"settings":{},"songs":[{"id":"z","title":"Z"}],"favorites":[],"playlists":[],"history":[],
            |"themes":["no es un tema"]}""".trimMargin()
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { repo(target, settings).import(broken.toByteArray(), null) }
        }
        val future = """{"version":3,"settings":{},"songs":[],"favorites":[],"playlists":[],"history":[]}"""
        assertThrows(IllegalArgumentException::class.java) {
            kotlinx.coroutines.runBlocking { repo(target, settings).import(future.toByteArray(), null) }
        }
        assertEquals(before, snapshot(target))
        assertEquals(0, settings.updates)
    }

    private suspend fun snapshot(db: OndaraDatabase): List<Any> {
        val dao = db.libraryDao()
        return listOf(
            dao.librarySongs().sortedBy { it.id },
            dao.allFavorites().sortedBy { it.songId },
            dao.allPlaylists().sortedBy { it.id },
            dao.allPlaylists().map { dao.playlistRows(it.id).map { r -> r.songId } },
            dao.allHistory().map { it.songId to it.playedAt }.sortedBy { it.second },
            dao.allPins(), dao.allSaved(),
        )
    }
}
