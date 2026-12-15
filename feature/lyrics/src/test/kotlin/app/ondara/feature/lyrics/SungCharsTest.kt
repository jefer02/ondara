package app.ondara.feature.lyrics

import app.ondara.core.model.LyricLine
import app.ondara.core.model.LyricWord
import app.ondara.core.model.Lyrics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SungCharsTest {
    private val line = LyricLine(
        1000, 4000, "Up all night",
        listOf(LyricWord(1000, 1400, "Up "), LyricWord(1400, 2000, "all "), LyricWord(3000, 4000, "night")),
    )

    @Test
    fun `el foco es simétrico y el desenfoque se mantiene al llegar al máximo`() {
        val center = 20
        assertEquals(LyricFocus(true, 1f, 1.06f, 0f), lyricFocus(center, center))
        val values = listOf(5f, 8f) + List(18) { 12f }
        assertEquals(values, (1..20).map { lyricFocus(center + it, center).blur })
        assertEquals(values, (1..20).map { lyricFocus(center - it, center).blur })
        assertEquals(.35f, lyricFocus(39, center).alpha)
    }

    @Test
    fun `el indice sigue saltos hacia delante y atras y el texto plano queda sin foco`() {
        val lyrics = Lyrics(listOf(line, LyricLine(4000, 6000, "Otro verso")), synced = true, provider = "Prueba")
        assertEquals(-1, lyrics.activeLineIndex(999))
        assertEquals(1, lyrics.activeLineIndex(4000))
        assertEquals(0, lyrics.activeLineIndex(3999))
        assertEquals(-1, lyrics.copy(synced = false).activeLineIndex(5000))
    }

    @Test
    fun `la palabra activa respeta los limites y las pausas`() {
        val timeline = KaraokeTimeline(line)
        assertEquals(-1, timeline.activeWordIndex(999))
        assertEquals(0, timeline.activeWordIndex(1000))
        assertEquals(1, timeline.activeWordIndex(1400))
        assertEquals(-1, timeline.activeWordIndex(2000))
        assertEquals(2, timeline.activeWordIndex(3500))
        assertEquals(-1, timeline.activeWordIndex(4000))
    }

    @Test
    fun `la fraccion queda acotada e incluye marcas instantaneas`() {
        assertEquals(0f, lyricProgress(999, 1000, 2000))
        assertEquals(.5f, lyricProgress(1500, 1000, 2000))
        assertEquals(1f, lyricProgress(2001, 1000, 2000))
        assertEquals(1f, lyricProgress(1000, 1000, 1000))
    }

    @Test
    fun `el destino de desplazamiento nunca apunta al pie del proveedor`() {
        assertEquals(0, lyricScrollTarget(-1, 3))
        assertEquals(1, lyricScrollTarget(1, 3))
        assertEquals(2, lyricScrollTarget(3, 3))
        assertEquals(0, lyricScrollTarget(0, 0))
        assertEquals(12, lyricStagingRow(0, 16, 17))
        assertEquals(4, lyricStagingRow(16, 0, 17))
        assertEquals(null, lyricStagingRow(5, 8, 17))
    }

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
        assertEquals(false, timeline.hasWordTiming)
        assertEquals(0f, timeline.flashAt(1250, 160))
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
