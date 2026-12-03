// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · eq/audio/ReverbAudioProcessor.kt, EightDAudioProcessor.kt, LoudnessAudioProcessor.kt
package app.ondara.core.domain.audio

import app.ondara.core.model.AudioLabSettings
import kotlin.math.*

/** Estado por reproductor. El limitador de EffectsEngine recibe la mezcla completa. */
internal class LabDsp(private val rate: Int, channels: Int) {
    private val sides = minOf(2, channels)
    private val combs = Array(sides) { side -> Array(CombTuning.size) { i ->
        Comb(((CombTuning[i] + side * StereoSpread) * rate / 44100.0).roundToInt())
    } }
    private val diffusers = Array(sides) { side -> Array(AllpassTuning.size) { i ->
        Allpass(((AllpassTuning[i] + side * StereoSpread) * rate / 44100.0).roundToInt())
    } }
    private val predelay = FloatArray((rate * MaxPreDelayMs / 1000).toInt() + 2)
    private var write = 0
    private var delay = 0.0
    private var cutoff = 0.0
    private var previous = 0f
    private var highPassed = 0f
    private val reflected = FloatArray(sides)
    private var wet = 0.6
    private var dry = 1.0
    private var width = 1.0
    private var settings = AudioLabSettings()
    private var phase = 0.0
    private var room = 0.0
    private var pan = 0.0
    private var volume = 1.0
    private var volumeTarget = 1.0
    private var gain = 1.0
    private var gainTarget = 1.0
    private var envelope = 0.0
    private var counter = 0
    private val step = 1.0 / (rate * 0.05)
    private val release = exp(-1.0 / (rate * 0.12))

    fun configure(next: AudioLabSettings, position: Float, immediate: Boolean) {
        settings = next
        cutoff = exp(-2 * PI * next.lowCutHz.coerceIn(20f, 1000f) / rate)
        volumeTarget = next.volumeGain(position).toDouble()
        for (bank in combs) for (comb in bank) {
            comb.set(OffsetRoom + ScaleRoom * next.roomSize.coerceIn(0f, 1f), ScaleDamp * next.damping.coerceIn(0f, 1f))
        }
        if (immediate) volume = volumeTarget
    }

    private fun approach(value: Double, target: Double) = value + (target - value).coerceIn(-step, step)

    fun process(frame: DoubleArray) {
        val s = settings
        room = approach(room, max(if (s.reverb) s.mix else 0f, if (s.eightD && sides == 2) s.orbitReverb else 0f).coerceIn(0f, 1f).toDouble())
        if (room > 0) {
            val send = ((frame[0] + frame[sides - 1]) * FixedGain).toFloat()
            predelay[write] = send
            delay += (s.preDelayMs.coerceIn(0f, 120f) * rate / 1000 - delay).coerceIn(-0.25, 0.25)
            val read = (write - delay.toInt() + predelay.size) % predelay.size
            val older = (read - 1 + predelay.size) % predelay.size
            val delayed = (predelay[read] + (predelay[older] - predelay[read]) * (delay % 1)).toFloat()
            write = (write + 1) % predelay.size
            highPassed = (cutoff * (highPassed + delayed - previous)).toFloat()
            previous = delayed
            wet = approach(wet, s.wet.coerceIn(0f, 1f).toDouble())
            dry = approach(dry, s.dry.coerceIn(0f, 1f).toDouble())
            width = approach(width, s.width.coerceIn(0f, 1f).toDouble())
            for (side in 0 until sides) {
                var wet = 0f
                for (comb in combs[side]) wet += comb.process(highPassed + AntiDenormal)
                for (diffuser in diffusers[side]) wet = diffuser.process(wet)
                reflected[side] = wet
            }
            for (side in 0 until sides) {
                val reflection = reflected[side] * (1 + width) / 2 + reflected[sides - 1 - side] * (1 - width) / 2
                frame[side] += room * (reflection * wet * ScaleWet + frame[side] * (dry - 1))
            }
        }
        pan = approach(pan, if (s.eightD) s.depth.coerceIn(0f, 1f).toDouble() else 0.0)
        if (pan > 0 && frame.size == 2) {
            val theta = (sin(phase) + 1) * PI / 4
            frame[0] *= 1 + pan * (cos(theta) - 1)
            frame[1] *= 1 + pan * (sin(theta) - 1)
            phase = (phase + 2 * PI * s.rotation.coerceIn(0.05f, 0.5f) / rate) % (2 * PI)
        }
        if (s.loudness) {
            envelope = max(frame.maxOf { abs(it) }, envelope * release)
            if (counter++ % 16 == 0) {
                val compression = s.compression.coerceIn(0f, 1f)
                val threshold = -10 - 24 * compression
                val slope = 1 - 1 / (1 + 3 * compression)
                val reduction = min(0.0, threshold - 20 * log10(max(envelope, 1e-6))) * slope
                gainTarget = 10.0.pow((s.boostDb.coerceIn(0f, 12f) - threshold * slope * 0.5 + reduction) / 20)
            }
        } else gainTarget = 1.0
        gain = approach(gain, gainTarget)
        volume = approach(volume, volumeTarget)
        for (i in frame.indices) frame[i] *= gain * volume
    }
    private class Comb(size: Int) {
        private val line = FloatArray(size.coerceAtLeast(1))
        private var index = 0
        private var store = 0f
        private var feedback = 0.84f
        private var damp1 = 0.2f
        private var damp2 = 0.8f

        fun set(feedback: Float, damp: Float) {
            this.feedback = feedback
            damp1 = damp
            damp2 = 1f - damp
        }

        fun process(input: Float): Float {
            val output = line[index]
            store = output * damp2 + store * damp1
            line[index] = input + store * feedback
            index = if (index + 1 == line.size) 0 else index + 1
            return output
        }

        fun clear() {
            line.fill(0f)
            store = 0f
        }
    }

    private class Allpass(size: Int) {
        private val line = FloatArray(size.coerceAtLeast(1))
        private var index = 0

        fun process(input: Float): Float {
            val buffered = line[index]
            line[index] = input + buffered * 0.5f
            index = if (index + 1 == line.size) 0 else index + 1
            return buffered - input
        }

        fun clear() = line.fill(0f)
    }

    companion object {


        // jezar's freeverb tunings, in samples at 44.1 khz
        private val CombTuning = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617)
        private val AllpassTuning = intArrayOf(556, 441, 341, 225)
        private const val StereoSpread = 23
        private const val FixedGain = 0.015f
        private const val ScaleWet = 3f
        private const val ScaleDamp = 0.4f
        private const val ScaleRoom = 0.28f
        private const val OffsetRoom = 0.7f
        private const val MaxPreDelayMs = 150f
        private const val ToggleSeconds = 0.15f
        private const val AntiDenormal = 1e-18f

    }
}
