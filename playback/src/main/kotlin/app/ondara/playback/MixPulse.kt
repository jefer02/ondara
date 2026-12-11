package app.ondara.playback

import kotlin.math.abs
import kotlin.math.roundToLong

/** Estima el pulso local con ataques de energía repetidos, en tiempo de pista. Memoria y coste O(1). */
internal class MixPulse {
    private var average = 0f
    private var previous = 0f
    private var lastAttack = -1L
    private var interval = 0L
    private var matches = 0

    fun sample(position: Long, amplitude: Float) {
        val attack = amplitude > .015f && amplitude > average * 1.30f && amplitude > previous * 1.12f
        average += (amplitude - average) * .15f
        previous = amplitude
        if (!attack || lastAttack >= 0 && position - lastAttack < 280) return
        val gap = position - lastAttack
        if (lastAttack >= 0 && gap in 300L..950L) {
            if (abs(gap - interval) <= interval / 8) {
                interval = (interval * 3 + gap) / 4
                matches++
            } else {
                interval = gap
                matches = 1
            }
        } else {
            matches = 0
        }
        lastAttack = position
    }

    fun nearestCue(target: Long, position: Long): Long? {
        if (matches < 3 || position - lastAttack !in 0L..interval * 2) return null
        return lastAttack + ((target - lastAttack).toDouble() / interval).roundToLong() * interval
    }
}
