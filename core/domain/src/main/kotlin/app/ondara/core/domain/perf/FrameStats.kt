package app.ondara.core.domain.perf

/** Últimas N duraciones. Alta y porcentaje O(1), percentil O(B), memoria O(N+B), B = 101. */
class FrameStats(private val capacity: Int = 300) {
    init { require(capacity > 0) }

    private val durations = LongArray(capacity)
    private val slow = BooleanArray(capacity)
    private val histogram = FrameHistogram()
    private var cursor = 0
    private var count = 0
    private var janks = 0

    fun add(durationNs: Long, isJank: Boolean) {
        if (count == capacity) {
            histogram.remove(durations[cursor])
            if (slow[cursor]) janks--
        } else {
            count++
        }
        durations[cursor] = durationNs
        slow[cursor] = isJank
        histogram.add(durationNs)
        if (isJank) janks++
        cursor = (cursor + 1) % capacity
    }

    fun jankPercent(): Float = if (count == 0) 0f else 100f * janks / count

    fun p95Ms(): Float = histogram.p95Ms(count.toLong())

    fun clear() {
        histogram.clear()
        cursor = 0
        count = 0
        janks = 0
    }
}

/** Distribución de una ventana completa, incluso a 120 Hz. Alta/baja O(1), percentil y borrado O(B). */
internal class FrameHistogram {
    private val bins = IntArray(101)

    fun add(ns: Long) { bins[bucket(ns)]++ }
    fun remove(ns: Long) { bins[bucket(ns)]-- }
    fun clear() = bins.fill(0)

    /** Extremo inferior de la cubeta del rango ceil(0,95 × N), saturado a 100 ms. */
    fun p95Ms(count: Long): Float {
        var remaining = count - count / 20
        for (i in bins.indices) {
            remaining -= bins[i]
            if (remaining <= 0) return i.toFloat()
        }
        return 100f
    }

    private fun bucket(ns: Long) = (ns / 1_000_000L).coerceIn(0L, 100L).toInt()
}
