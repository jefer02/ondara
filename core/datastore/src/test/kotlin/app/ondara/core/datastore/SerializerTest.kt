package app.ondara.core.datastore

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.EqualizerSettings
import app.ondara.core.model.UserSettings
import app.ondara.core.model.MixerChannel
import app.ondara.core.model.MixerLayout
import app.ondara.core.model.MixerPreset
import app.ondara.core.model.SoundMixerSettings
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

    @Test
    fun `un preajuste conserva su grafo y cargarlo conserva el interruptor`() = runTest {
        val layout = MixerLayout(channels = listOf(MixerChannel(0, input = true, gainDb = -4f)))
        val original = UserSettings(soundMixer = SoundMixerSettings(
            enabled = false,
            presets = listOf(MixerPreset("mix-1", "Noche", layout)),
        ))
        val out = ByteArrayOutputStream()
        UserSettingsSerializer.writeTo(original, out)
        val restored = UserSettingsSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertEquals(original, restored)
        val loaded = restored.soundMixer.load("mix-1")
        assertEquals(layout, loaded.layout)
        assertEquals("mix-1", loaded.selectedPreset)
        assertFalse(loaded.enabled)
    }

    @Test
    fun `los campos antiguos de auto mix conservan sus posiciones y no activan el fundido`() = runTest {
        val oldAuto = byteArrayOf(0xB8.toByte(), 0x03, 0x01)
        val oldGenre = byteArrayOf(0xC2.toByte(), 0x03, 0x03) + "pop".encodeToByteArray()
        val oldImport = byteArrayOf(0xC8.toByte(), 0x03, 0x01)
        val old = UserSettingsSerializer.readFrom(ByteArrayInputStream(oldAuto + oldGenre + oldImport))
        assertEquals(SoundMixerSettings(), old.soundMixer)
        assertEquals(UserSettings().crossfadeSeconds, old.crossfadeSeconds)
        assertTrue(old.importBannerDismissed)
    }

    @Test
    fun `las transiciones automaticas se activan una vez y conservan la eleccion posterior`() = runTest {
        assertEquals(5, UserSettingsSerializer.defaultValue.crossfadeSeconds)
        assertEquals("auto", UserSettingsSerializer.defaultValue.transitionStyle)
        val old = UserSettings(crossfadeSeconds = 0, transitionStyle = "manual")
        val migrated = TransitionDefaultMigration.migrate(old)
        assertEquals(5, migrated.crossfadeSeconds)
        assertEquals("auto", migrated.transitionStyle)
        assertTrue(migrated.transitionDefaultMigrated)

        val choice = migrated.copy(crossfadeSeconds = 0)
        val out = ByteArrayOutputStream()
        UserSettingsSerializer.writeTo(choice, out)
        val restored = UserSettingsSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertFalse(TransitionDefaultMigration.shouldMigrate(restored))
        assertEquals(choice, TransitionDefaultMigration.migrate(restored))
    }

    @Test
    fun `el mezclador se habilita una vez y conserva la eleccion posterior en disco`() = runTest {
        assertTrue(UserSettingsSerializer.defaultValue.soundMixer.enabled)
        val old = UserSettings(soundMixer = SoundMixerSettings(enabled = false, selectedPreset = "noche"))
        val migrated = SoundMixerDefaultMigration.migrate(old)
        assertEquals(old.soundMixer.copy(enabled = true), migrated.soundMixer)
        assertTrue(migrated.soundMixerDefaultMigrated)

        val choice = migrated.copy(soundMixer = migrated.soundMixer.copy(enabled = false))
        val out = ByteArrayOutputStream()
        UserSettingsSerializer.writeTo(choice, out)
        val restored = UserSettingsSerializer.readFrom(ByteArrayInputStream(out.toByteArray()))
        assertFalse(SoundMixerDefaultMigration.shouldMigrate(restored))
        assertEquals(choice, SoundMixerDefaultMigration.migrate(restored))
    }

    /** Protobuf anterior: id de tema en el campo 1 y layout global, si existe, en el 26. */
    private suspend fun readLegacySettings(layout: String?): UserSettings {
        val theme = byteArrayOf(0x0A, 0x09) + "cupertino".encodeToByteArray()
        val global = layout?.let { byteArrayOf(0xD2.toByte(), 0x01, it.length.toByte()) + it.encodeToByteArray() }
        return UserSettingsSerializer.readFrom(ByteArrayInputStream(theme + (global ?: byteArrayOf())))
    }
}
