package app.ondara.core.domain.audio

import kotlin.math.abs

/** Escena binaural estéreo: retardo fraccional y sombra de la cabeza en el oído lejano. */
internal class StereoStage(sampleRate: Int) {
    private val maxDelay = sampleRate * 0.00065
    private val historyL = DoubleArray(maxDelay.toInt() + 2)
    private val historyR = DoubleArray(historyL.size)
    private var cursor = 0
    private var filteredL = 0.0
    private var filteredR = 0.0
    var left = 0.0
        private set
    var right = 0.0
        private set

    fun process(l: Double, r: Double, pan: Double, distance: Double, damping: Double) {
        historyL[cursor] = l
        historyR[cursor] = r
        val delay = abs(pan) * maxDelay
        val farGain = 1.0 - abs(pan) * 0.55
        val earL = if (pan > 0) delayed(historyL, delay) * farGain else l
        val earR = if (pan < 0) delayed(historyR, delay) * farGain else r
        filteredL = earL + damping * (filteredL - earL)
        filteredR = earR + damping * (filteredR - earR)
        left = filteredL * distance
        right = filteredR * distance
        if (++cursor == historyL.size) cursor = 0
    }

    private fun delayed(history: DoubleArray, delay: Double): Double {
        val whole = delay.toInt()
        val index = (cursor - whole + history.size) % history.size
        val older = if (index == 0) history.lastIndex else index - 1
        return history[index] + (history[older] - history[index]) * (delay - whole)
    }
}
