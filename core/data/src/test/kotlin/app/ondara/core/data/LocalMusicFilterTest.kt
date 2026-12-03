package app.ondara.core.data

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LocalMusicFilterTest {
    @Test
    fun `excluye carpetas de mensajería y grabaciones del escaneo automático`() {
        val folders = listOf(
            "/storage/emulated/0/WhatsApp/Media/WhatsApp Audio",
            "/storage/emulated/0/WhatsApp Business/Media/WhatsApp Voice Notes/202630",
            "/storage/emulated/0/Android/media/com.whatsapp.w4b/Media",
            "/storage/emulated/0/Telegram/Telegram Audio",
            "/storage/emulated/0/Download/Telegram Voice",
            "/storage/emulated/0/Recordings",
            "/storage/emulated/0/Call/Call recordings",
            "/storage/emulated/0/Voice Recorder",
            "/storage/emulated/0/Voice Notes",
            "/storage/emulated/0/MIUI/sound_recorder",
            "/storage/emulated/0/Notifications",
            "/storage/emulated/0/Ringtones",
            "/storage/emulated/0/Alarms",
        )
        folders.forEach { folder ->
            assertFalse(matchesLocalMusicFilter(folder, "audio.ogg", SONG_DURATION_MS), folder)
        }
    }

    @Test
    fun `incluye una canción de tres minutos en una carpeta de música`() {
        assertTrue(matchesLocalMusicFilter("Music/True Recordings", "Call and Response.mp3", SONG_DURATION_MS))
        assertTrue(matchesLocalMusicFilter("Music", "Recording Studio.mp3", SONG_DURATION_MS))
    }

    @Test
    fun `excluye una canción de 45 segundos e incluye una de un minuto exacto`() {
        assertFalse(matchesLocalMusicFilter("Music", "Canción.mp3", SHORT_DURATION_MS))
        assertFalse(matchesLocalMusicFilter("Music", "Canción.mp3", 59_999L))
        assertTrue(matchesLocalMusicFilter("Music", "Canción.mp3", 60_000L))
    }

    @Test
    fun `admite duración desconocida si la ruta y el nombre son válidos`() {
        assertTrue(matchesLocalMusicFilter("Music", "Canción.mp3", 0))
        assertTrue(matchesLocalMusicFilter("Music", "Canción.mp3", null))
        assertFalse(matchesLocalMusicFilter("Recordings", "audio.ogg", 0))
    }

    @Test
    fun `excluye nombres de notas de voz incluso en carpetas elegidas`() {
        val names = listOf(
            "AUD-20260720-WA0012.opus",
            "ptt-20260924-wa0003 (1).ogg",
            "AUD-20260924-WA0012",
            "voice_note_13.m4a",
            "Grabación 04.m4a",
            "Recording_20261130.wav",
        )
        names.forEach { name ->
            assertFalse(matchesLocalMusicFilter("Music", name, SONG_DURATION_MS), name)
            assertFalse(matchesLocalMusicFilter("Music", name, SONG_DURATION_MS, userSelectedFolder = true), name)
        }
    }

    @Test
    fun `en una carpeta elegida omite el filtro de ruta y conserva el de duración`() {
        assertTrue(matchesLocalMusicFilter("Telegram/Telegram Audio", "Canción.mp3", SONG_DURATION_MS, userSelectedFolder = true))
        assertFalse(matchesLocalMusicFilter("Telegram/Telegram Audio", "Canción.mp3", SHORT_DURATION_MS, userSelectedFolder = true))
    }

    private companion object {
        const val SONG_DURATION_MS = 180_000L
        const val SHORT_DURATION_MS = 45_000L
    }
}
