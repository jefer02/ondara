package app.ondara.source.resolver

import app.ondara.core.model.AudioQuality
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class AudioSelectionTest {
    @Test
    fun `JGwWNGJdvx8 elige Opus 251 pese al promedio VBR`() {
        val aac = candidate(140, bitrate = 129_000, averageBitrate = 129_000)
        val opus = candidate(251, bitrate = 160_000, averageBitrate = 127_900)
        assertEquals(opus, listOf(aac, opus).pick(AudioQuality.HIGH))
        assertEquals(aac, listOf(opus, aac).pick(AudioQuality.ALTA))
        assertEquals(127_900, opus.toResolved("JGwWNGJdvx8", "innertube").bitrate)
    }

    @Test
    fun `ordena los itags conocidos aunque sus bitrates declarados se solapen`() {
        val ranked = listOf(141, 251, 140, 250, 249, 139).map { candidate(it, bitrate = 130_000) }
        ranked.indices.forEach { i ->
            assertEquals(ranked[i], ranked.drop(i).reversed().pick(AudioQuality.HIGH))
        }
        assertEquals(140, ranked.pick(AudioQuality.ALTA)?.itag)
        assertEquals(250, ranked.pick(AudioQuality.NORMAL)?.itag)
        assertEquals(249, ranked.pick(AudioQuality.LOW)?.itag)
        assertEquals(139, ranked.filter { it.itag != 249 }.pick(AudioQuality.LOW)?.itag)
    }

    @Test
    fun `los itags desconocidos usan el bitrate nominal y prefieren Opus al empatar`() {
        val aac = candidate(900, bitrate = 137_000, averageBitrate = 120_000)
        val opus = candidate(901, bitrate = 137_000, averageBitrate = 100_000, opus = true)
        val opusOverCap = candidate(null, bitrate = 160_001, averageBitrate = 128_000, opus = true)
        assertEquals(opus, listOf(aac, opus, opusOverCap).pick(AudioQuality.ALTA))
        assertEquals(opusOverCap, listOf(aac, opus, opusOverCap).pick(AudioQuality.HIGH))
    }

    @Test
    fun `si faltan formatos bajo el tope elige el de menor consumo conocido`() {
        val opus = candidate(251, bitrate = 155_000)
        val aac = candidate(140, bitrate = 131_000)
        val unknown = candidate(null, bitrate = 0)
        assertEquals(aac, listOf(unknown, opus, aac).pick(AudioQuality.LOW))
        assertEquals(unknown, listOf(unknown).pick(AudioQuality.LOW))
        assertNull(emptyList<AudioCandidate>().pick(AudioQuality.HIGH))
    }

    private fun candidate(itag: Int?, bitrate: Int, averageBitrate: Int? = null, opus: Boolean = itag != null && itag in 249..251) =
        AudioCandidate(
            url = "https://audio.example/$itag",
            mimeType = if (opus) "audio/webm; codecs=\"opus\"" else "audio/mp4; codecs=\"mp4a.40.2\"",
            bitrate = bitrate,
            contentLength = null,
            loudnessDb = null,
            itag = itag,
            averageBitrate = averageBitrate,
        )
}
