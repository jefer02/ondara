package app.ondara.feature.player

import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.model.BitPerfectState
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AudioInfoRowsTest {
    private val song = Song("local:x", "Pista")

    @Test fun `sin info dice que aún no hay datos`() =
        assertEquals("Aún no disponible", audioInfoRows(song, null).toMap()["Formato"])

    @Test fun `FLAC 24-96 por DAC sin confirmar no dice bit-perfect`() {
        val dac = AudioOutputRoute(1, AudioRouteKind.USB_DAC, "CDS.KT", sampleRatesHz = listOf(44_100, 96_000, 192_000), bitDepths = listOf(16, 24))
        val rows = audioInfoRows(song, AudioQualityInfo("FLAC", 0, 96_000, lossless = true, bitDepth = 24, channels = 2, output = dac, outputSampleRateHz = 48_000)).toMap()
        assertEquals("Hi-Res 24/96", rows["Calidad"])
        assertEquals("CDS.KT · 24 bits · 192 kHz", rows["DAC USB"])
        assertEquals("No verificable", rows["Bit-perfect"])
        assertEquals("Sí, a 48 kHz", rows["Re-muestreo"])
        assertEquals("Estéreo", rows["Canales"])
    }

    @Test fun `Opus de YouTube es con pérdida`() {
        val rows = audioInfoRows(Song("abc", "x"), AudioQualityInfo("Opus", 160_000, 48_000)).toMap()
        assertEquals("Con pérdida", rows["Calidad"])
        assertEquals("YouTube Music", rows["Fuente"])
        assertEquals("160 kbps", rows["Bitrate"])
    }

    @Test fun `bit-perfect confirmado`() =
        assertEquals("Activo (confirmado por el sistema)", bitPerfectLabel(BitPerfectState.BIT_PERFECT))
}
