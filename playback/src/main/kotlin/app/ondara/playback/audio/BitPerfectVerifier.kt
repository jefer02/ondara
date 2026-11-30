package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.usbaudio.CanonicalPcmHash
import app.ondara.core.usbaudio.IsoStream
import app.ondara.core.usbaudio.IsoStreamStats
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Verificación bit-perfect de extremo a extremo (sección 3.2): compara el xxHash64 canónico de las muestras
 * **decodificadas** que entrega Media3 con el que calcula el hilo USB de lo que **realmente salió** por el bus.
 *
 * Como el motor hashea por paquetes y el sink escribe por bloques, se usan puntos de control: cada ~5 s (y al final de
 * la pista) el verificador guarda su hash en el fotograma N y pide al motor el hash exacto en ese mismo N. Igual →
 * [BitPerfectVerification.VERIFIED]; distinto, o el fotograma N ya sonó sin que el motor lo hasheara (URB con
 * error) → [BitPerfectVerification.MISMATCH], que es definitivo para la pista.
 *
 * Forma canónica: cada muestra como `int32` con signo alineada a la derecha a [validBits]. Para float, la muestra se
 * escala a [validBits] (solo se verifica si cabía exacta: si no, la pista ya no es bit-perfect). O(n) por bloque,
 * sin asignaciones tras el primer bloque.
 */
internal class BitPerfectVerifier(
    private val encoding: UsbPcm,
    private val validBits: Int,
    private val channels: Int,
    private val sampleRate: Int,
) {
    private val float = encoding == UsbPcm.FLOAT
    private val hash = if (float) CanonicalPcmHash(Int.SIZE_BYTES, Int.SIZE_BITS, channels) else CanonicalPcmHash(encoding.bytes, validBits, channels)
    private var scratch = ByteArray(0)
    private var hashed = 0L
    private var pending: Checkpoint? = null
    private var nextAt = 0L

    var state: BitPerfectVerification = BitPerfectVerification.NOT_CHECKED
        private set

    /** Fotogramas confirmados por el último punto de control que coincidió. */
    var verifiedFrames = 0L
        private set

    val hasPending: Boolean get() = pending != null

    private data class Checkpoint(val frames: Long, val hash: Long)

    /**
     * Añade los [frames] fotogramas de [source] (desde su posición, sin moverla) que el motor acaba de aceptar.
     */
    fun onAccepted(source: ByteBuffer, frames: Int) {
        if (frames <= 0 || state == BitPerfectVerification.MISMATCH) return
        val samples = frames * channels
        val input = source.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        if (float) {
            val bytes = samples * Int.SIZE_BYTES
            if (scratch.size < bytes) scratch = ByteArray(bytes)
            val scale = (1L shl (validBits - 1)).toDouble()
            for (i in 0 until samples) {
                val value = (input.float.toDouble() * scale).toLong().toInt()
                val at = i * Int.SIZE_BYTES
                scratch[at] = value.toByte()
                scratch[at + 1] = (value shr 8).toByte()
                scratch[at + 2] = (value shr 16).toByte()
                scratch[at + 3] = (value shr 24).toByte()
            }
            hash.update(scratch, 0, bytes)
        } else {
            val bytes = samples * encoding.bytes
            if (scratch.size < bytes) scratch = ByteArray(bytes)
            input.get(scratch, 0, bytes)
            hash.update(scratch, 0, bytes)
        }
        hashed += frames
    }

    /** Pide un punto de control si toca (cada [INTERVAL_S] s). */
    fun maybeRequest(stream: IsoStream) {
        if (pending == null && hashed >= nextAt && hashed > 0 && state != BitPerfectVerification.MISMATCH) request(stream)
    }

    /** Al final de la pista: el último punto de control cubre todo lo escrito. */
    fun requestFinal(stream: IsoStream) {
        if (hashed > 0 && state != BitPerfectVerification.MISMATCH && pending?.frames != hashed) request(stream)
    }

    private fun request(stream: IsoStream) {
        pending = Checkpoint(hashed, hash.hashValue())
        nextAt = hashed + INTERVAL_S * sampleRate
        stream.requestCheckpoint(hashed)
    }

    /**
     * [played] debe leerse **antes** que [stats]. El motor hashea cada URB antes de sumarla a la posición (con orden
     * release/acquire), así que si N ya sonó pero el hash del motor no llegó a N, falta un tramo sin hashear (URB con
     * error) y es MISMATCH. Si el hash ya pasó N y el punto de control aún no está, solo se espera: el motor lo
     * publica en la siguiente URB.
     */
    fun check(played: Long, stats: IsoStreamStats): BitPerfectVerification {
        val wanted = pending ?: return state
        when {
            stats.checkpointFrames == wanted.frames -> {
                pending = null
                if (stats.checkpointHash == wanted.hash) {
                    verifiedFrames = wanted.frames
                    state = BitPerfectVerification.VERIFIED
                } else {
                    state = BitPerfectVerification.MISMATCH
                }
            }
            played >= wanted.frames && stats.hashedFrames < wanted.frames -> {
                pending = null
                state = BitPerfectVerification.MISMATCH
            }
        }
        return state
    }

    private companion object {
        const val INTERVAL_S = 5L
    }
}
