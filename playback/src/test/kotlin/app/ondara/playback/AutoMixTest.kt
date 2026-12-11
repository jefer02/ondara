package app.ondara.playback

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

@UnstableApi
class AutoMixTest {
    private val rate = 16_000
    private val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
        .setSampleRate(rate).setChannelCount(1).setPcmEncoding(C.ENCODING_PCM_16BIT).build()

    private fun percussion(bpm: Double, offsetMs: Int): MixWindow {
        val interval = 60.0 * rate / bpm
        val pcm = ShortArray(rate * 14)
        for (beat in 0..28) {
            val start = offsetMs * rate / 1000 + (beat * interval).roundToInt()
            for (i in 0 until rate / 50) {
                if (start + i >= pcm.size) break
                val amplitude = if (beat % 4 == 0) 32_700 else 21_000
                pcm[start + i] = (amplitude * sin(i * .24) * (1 - i / (rate / 50.0))).toInt().toShort()
            }
        }
        return MixWindow(pcm, rate, 1, 0)
    }

    @Test fun sincronizaPcmConDesfaseYTemposDistintos() {
        val outgoing = percussion(120.0, 80)
        val incoming = percussion(124.0, 215)
        val a = requireNotNull(detectGrid(outgoing.envelope(), 5_000.0))
        val b = requireNotNull(detectGrid(incoming.envelope(), 5_000.0))
        val plan = requireNotNull(planBeats(outgoing, incoming, a, b))
        assertEquals(120.0, 60_000_000 / a.beatUs, .5)
        assertEquals(124.0, 60_000_000 / b.beatUs, .5)
        assertTrue(abs(plan.speed - 1) > .02)
        val prepared = requireNotNull(renderMix(incoming, plan, a.beatUs, false))
        val transition = MixTransition()
        val pair = MixPair("actual", "siguiente")
        transition.select(pair)
        transition.publish(pair, prepared)
        val sink = SinkMix(transition)
        sink.stream(0, pair.from)
        val start = (plan.cueUs * rate / 1_000_000).toInt()
        val input = ByteBuffer.allocate((outgoing.frames - start) * 2).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(outgoing.pcm, start, outgoing.frames - start)
        val mixed = sink.buffer(input, start * 1_000_000L / rate, format).asShortBuffer()
        val frames = ShortArray(mixed.remaining()).also { mixed.get(it) }
        assertTrue(frames.all { abs(it.toInt()) < 32767 })
        // Cada golpe central debe aparecer en una sola ventana de ±25 ms de la rejilla saliente.
        for (beat in 2..5) {
            val expected = (beat * a.beatUs * rate / 1_000_000).toInt()
            if (expected + rate / 8 >= frames.size) break
            val peaks = (expected - rate / 8 until expected + rate / 8).filter { abs(frames[it].toInt()) > 5_000 }
            assertTrue(peaks.isNotEmpty())
            assertTrue(peaks.all { abs(it - expected) < rate / 40 }, "Golpe doble o fuera de fase en pulso $beat")
            val stretched = prepared.audio.pcm
            assertTrue((expected - rate / 40 until expected + rate / 40).any { abs(stretched[it].toInt()) > 8_000 })
        }
        transition.select(null, arrived = pair.to)
        val streamOffset = 20_000_000L
        sink.stream(streamOffset, pair.to)
        sink.offsetUs = streamOffset
        val next = ByteBuffer.allocate(incoming.frames * 2)
        sink.buffer(next, streamOffset, format)
        assertEquals((prepared.resumeUs * rate / 1_000_000).toInt() * 2, next.position())
    }

    @Test fun usaElFundidoConfiguradoConRitmoIncierto() {
        val silence = MixWindow(ShortArray(rate * 14), rate, 1, 6_000_000)
        val head = percussion(124.0, 215)
        fun decide(seconds: Int) = chooseMix(silence, head, 20_000_000, seconds, false) {
            detectGrid(it.envelope(), 5_000.0)
        }
        assertNull(decide(0))
        val fallback = requireNotNull(decide(3))
        assertEquals(17_000_000L, fallback.cueUs)
        assertTrue(fallback.equalPower)
        assertFalse(fallback.beatMatched)
    }

    @Test fun cambioDeColaInvalidaLaPrecargaAnterior() {
        val state = MixTransition()
        val old = MixPair("actual", "anterior")
        val next = MixPair("actual", "nuevo")
        val pcm = requireNotNull(fallbackMix(percussion(120.0, 100), 20_000_000, 3, false))
        state.select(old)
        state.select(next)
        state.publish(old, pcm)
        assertNull(state.selection.armed)
        state.publish(next, pcm)
        assertEquals(next, state.selection.armed?.pair)
        val samePairAfterSeek = next.copy()
        state.select(samePairAfterSeek, force = true)
        state.publish(next, pcm)
        assertNull(state.selection.armed)
    }
}
