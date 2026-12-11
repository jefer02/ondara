package app.ondara.playback

import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import app.ondara.playback.audio.UsbPcm
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** Opera antes del DSP sobre PCM del renderer. El offset se fija al emitir la primera muestra del periodo. */
@UnstableApi
internal class SinkMix(private val transition: MixTransition, private val cleanOutput: () -> Boolean = { false }) {
    private val periods = LinkedHashMap<Long, Any>()
    var offsetUs = 0L
    private var committed: ArmedMix? = null
    private var coveredToUs = Long.MIN_VALUE
    private var storage: ByteBuffer? = null
    private val bass = MixBass()

    fun stream(offset: Long, uid: Any) {
        periods[offset] = uid
        if (periods.size > 6) periods.remove(periods.keys.first())
    }

    fun flush() {
        committed = null
        coveredToUs = Long.MIN_VALUE
        bass.reset()
    }

    fun buffer(input: ByteBuffer, timestampUs: Long, format: Format): ByteBuffer {
        if (cleanOutput()) return input
        val uid = periods[offsetUs] ?: return input
        val pcm = UsbPcm.from(format) ?: return input
        val channels = format.channelCount
        if (channels !in 1..2 || format.sampleRate <= 0) return input
        val timeUs = timestampUs - offsetUs
        val frameBytes = pcm.bytes * channels
        val frames = input.remaining() / frameBytes
        val endUs = timeUs + frames * 1_000_000L / format.sampleRate
        val previous = committed
        val selection = transition.selection
        val armed = selection.armed
        if (previous != null && uid == previous.pair.to && (armed === previous || selection.arrived == uid) &&
            coveredToUs >= previous.audio.endUs - 25_000) {
            val drop = ((previous.audio.resumeUs - timeUs).coerceAtLeast(0) * format.sampleRate / 1_000_000)
                .coerceAtMost(frames.toLong()).toInt()
            input.position(input.position() + drop * frameBytes)
            if (drop < frames) flush()
            return input
        }
        if (armed == null || uid != armed.pair.from || endUs <= armed.audio.cueUs || timeUs >= armed.audio.endUs) return input
        // Si el plan llegó tarde, el comienzo del solapamiento ya está en la cola del AudioTrack.
        if (previous !== armed && timeUs > armed.audio.cueUs + 10_000) return input
        val output = storage?.takeIf { it.capacity() >= input.remaining() }
            ?: ByteBuffer.allocateDirect(input.remaining()).order(ByteOrder.nativeOrder()).also { storage = it }
        output.clear()
        output.put(input.duplicate()).flip()
        if (previous !== armed) bass.reset()
        blendPcm(armed.audio, timeUs, format.sampleRate, channels, frames, bass,
            { readPcm(output, it * pcm.bytes, pcm) },
            { sample, value -> writePcm(output, sample * pcm.bytes, pcm, value) })
        committed = armed
        coveredToUs = endUs
        return output
    }

    private fun readPcm(buffer: ByteBuffer, i: Int, pcm: UsbPcm): Double = when (pcm) {
        UsbPcm.INT16 -> buffer.getShort(i) / 32768.0
        UsbPcm.INT24 -> ((buffer.get(i).toInt() and 255) or ((buffer.get(i + 1).toInt() and 255) shl 8) or
            (buffer.get(i + 2).toInt() shl 16)) / 8388608.0
        UsbPcm.INT32 -> buffer.getInt(i) / 2147483648.0
        UsbPcm.FLOAT -> buffer.getFloat(i).toDouble()
    }

    private fun writePcm(buffer: ByteBuffer, i: Int, pcm: UsbPcm, value: Double) {
        when (pcm) {
            UsbPcm.INT16 -> buffer.putShort(i, (value * 32768).roundToInt().toShort())
            UsbPcm.INT24 -> {
                val sample = (value * 8388608).roundToInt()
                for (byte in 0..2) buffer.put(i + byte, (sample shr (byte * 8)).toByte())
            }
            UsbPcm.INT32 -> buffer.putInt(i, (value * 2147483648).roundToInt())
            UsbPcm.FLOAT -> buffer.putFloat(i, value.toFloat())
        }
    }
}
