package app.ondara.core.usbaudio

/**
 * Reparto de fotogramas de audio en paquetes isócronos sin deriva (v6 `usb-driver-propio`).
 *
 * Un DAC en modo adaptativo/síncrono espera exactamente `frecuencia / paquetes_por_segundo` fotogramas por paquete
 * de media. 44 100 Hz a 1 000 paquetes/s son 44,1 fotogramas: se envían nueve de 44 y uno de 45 por cada diez, con
 * un acumulador entero (algoritmo de Bresenham), así que tras un segundo se han enviado exactamente 44 100 y el
 * error nunca supera un fotograma. O(1) por paquete, sin coma flotante.
 *
 * En modo asíncrono el DAC corrige con su endpoint de realimentación ([applyFeedback], formato 10.14 en full-speed
 * o 16.16 en high-speed): se sustituye el ritmo nominal por el medido.
 *
 * @param sampleRateHz frecuencia de la pista.
 * @param highSpeed `true` en USB 2.0 high-speed (micro-tramas de 125 µs).
 * @param interval `bInterval` del endpoint (en high-speed el periodo es 2^(bInterval-1) micro-tramas).
 */
class IsoPacketizer(sampleRateHz: Int, highSpeed: Boolean, interval: Int, private val frameBytes: Int) {
    /** Paquetes por segundo: 1 000 en full-speed; 8 000 / 2^(bInterval-1) en high-speed. */
    val packetsPerSecond: Int = if (highSpeed) 8_000 shr (interval.coerceIn(1, 4) - 1) else 1_000

    /**
     * Ritmo como fracción exacta `rateNum / (packetsPerSecond · 2^16)` fotogramas por paquete: con el ritmo nominal
     * `rateNum = frecuencia · 2^16`, así que no hay error de redondeo acumulado (44 100 exactos por segundo).
     */
    private val nominal = sampleRateHz.toLong() shl 16
    private var rateNum = nominal
    private val unit: Long = packetsPerSecond.toLong() shl 16
    private var accumulator: Long = 0

    val clockDriftPpm: Double get() = (rateNum - nominal) * 1e6 / nominal
    var feedbackRejected: Long = 0
        private set

    /** Fotogramas del siguiente paquete. */
    fun nextFrames(): Int {
        accumulator += rateNum
        val frames = accumulator / unit
        accumulator -= frames * unit
        return frames.toInt()
    }

    fun nextPacketBytes(): Int = nextFrames() * frameBytes

    /** Tamaño máximo de paquete necesario (para comprobar contra `wMaxPacketSize`). */
    fun maxPacketBytes(): Int = ((rateNum + unit - 1) / unit).toInt() * frameBytes

    /** Filtra el ritmo dentro de ±1 % del nominal y del límite del endpoint. O(1). */
    fun applyFeedback(framesPerPacket16: Long, maxPacketBytes: Int = Int.MAX_VALUE): Boolean {
        val divisor = 100L * packetsPerSecond
        if (framesPerPacket16 !in ((nominal * 99 + divisor - 1) / divisor)..(nominal * 101 / divisor) ||
            framesPerPacket16 > ((maxPacketBytes / frameBytes).toLong() shl 16)
        ) {
            feedbackRejected++
            return false
        }
        rateNum += (framesPerPacket16 * packetsPerSecond - rateNum) / 8
        return true
    }

    companion object {
        /** Realimentación full-speed: 3 bytes 10.14 → 16.16. */
        fun feedbackFullSpeed(b0: Int, b1: Int, b2: Int): Long = ((b0 or (b1 shl 8) or (b2 shl 16)).toLong() and 0xFFFFFF) shl 2

        /** Realimentación high-speed: 4 bytes 16.16. */
        fun feedbackHighSpeed(b0: Int, b1: Int, b2: Int, b3: Int): Long =
            (b0.toLong() or (b1.toLong() shl 8) or (b2.toLong() shl 16) or (b3.toLong() shl 24)) and 0xFFFFFFFFL
    }
}

/**
 * Empaqueta PCM entero con signo little endian de [srcBytes] por muestra a [dstBytes] por muestra (subslot del DAC),
 * alineando a la izquierda (los bits útiles en la parte alta, como exige Type I). Nunca recorta bits: si
 * `dstBytes < srcBytes` lanza, porque la ruta "bit a bit" no admite truncar. O(n).
 */
fun repackPcm(src: ByteArray, srcBytes: Int, dstBytes: Int): ByteArray {
    require(dstBytes >= srcBytes) { "No se trunca: $srcBytes → $dstBytes bytes" }
    if (srcBytes == dstBytes) return src
    val samples = src.size / srcBytes
    val out = ByteArray(samples * dstBytes)
    val pad = dstBytes - srcBytes
    for (s in 0 until samples) {
        System.arraycopy(src, s * srcBytes, out, s * dstBytes + pad, srcBytes)
    }
    return out
}

/**
 * DSD sobre PCM (DoP v1.1): cada muestra de 24 bits lleva 16 bits de DSD y un marcador 0x05/0xFA alterno en el byte
 * alto. Recibe por canal bytes DSD (MSB primero) intercalados por canal de dos en dos. O(n).
 */
fun dopPack(dsd: ByteArray, channels: Int): ByteArray {
    val frames = dsd.size / (2 * channels)
    val out = ByteArray(frames * channels * 3)
    var marker = 0x05
    var o = 0
    for (f in 0 until frames) {
        for (c in 0 until channels) {
            val base = (f * channels + c) * 2
            out[o++] = dsd[base + 1]
            out[o++] = dsd[base]
            out[o++] = marker.toByte()
        }
        marker = if (marker == 0x05) 0xFA else 0x05
    }
    return out
}
