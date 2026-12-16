package app.ondara.core.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Subtítulo de las filas del selector de playlist, con singular y plural correctos. */
class PlaylistPickerSubtitleTest {
    @Test
    fun cuentaCancionesConSingular() {
        assertEquals("Playlist · 1 canción", playlistPickerSubtitle(1))
        assertEquals("Playlist · 2 canciones", playlistPickerSubtitle(2))
    }

    @Test
    fun sinContadorAsumeCero() {
        assertEquals("Playlist · 0 canciones", playlistPickerSubtitle(null))
    }
}
