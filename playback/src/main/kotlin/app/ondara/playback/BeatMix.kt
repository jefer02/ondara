package app.ondara.playback

import kotlin.math.*

/** Ventana PCM acotada. Los índices y la envolvente se refieren al tiempo de la pista. */
internal class MixWindow(val pcm: ShortArray, val rate: Int, val channels: Int, val startUs: Long) {
    val frames = pcm.size / channels
    val durationUs = frames * 1_000_000L / rate
    fun envelope(): DoubleArray {
        val hop = rate / 200
        return DoubleArray(frames / hop) { bin ->
            var energy = 0.0
            for (i in bin * hop * channels until (bin + 1) * hop * channels step channels) {
                val sample = pcm[i] / 32768.0
                energy += sample * sample
            }
            sqrt(energy / hop)
        }
    }
}

internal data class PulseGrid(val beatUs: Double, val phaseUs: Long, val confidence: Double, val barPhase: Int?)

/** Ajuste de rejilla sobre ataques, O(n + 240·a) para n bloques y a ataques, memoria O(n). */
internal fun detectGrid(energy: DoubleArray, hopUs: Double): PulseGrid? {
    val attacks = mutableListOf<Int>()
    val weights = mutableListOf<Double>()
    var floor = .0
    for (i in 1 until energy.size) {
        val rise = energy[i] - energy[i - 1]
        floor += (.04 * (energy[i] - floor))
        if (rise < max(.012, floor * .40)) continue
        if (attacks.isNotEmpty() && (i - attacks.last()) * hopUs < 85_000) {
            if (rise > weights.last()) {
                attacks[attacks.lastIndex] = i
                weights[weights.lastIndex] = rise
            }
        } else {
            attacks.add(i)
            weights.add(rise)
        }
    }
    if (attacks.size < 7) return null
    var best: PulseGrid? = null
    val total = weights.sum()
    for (bpmHalf in 144..360) {
        val beat = 120_000_000.0 / bpmHalf
        var x = .0
        var y = .0
        for (i in attacks.indices) {
            val angle = attacks[i] * hopUs / beat * 2 * PI
            x += cos(angle) * weights[i]
            y += sin(angle) * weights[i]
        }
        val phase = atan2(y, x) * beat / (2 * PI)
        val bars = DoubleArray(4)
        val counts = IntArray(4)
        val occupied = HashSet<Int>()
        for (i in attacks.indices) {
            val offset = (attacks[i] * hopUs - phase) / beat
            val k = offset.roundToInt()
            if (abs(offset - k) > .10) continue
            occupied.add(k)
            bars[Math.floorMod(k, 4)] += weights[i]
            counts[Math.floorMod(k, 4)]++
        }
        if (occupied.size < 7) continue
        val coverage = occupied.size.toDouble() / (occupied.max() - occupied.min() + 1)
        val score = hypot(x, y) / total * coverage
        if (score < .62 || score <= (best?.confidence ?: .0)) continue
        for (i in bars.indices) bars[i] /= counts[i].coerceAtLeast(1)
        val strongest = bars.indices.maxBy { bars[it] }
        val downbeat = strongest.takeIf { counts.all { n -> n >= 2 } &&
            bars[it] > bars.filterIndexed { index, _ -> index != it }.max() * 1.35 }
        best = PulseGrid(beat, phase.roundToLong(), score, downbeat)
    }
    return best
}

internal data class BeatPlan(val cueUs: Long, val entryUs: Long, val endUs: Long, val speed: Double)

internal fun planBeats(tail: MixWindow, head: MixWindow, a: PulseGrid, b: PulseGrid): BeatPlan? {
    val speed = b.beatUs / a.beatUs
    if (abs(speed - 1) > .055) return null
    val end = tail.startUs + tail.durationUs
    val energy = head.envelope()
    val firstSound = energy.indexOfFirst { it > .025 }.coerceAtLeast(0) * (head.rate / 200) * 1_000_000L / head.rate
    val desired = if (min(a.confidence, b.confidence) > .82) 8 else 4
    var result: BeatPlan? = null
    var best = Double.NEGATIVE_INFINITY
    val tailEnergy = tail.envelope()
    for (i in 0..(tail.durationUs / a.beatUs).toInt()) {
        val relative = (a.phaseUs + i * a.beatUs).roundToLong()
        val cue = tail.startUs + relative
        val length = end - cue
        if (relative < 0 || length !in 1_500_000..6_000_000) continue
        for (j in 0..12) {
            val entry = (b.phaseUs + j * b.beatUs).roundToLong()
            if (entry !in 0..firstSound + 120_000 || entry + length * speed + 100_000 > head.durationUs) continue
            val bin = (relative * tail.rate / 1_000_000 / (tail.rate / 200)).toInt()
            // Cambios de nivel sostenidos alrededor del golpe suelen indicar un límite de sección.
            val binsPerBeat = (a.beatUs / ((tail.rate / 200) * 1_000_000.0 / tail.rate)).roundToInt()
            val before = meanEnergy(tailEnergy, bin - binsPerBeat, bin)
            val after = meanEnergy(tailEnergy, bin, bin + binsPerBeat)
            val boundary = abs(before - after)
            val score = (if (a.barPhase == i % 4) 2 else 0) + (if (b.barPhase == j % 4) 2 else 0) +
                boundary - abs(length / a.beatUs - desired) * .25 - abs(entry - firstSound) / b.beatUs
            if (score > best) {
                best = score
                result = BeatPlan(cue, entry + head.startUs, end, speed)
            }
        }
    }
    return result
}


private fun meanEnergy(energy: DoubleArray, start: Int, end: Int): Double {
    val left = start.coerceIn(0, energy.size)
    val right = end.coerceIn(left, energy.size)
    var sum = 0.0
    for (i in left until right) sum += energy[i]
    return sum / (right - left).coerceAtLeast(1)
}
