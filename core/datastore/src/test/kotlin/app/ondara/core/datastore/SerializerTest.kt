package app.ondara.core.datastore

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.EqualizerSettings
import app.ondara.core.model.UserSettings
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class SerializerTest {
    @Test
    fun `settings survive a protobuf round trip`() = runTest {
        val settings = UserSettings(
            themeId = "vinilo", streamQuality = AudioQuality.LOW, streamQualityMobile = AudioQuality.ALTA, crossfadeSeconds = 6,
            equalizer = EqualizerSettings(true, listOf(300, -150, 0, 0, 600)), youtubeCookie = "SAPISID=x",
            playerLayoutByTheme = mapOf("cupertino" to "CINEMATIC", "vinilo" to "MINIMAL"),
        )
        val out = ByteArrayOutputStream()
        UserSettingsSerializer.writeTo(settings, out)
        assertEquals(settings, UserSettingsSerializer.readFrom(ByteArrayInputStream(out.toByteArray())))
        // Un archivo vacío (primera ejecución) equivale a los valores por defecto.
        assertEquals(UserSettings(), UserSettingsSerializer.readFrom(ByteArrayInputStream(ByteArray(0))))
    }

    @Test
    fun `una instalacion nueva sigue el tema`() = runTest {
        val fresh = UserSettingsSerializer.readFrom(ByteArrayInputStream(ByteArray(0)))
        assertTrue(fresh.playerLayoutByTheme.isEmpty())
        assertEquals(true, fresh.videoWifiOnly)
        assertEquals(false, fresh.onboardingDone)
        assertFalse(PlayerLayoutMigration.shouldMigrate(fresh))
    }

    @Test
    fun `Cine global presente u omitido y THEME pasan a seguir el tema`() = runTest {
        for (legacy in listOf(null, "CINEMATIC", "THEME")) {
            val old = readLegacySettings(legacy)
            val migrated = PlayerLayoutMigration.migrate(old)
            assertEquals(UserSettings(themeId = "cupertino"), migrated)
            assertFalse(PlayerLayoutMigration.shouldMigrate(migrated))
        }
    }

    @Test
    fun `una eleccion global se migra solo al tema guardado y una sola vez`() = runTest {
        val old = readLegacySettings("VINYL")
        assertEquals("VINYL", old.legacyPlayerLayout)
        assertTrue(PlayerLayoutMigration.shouldMigrate(old))

        val migrated = PlayerLayoutMigration.migrate(old)
        val out = ByteArrayOutputStream()
        UserSettingsSerializer.writeTo(migrated, out)
        val restored = UserSettingsSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertEquals(UserSettings(themeId = "cupertino", playerLayoutByTheme = mapOf("cupertino" to "VINYL")), restored)
        assertFalse(PlayerLayoutMigration.shouldMigrate(restored))
        assertEquals(restored, PlayerLayoutMigration.migrate(restored))
    }

    @Test
    fun `la migracion respeta una preferencia previa y omite un tema sin id`() = runTest {
        val old = readLegacySettings("VINYL")
        val choices = mapOf("cupertino" to "CINEMATIC", "mono" to "MINIMAL")
        assertEquals(choices, PlayerLayoutMigration.migrate(old.copy(playerLayoutByTheme = choices)).playerLayoutByTheme)
        assertTrue(PlayerLayoutMigration.migrate(old.copy(themeId = "")).playerLayoutByTheme.isEmpty())
    }

    @Test
    fun `un backup antiguo de JSON conserva la eleccion del tema guardado`() = runTest {
        val backup = Json.decodeFromString<UserSettings>("""{"themeId":"mono","playerLayout":"BENTO"}""")
        val migrated = PlayerLayoutMigration.migrate(backup)
        assertEquals(UserSettings(themeId = "mono", playerLayoutByTheme = mapOf("mono" to "BENTO")), migrated)
    }

    /** Protobuf anterior: id de tema en el campo 1 y layout global, si existe, en el 26. */
    private suspend fun readLegacySettings(layout: String?): UserSettings {
        val theme = byteArrayOf(0x0A, 0x09) + "cupertino".encodeToByteArray()
        val global = layout?.let { byteArrayOf(0xD2.toByte(), 0x01, it.length.toByte()) + it.encodeToByteArray() }
        return UserSettingsSerializer.readFrom(ByteArrayInputStream(theme + (global ?: byteArrayOf())))
    }
}
