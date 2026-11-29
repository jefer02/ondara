package app.ondara.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class QualityBadgeTest {
    private fun info(codec: String, bits: Int?, rate: Int?, lossless: Boolean = true, bitrate: Int = 0) =
        AudioQualityInfo(codec = codec, bitrate = bitrate, sampleRateHz = rate, bitDepth = bits, lossless = lossless)

    @Test fun `FLAC 16-44,1 es Lossless`() = assertEquals("Lossless 16/44,1", badgeFor(info("FLAC", 16, 44_100))?.label)

    @Test fun `FLAC 24-48 es Hi-Res por la profundidad`() = assertEquals("Hi-Res 24/48", badgeFor(info("FLAC", 24, 48_000))?.label)

    @Test fun `FLAC 16-96 es Hi-Res por la frecuencia`() = assertEquals("Hi-Res 16/96", badgeFor(info("FLAC", 16, 96_000))?.label)

    @Test fun `ALAC 24-192`() = assertEquals("Hi-Res 24/192", badgeFor(info("ALAC", 24, 192_000))?.label)

    @Test fun `DSD64`() = assertEquals("Hi-Res DSD64", badgeFor(info("DSD", 1, 2_822_400))?.label)

    @Test fun `con pérdida nunca lleva insignia`() {
        assertNull(badgeFor(info("MP3", null, 44_100, lossless = false, bitrate = 320_000)))
        assertNull(badgeFor(info("Opus", null, 48_000, lossless = false, bitrate = 160_000)))
        assertNull(badgeFor(info("AAC", null, 44_100, lossless = false, bitrate = 256_000)))
    }

    @Test fun `un MP3 marcado lossless por error tampoco`() = assertNull(badgeFor(info("MP3", 24, 96_000, lossless = true)))

    @Test fun `profundidad desconocida`() = assertEquals("Lossless 44,1 kHz", badgeFor(info("FLAC", null, 44_100))?.label)

    @Test fun `formato de kHz`() {
        assertEquals("176,4", QualityBadge.formatKhz(176_400))
        assertEquals("88,2", QualityBadge.formatKhz(88_200))
        assertEquals("48", QualityBadge.formatKhz(48_000))
    }

    @Test fun `re-muestreo`() {
        assertEquals(true, info("FLAC", 24, 96_000).copy(outputSampleRateHz = 48_000).resampled)
        assertEquals(false, info("FLAC", 24, 96_000).copy(outputSampleRateHz = 96_000).resampled)
        assertNull(info("FLAC", 24, 96_000).resampled)
    }

    @Test fun `niveles de rendimiento`() {
        assertEquals(PerformanceTier.LIGHT, PerformanceTier.FULL.lower())
        assertEquals(PerformanceTier.MINIMAL, PerformanceTier.MINIMAL.lower())
        assertEquals(PerformanceTier.FULL, PerformanceTier.FULL.higher())
    }
}
