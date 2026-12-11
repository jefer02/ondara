package app.ondara.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.*

internal data class PreparedMix(val cueUs: Long, val endUs: Long, val resumeUs: Long, val audio: MixWindow, val equalPower: Boolean, val beatMatched: Boolean)

@UnstableApi
private fun stretch(pcm: ShortArray, offset: Int, frames: Int, rate: Int, channels: Int, speed: Double): ShortArray {
    val size = frames * channels
    if (abs(speed - 1) < .0001) return pcm.copyOfRange(offset, offset + size)
    val sonic = SonicAudioProcessor()
    sonic.setSpeed(speed.toFloat())
    sonic.configure(AudioProcessor.AudioFormat(rate, channels, C.ENCODING_PCM_16BIT))
    sonic.flush(AudioProcessor.StreamMetadata.DEFAULT)
    val input = ByteBuffer.allocateDirect(size * 2).order(ByteOrder.nativeOrder())
    input.asShortBuffer().put(pcm, offset, size)
    sonic.queueInput(input)
    sonic.queueEndOfStream()
    return sonic.output.order(ByteOrder.nativeOrder()).asShortBuffer().let { samples ->
        ShortArray(samples.remaining()).also { samples.get(it) }
    }
}

/** Sonic conserva la afinación. La velocidad vuelve a 1 en cuatro tramos durante el último pulso. O(n). */
@UnstableApi
internal fun renderMix(head: MixWindow, plan: BeatPlan, beatUs: Double, equalPower: Boolean): PreparedMix? {
    val rate = head.rate
    val channels = head.channels
    val frames = ((plan.endUs - plan.cueUs) * rate / 1_000_000).toInt()
    val entry = (((plan.entryUs - head.startUs) * rate) / 1_000_000).toInt()
    if (entry < 0 || frames <= 0) return null
    val output = ShortArray(frames * channels)
    val beatFrames = (beatUs * rate / 1_000_000).roundToInt()
    val rampStart = if (beatFrames > 0 && abs(plan.speed - 1) >= .0001) {
        ((frames - beatFrames / 4) / beatFrames * beatFrames).coerceAtLeast(0)
    } else frames
    var written = 0
    var source = entry
    var step = 0
    while (written < frames) {
        val locked = written < rampStart
        if (!locked) step++
        val target = when {
            locked && rampStart < frames -> minOf(rampStart, written + beatFrames)
            locked -> frames
            else -> rampStart + (frames - rampStart) * step / 4
        }
        val count = target - written
        if (count == 0) continue
        val speed = if (locked) plan.speed else 1 + (plan.speed - 1) * (1 - step / 4.0)
        val consumed = (count * speed).roundToInt()
        if (source + consumed > head.frames) return null
        // Ancla el ataque a la rejilla. Sonic modifica la parte posterior de cada pulso.
        val attack = if (locked && rampStart < frames) minOf(rate / 40, count / 4) else 0
        head.pcm.copyInto(output, written * channels, source * channels, (source + attack) * channels)
        val sustain = count - attack
        val block = stretch(head.pcm, (source + attack) * channels, consumed - attack, rate, channels,
            (consumed - attack).toDouble() / sustain)
        if (block.size < channels || abs(block.size / channels - sustain) > rate / 200) return null
        for (frame in 0 until sustain) {
            for (channel in 0 until channels) {
                output[(written + attack + frame) * channels + channel] =
                    block[minOf(frame, block.size / channels - 1) * channels + channel]
            }
        }
        // Suaviza el empalme entre los tramos de tempo sin desplazar los ataques.
        val joinFrames = minOf(count, rate / 500)
        if (written > 0) {
            for (frame in 0 until joinFrames) {
                for (channel in 0 until channels) {
                    val index = (written + frame) * channels + channel
                    val previous = output[(written - 1) * channels + channel]
                    output[index] = (previous + (output[index] - previous) * frame / joinFrames).toShort()
                }
            }
        }
        written = target
        source += consumed
    }
    // Empalma con muestras originales antes de volver al decodificador principal.
    val join = minOf(frames, rate / 200)
    for (frame in 0 until join) {
        for (channel in 0 until channels) {
            val index = (frames - join + frame) * channels + channel
            val original = head.pcm[(source - join + frame) * channels + channel]
            output[index] = (output[index] + (original - output[index]) * frame / join).toShort()
        }
    }
    return PreparedMix(plan.cueUs, plan.endUs, head.startUs + source * 1_000_000L / rate,
        MixWindow(output, rate, channels, 0), equalPower, beatUs > 0)
}

/** Cede graves a la pista que domina el fundido sin añadir latencia a la cadena. */
internal class MixBass {
    val outgoing = DoubleArray(2)
    val incoming = DoubleArray(2)
    fun reset() {
        outgoing.fill(0.0)
        incoming.fill(0.0)
    }
}

/** O(frames · canales). Interpola el PCM entrante a la frecuencia de la salida de la pista actual. */
internal fun blendPcm(
    mix: PreparedMix, timeUs: Long, rate: Int, channels: Int, frames: Int,
    bass: MixBass, read: (Int) -> Double, write: (Int, Double) -> Unit,
) {
    val incoming = mix.audio
    val lowPass = 1 - exp(-2 * PI * 110 / rate)
    for (frame in 0 until frames) {
        val elapsed = timeUs - mix.cueUs + frame * 1_000_000.0 / rate
        val index = elapsed * incoming.rate / 1_000_000
        if (index < 0 || index >= incoming.frames) continue
        val t = (elapsed / (mix.endUs - mix.cueUs)).coerceIn(0.0, 1.0)
        val curve = t * t * (3 - 2 * t)
        val a = if (mix.equalPower) cos(curve * PI / 2) else 1 - curve
        val b = if (mix.equalPower) sin(curve * PI / 2) else curve
        val headroom = max(1.0, a + b)
        val base = index.toInt()
        val following = minOf(base + 1, incoming.frames - 1)
        for (channel in 0 until channels) {
            val inputChannel = if (incoming.channels == 1) 0 else channel
            val first = if (channels == 1 && incoming.channels == 2) {
                (incoming.pcm[base * 2] + incoming.pcm[base * 2 + 1]) * .5
            } else incoming.pcm[base * incoming.channels + inputChannel].toDouble()
            val second = if (channels == 1 && incoming.channels == 2) {
                (incoming.pcm[following * 2] + incoming.pcm[following * 2 + 1]) * .5
            } else incoming.pcm[following * incoming.channels + inputChannel].toDouble()
            val sample = (first + (second - first) * (index - base)) / 32768
            val i = frame * channels + channel
            val original = read(i)
            bass.outgoing[channel] += lowPass * (original - bass.outgoing[channel])
            bass.incoming[channel] += lowPass * (sample - bass.incoming[channel])
            val lowTrim = if (mix.beatMatched) .45 else 0.0
            val sum = a * (original - lowTrim * curve * bass.outgoing[channel]) +
                b * (sample - lowTrim * (1 - curve) * bass.incoming[channel])
            write(i, (sum / headroom).coerceIn(-1.0, 32767.0 / 32768))
        }
    }
}
