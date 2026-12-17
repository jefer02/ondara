package app.ondara.playback

import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import app.ondara.playback.audio.UsbPcm
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Opera antes del DSP sobre PCM del renderer. El offset se fija al emitir la primera muestra del periodo. */
@UnstableApi
internal class SinkMix(
    private val transition: MixTransition,
    private val cleanOutput: () -> Boolean = { false },
    private val onMixing: (Boolean) -> Unit = {},
) {
    private val offsets = LongArray(8)
    private val periods = arrayOfNulls<Any>(offsets.size)
    private var nextPeriod = 0
    var offsetUs = 0L
    private var committed: ArmedMix? = null
    private var coveredToUs = Long.MIN_VALUE
    private val storage = ByteBuffer.allocateDirect(512 * 1024).order(ByteOrder.nativeOrder())
    var resumed = false
        private set
    private var mixing = false

    fun stream(offset: Long, uid: Any) {
        val existing = periodIndex(offset)
        val slot = if (existing >= 0) existing else nextPeriod
        offsets[slot] = offset
        periods[slot] = uid
        if (existing < 0) nextPeriod = (slot + 1) % periods.size
    }

    private fun periodIndex(offset: Long): Int {
        for (i in offsets.indices) if (offsets[i] == offset && periods[i] != null) return i
        return -1
    }

    fun flush() {
        reportMix(false)
        committed = null
        coveredToUs = Long.MIN_VALUE
        resumed = false
    }

    private fun reportMix(active: Boolean) {
        if (mixing == active) return
        mixing = active
        onMixing(active)
    }

    fun buffer(input: ByteBuffer, timestampUs: Long, format: Format): ByteBuffer {
        resumed = false
        if (cleanOutput()) return input
        val index = periodIndex(offsetUs)
        if (index < 0) return input
        val position = checkNotNull(periods[index])
        val pcm = UsbPcm.from(format) ?: return input
        return if (format.channelCount in 1..2 && format.sampleRate > 0) {
            applyMix(input, timestampUs - offsetUs, format, position, pcm)
        } else input
    }

    private fun applyMix(input: ByteBuffer, timeUs: Long, format: Format, uid: Any, pcm: UsbPcm): ByteBuffer {
        val selection = transition.selection
        val armed = selection.armed
        val channels = format.channelCount
        val frameBytes = pcm.bytes * channels
        val frames = input.remaining() / frameBytes
        val endUs = timeUs + frames * 1_000_000L / format.sampleRate
        val previous = committed
        // El renderer puede entregar el periodo entrante antes de que la sesión publique el cambio de pista.
        // Una vez emitida la mezcla, solo la identidad del periodo y un flush gobiernan el traspaso.
        if (previous != null && uid != previous.pair.from) {
            if (uid == previous.pair.to) {
                resume(previous, input, timeUs, format.sampleRate, frameBytes, frames)
                return input
            }
            flush()
        }
        val plan = previous?.takeIf { uid == it.pair.from } ?: armed
        val fits = input.remaining() <= storage.capacity()
        if (plan == null || !fits || uid != plan.pair.from || !overlaps(plan.audio, timeUs, endUs)) {
            reportMix(false)
            return input
        }
        // Si el plan llegó tarde, el comienzo del solapamiento ya está en la cola del AudioTrack.
        if (previous !== plan && timeUs > plan.audio.cueUs + 1_000_000L / format.sampleRate) return input
        val output = storage
        output.clear()
        val start = input.position()
        output.put(input).flip()
        input.position(start)
        blendPcm(plan.audio, timeUs, format.sampleRate, channels, frames,
            { readPcm(output, it * pcm.bytes, pcm) },
            { sample, value -> writePcm(output, sample * pcm.bytes, pcm, value) })
        reportMix(true)
        committed = plan
        coveredToUs = minOf(endUs, plan.audio.cueUs + plan.audio.audio.durationUs)
        return output
    }

    private fun overlaps(audio: PreparedMix, startUs: Long, endUs: Long): Boolean =
        endUs > audio.cueUs && startUs < audio.cueUs + audio.audio.durationUs

    private fun resume(
        previous: ArmedMix, input: ByteBuffer, timeUs: Long, rate: Int, frameBytes: Int, frames: Int,
    ) {
        val window = previous.audio
        val heardUs = (coveredToUs - window.cueUs).coerceIn(0, window.audio.durationUs)
        val resumeUs = window.audio.startUs + heardUs
        val drop = ((resumeUs - timeUs).coerceAtLeast(0) * rate / 1_000_000.0)
            .roundToLong().coerceAtMost(frames.toLong()).toInt()
        input.position(input.position() + drop * frameBytes)
        if (drop < frames) {
            flush()
            resumed = true
        }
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
