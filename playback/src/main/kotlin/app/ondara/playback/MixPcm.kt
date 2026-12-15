package app.ondara.playback

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

internal data class MixWindow(val pcm: ShortArray, val rate: Int, val channels: Int, val startUs: Long) {
    val frames: Int get() = pcm.size / channels
    val durationUs: Long get() = frames * 1_000_000L / rate
}

internal data class PreparedMix(
    val cueUs: Long, val endUs: Long, val audio: MixWindow,
    val equalPower: Boolean,
)

/** O(frames · canales). Interpola el PCM entrante a la frecuencia de la salida de la pista actual. */
internal inline fun blendPcm(
    mix: PreparedMix, timeUs: Long, rate: Int, channels: Int, frames: Int,
    read: (Int) -> Double, write: (Int, Double) -> Unit,
) {
    val incoming = mix.audio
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
            val sum = a * original + b * sample
            write(i, (sum / headroom).coerceIn(-1.0, 32767.0 / 32768))
        }
    }
}
