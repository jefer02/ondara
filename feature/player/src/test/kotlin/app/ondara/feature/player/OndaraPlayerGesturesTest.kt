package app.ondara.feature.player

import app.ondara.core.model.AudioQualityInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OndaraPlayerGesturesTest {
    @Test fun portadaExigeMediaAnchuraYUnaPistaDisponible() {
        assertNull(coverSkip(-99f, 200, true))
        assertNull(coverSkip(-101f, 200, false))
        assertNull(coverSkip(0f, 0, true))
        assertEquals(PlayerEvent.Next, coverSkip(-100f, 200, true))
        assertEquals(PlayerEvent.Previous, coverSkip(100f, 200, false))
    }

    @Test fun tarjetaYTiradorTienenSentidosOpuestos() {
        assertTrue(changeLyricsPage(-40f, false))
        assertFalse(changeLyricsPage(-39f, false))
        assertFalse(changeLyricsPage(-50f, true))
        assertTrue(changeLyricsPage(40f, true))
    }

    @Test fun insigniaDescribeElCodecReal() {
        assertNull(codecLabel(null))
        assertNull(codecLabel(AudioQualityInfo(" ", 0)))
        for (codec in listOf("Opus", "AAC", "FLAC", "ALAC"))
            assertEquals(codec.uppercase(), codecLabel(AudioQualityInfo(" $codec ", 0)))
    }
}
