package app.ondara.core.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class MiniSubtitleTest {
    @Test
    fun separadorSoloEntreMetadatosPresentes() {
        assertEquals("Artista — Álbum", miniSubtitle("Artista", "Álbum"))
        assertEquals("Artista", miniSubtitle("Artista", null))
        assertEquals("Álbum", miniSubtitle(" ", "Álbum"))
        assertEquals("", miniSubtitle("", " "))
    }
}
