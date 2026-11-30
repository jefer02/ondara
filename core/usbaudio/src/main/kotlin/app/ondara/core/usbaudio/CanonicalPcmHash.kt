package app.ondara.core.usbaudio

/** xxHash64 de las muestras enteras con signo normalizadas a int32 little endian. Espacio O(1). */
class CanonicalPcmHash(private val containerBytes: Int, private val validBits: Int, private val channels: Int) {
    init {
        require(containerBytes in 1..4 && validBits in 1..containerBytes * 8 && channels > 0)
    }

    private val lanes = LongArray(4)
    private val words = IntArray(8)
    private var samples = 0L
    private var partial = 0
    private var partialBytes = 0

    init { reset() }

    fun reset() {
        lanes[0] = P1 + P2
        lanes[1] = P2
        lanes[2] = 0
        lanes[3] = -P1
        samples = 0
        partial = 0
        partialBytes = 0
    }

    /** Acepta fragmentos incluso dentro de una muestra o un fotograma. O(n) en bytes. */
    fun update(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        require(length >= 0 && offset in 0..data.size - length)
        for (i in offset until offset + length) {
            partial = partial or (data.u8(i) shl (8 * partialBytes++))
            if (partialBytes != containerBytes) continue
            words[(samples % 8).toInt()] = (partial shl (32 - 8 * containerBytes)) shr (32 - validBits)
            partial = 0
            partialBytes = 0
            samples++
            if (samples % 8 == 0L) {
                for (lane in lanes.indices) lanes[lane] = mix(lanes[lane], pair(lane * 2))
            }
        }
    }

    fun hashedFrames(): Long = samples / channels

    /** Finaliza una copia implícita del estado sin interrumpir el flujo. O(1). */
    fun hashValue(): Long {
        var h = P5
        if (samples >= 8) {
            h = lanes[0].rotateLeft(1) + lanes[1].rotateLeft(7) + lanes[2].rotateLeft(12) + lanes[3].rotateLeft(18)
            for (lane in lanes) h = (h xor mix(0, lane)) * P1 + P4
        }
        h += samples * 4
        val tail = (samples % 8).toInt()
        var i = 0
        while (i + 1 < tail) {
            h = (h xor mix(0, pair(i))).rotateLeft(27) * P1 + P4
            i += 2
        }
        if (i < tail) h = (h xor (unsignedWord(i) * P1)).rotateLeft(23) * P2 + P3
        h = (h xor (h ushr 33)) * P2
        h = (h xor (h ushr 29)) * P3
        return h xor (h ushr 32)
    }

    private fun unsignedWord(i: Int) = words[i].toLong() and 0xffffffffL
    private fun pair(i: Int) = unsignedWord(i) or (unsignedWord(i + 1) shl 32)

    private companion object {
        const val P1 = -7046029288634856825L
        const val P2 = -4417276706812531889L
        const val P3 = 1609587929392839161L
        const val P4 = -8796714831421723037L
        const val P5 = 2870177450012600261L
        fun mix(h: Long, value: Long) = (h + value * P2).rotateLeft(31) * P1
    }
}
