package app.ondara.feature.lyrics

import app.ondara.core.model.LyricLine
import app.ondara.core.model.LyricWord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SungCharsTest {
    private val line = LyricLine(
        1000, 4000, "Up all night",
        listOf(LyricWord(1000, 1400, "Up "), LyricWord(1400, 2000, "all "), LyricWord(3000, 4000, "night")),
    )

    @Test
    fun `progress advances word by word and interpolates inside a word`() {
        assertEquals(0f, KaraokeTimeline(line).offsetAt(500))
        assertEquals(1.5f, KaraokeTimeline(line).offsetAt(1200), 1e-4f)
        assertEquals(3f, KaraokeTimeline(line).offsetAt(1400), 1e-4f)
        assertEquals(5f, KaraokeTimeline(line).offsetAt(1700), 1e-4f)
        // Silencio entre palabras: el barrido se detiene al final de la anterior.
        assertEquals(7f, KaraokeTimeline(line).offsetAt(2500), 1e-4f)
        assertEquals(9.5f, KaraokeTimeline(line).offsetAt(3500), 1e-4f)
        assertEquals(12f, KaraokeTimeline(line).offsetAt(9000), 1e-4f)
    }

    @Test
    fun `line-synced lyrics progressively light up the characters`() {
        val timeline = KaraokeTimeline(LyricLine(1000, 2000, "Hola, luna!", translation = "Hello, moon!"))
        assertEquals(0f, timeline.offsetAt(999))
        assertEquals(2.75f, timeline.offsetAt(1250))
        assertEquals(8.25f, timeline.offsetAt(1750))
        assertEquals(11f, timeline.offsetAt(2000))
    }
    @Test
    fun `timed words align past punctuation and spaces omitted by the provider`() {
        val timeline = KaraokeTimeline(LyricLine(
            0, 2000, "Hola, luna!", listOf(LyricWord(0, 800, "Hola"), LyricWord(1000, 2000, "luna")),
        ))
        assertEquals(4f, timeline.offsetAt(900))
        assertEquals(8f, timeline.offsetAt(1500))
        assertEquals(11f, timeline.offsetAt(2000))
    }

    @Test
    fun `glyph ranges keep a decomposed accent and supplementary character together`() {
        val timeline = KaraokeTimeline(LyricLine(0, 1000, "a\u0301🎵"))
        assertEquals(0..1, timeline.glyphAt(1))
        assertEquals(2..3, timeline.glyphAt(3))
        assertEquals(2f, timeline.offsetAt(500))
    }
}
