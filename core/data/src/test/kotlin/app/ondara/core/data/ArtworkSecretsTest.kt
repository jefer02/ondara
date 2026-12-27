package app.ondara.core.data

import androidx.room.Room
import app.ondara.core.database.FavoriteEntity
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.database.PageCacheEntity
import app.ondara.core.database.PinEntity
import app.ondara.core.database.PlaylistEntity
import app.ondara.core.database.RecentItemEntity
import app.ondara.core.database.RecentSearchItemEntity
import app.ondara.core.database.SavedItemEntity
import app.ondara.core.database.toEntity
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.model.ArtworkRef
import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.source.servers.SubsonicProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A1: las portadas de Subsonic no guardan ni exportan usuario, token, sal ni contraseña. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ArtworkSecretsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val db = Room.inMemoryDatabaseBuilder(app, OndaraDatabase::class.java).allowMainThreadQueries().build()
    private val config = ServerConfig("nd", ServerKind.SUBSONIC, "Navidrome", "https://music.example.org", "ana")
    private val password = "s3cr3t-Clave"
    private val servers = mockk<ServerRepository> {
        every { artworkOwners() } returns mapOf("https://music.example.org" to "srv.nd")
        coEvery { awaitLoaded() } just Runs
    }
    private val settings = mockk<SettingsRepository> {
        every { this@mockk.settings } returns MutableStateFlow(UserSettings())
    }
    private val ref = ArtworkRef.of("srv.nd", "al-1")

    @After fun close() = db.close()

    private fun backup() = BackupRepositoryImpl(
        db, db.libraryDao(), db.cacheDao(), settings, servers,
        mockk(relaxed = true) { coEvery { exportThemes() } returns emptyList() }, mockk(relaxed = true),
    )

    /** URL firmada como la guardaban las versiones anteriores, en modo token o en modo `p=enc:`. */
    private suspend fun legacyUrl(plain: Boolean): String {
        val ok = """{"subsonic-response":{"status":"ok","version":"1.16.1","openSubsonic":true}}"""
        var calls = 0
        val http = HttpClient(MockEngine {
            calls++
            if (plain && calls == 1) respond("""{"subsonic-response":{"status":"failed","error":{"code":41}}}""", headers = json)
            else respond(ok, headers = json)
        })
        val provider = SubsonicProvider(config, { password }, http)
        provider.testConnection().getOrThrow()
        return provider.artworkUrl("al-1")!!
    }

    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    private fun assertClean(text: String) {
        assertFalse(text, ArtworkRef.containsSecrets(text))
        assertFalse(text, text.contains("u=ana"))
        assertFalse(text, text.contains("enc:"))
        assertFalse(text, text.contains(password))
        assertFalse(text, text.contains(password.toByteArray().joinToString("") { "%02x".format(it) }))
        assertFalse(text, Regex("""[?&][ts]=""").containsMatchIn(text))
    }

    private fun exportsWithoutSecrets(plain: Boolean) = runTest {
        val signed = legacyUrl(plain)
        assertTrue("la URL de prueba debe llevar credenciales", ArtworkRef.containsSecrets(signed))
        val dao = db.libraryDao()
        dao.upsertSongs(listOf(Song("srv.nd:1", "Uno", thumbnailUrl = signed), Song("yt1", "YouTube", thumbnailUrl = "https://i.ytimg.com/a.jpg")).map { it.toEntity() })
        dao.addFavorite(FavoriteEntity("srv.nd:1", 1L))
        dao.addFavorite(FavoriteEntity("yt1", 2L))

        val exported = backup().export(null).decodeToString()

        assertClean(exported)
        assertTrue(exported.contains(ref))
        assertTrue("las portadas ajenas no se tocan", exported.contains("https://i.ytimg.com/a.jpg"))
        val encrypted = backup().export("clave")
        assertClean(BackupCrypto.decrypt(encrypted, "clave").decodeToString())
    }

    @Test fun `el backup no contiene credenciales en modo token`() = exportsWithoutSecrets(plain = false)

    @Test fun `el backup no contiene credenciales en modo p=enc`() = exportsWithoutSecrets(plain = true)

    @Test fun `importar un backup antiguo limpia sus portadas`() = runTest {
        val signed = legacyUrl(plain = true)
        val dao = db.libraryDao()
        val backup = """{"version":1,"settings":{},"songs":[{"id":"srv.nd:1","title":"Uno","thumbnailUrl":"$signed"},
            |{"id":"srv.viejo:2","title":"Dos","thumbnailUrl":"${signed.replace("music.example.org", "otro.example")}"}],
            |"favorites":[{"songId":"srv.nd:1","addedAt":1},{"songId":"srv.viejo:2","addedAt":2}],"playlists":[],"history":[]}""".trimMargin()
        coEvery { settings.update(any()) } just Runs
        backup().import(backup.toByteArray(), null)

        val songs = dao.librarySongs().associate { it.id to it.thumbnailUrl }
        assertEquals(ref, songs["srv.nd:1"])
        // Servidor ya borrado: la referencia sale del prefijo del id, sin credenciales.
        assertEquals(ArtworkRef.of("srv.viejo", "al-1"), songs["srv.viejo:2"])
    }

    @Test fun `la limpieza reescribe todas las tablas sin borrar filas`() = runTest {
        val signed = legacyUrl(plain = false)
        val library = db.libraryDao()
        val cache = db.cacheDao()
        library.upsertSongs(listOf(Song("srv.nd:1", "Uno", thumbnailUrl = signed).toEntity()))
        library.addFavorite(FavoriteEntity("srv.nd:1", 1L))
        library.upsertPlaylist(PlaylistEntity("p1", "Lista", 1L, thumbnailUrl = signed))
        val item = """{"id":"srv.nd:al","thumbnailUrl":"$signed","otra":"https://i.ytimg.com/b.jpg"}"""
        cache.putPage(PageCacheEntity("home", item, 1L))
        library.addPin(PinEntity("pin", item, 1L))
        library.addSaved(SavedItemEntity("saved", item, 1L))
        library.addRecent(RecentItemEntity("recent", item, 1L))
        library.addRecentSearchItem(RecentSearchItemEntity("search", item, 1L))

        val cleanup = ArtworkSecretsCleanup(app, db, db.artworkDao(), servers)
        assertEquals(7, cleanup.run())
        assertEquals(0, cleanup.run())

        assertEquals(ref, library.librarySongs().single().thumbnailUrl)
        assertEquals(ref, library.allPlaylists().single().thumbnailUrl)
        val dao = db.artworkDao()
        listOf(dao.pages(), dao.pins(), dao.saved(), dao.recent(), dao.recentSearches()).forEach { assertTrue(it.isEmpty()) }
        val page = cache.page("home")!!.json
        assertClean(page)
        assertTrue(page.contains(ref) && page.contains("https://i.ytimg.com/b.jpg"))
    }
}
