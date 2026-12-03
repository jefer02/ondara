package app.ondara.playback.audio

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import app.ondara.core.usbaudio.IsoPacketizer
import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.StreamingAlt
import app.ondara.core.usbaudio.SyncType
import app.ondara.core.usbaudio.UacVersion
import app.ondara.core.usbaudio.UsbAudioDevice
import java.nio.ByteBuffer
import kotlin.math.floor
import kotlin.math.roundToLong
import kotlin.random.Random

internal enum class UsbPcm(val bytes: Int, val bits: Int) {
    INT16(2, 16),
    INT24(3, 24),
    INT32(4, 32),
    FLOAT(4, 24),
    ;

    companion object {
        @UnstableApi
        fun from(format: Format): UsbPcm? {
            if (format.sampleMimeType != MimeTypes.AUDIO_RAW) return null
            return when (format.pcmEncoding) {
                C.ENCODING_PCM_16BIT -> INT16
                C.ENCODING_PCM_24BIT -> INT24
                C.ENCODING_PCM_32BIT -> INT32
                C.ENCODING_PCM_FLOAT -> FLOAT
                else -> null
            }
        }
    }
}

/** Orden de preferencia por contenedor y resolución. O(a log a) sobre los ajustes alternativos. */
internal fun UsbAudioDevice.directAlts(rate: Int, channels: Int, bits: Int): List<StreamingAlt> = alts
    .filter { it.altSetting > 0 && it.pcm && it.channels == channels && channels > 0 && rate > 0 }
    .filter { it.subslotBytes in 2..4 && it.bitResolution in bits..(it.subslotBytes * Byte.SIZE_BITS) }
    .filter { it.endpoint.sync != SyncType.ASYNC || it.feedback != null }
    .filter {
        when (it.version) {
            UacVersion.UAC1 -> rate in it.sampleRates || it.sampleRateRangeHz?.contains(rate) == true
            UacVersion.UAC2 -> it.control?.terminalClockId?.let { id -> id > 0 } == true
            UacVersion.UAC3, UacVersion.UNKNOWN -> false
        }
    }
    .sortedWith(compareBy({ it.subslotBytes }, { it.bitResolution }))

internal fun StreamingAlt.streamConfig(fd: Int, rate: Int, highSpeed: Boolean): IsoStreamConfig? {
    val intervals = if (highSpeed) 1..4 else 1..1
    if (endpoint.interval !in intervals || feedback?.interval?.let { it !in 1..MAX_USB_INTERVAL } == true) return null
    val transactions = endpoint.extraTransactions
    val maxPacketBytes = endpoint.maxPacketBytes * (1 + transactions)
    val frameBytes = channels * subslotBytes
    val validPacket = if (highSpeed) {
        endpoint.maxPacketBytes in 1..HS_MAX_PACKET_BYTES && transactions in 0..HS_MAX_EXTRA_TRANSACTIONS
    } else {
        endpoint.maxPacketBytes in 1..FS_MAX_PACKET_BYTES && transactions == 0
    }
    if (!validPacket || IsoPacketizer(rate, highSpeed, endpoint.interval, frameBytes).maxPacketBytes() > maxPacketBytes) return null
    return IsoStreamConfig(fd, endpoint.address, maxPacketBytes, highSpeed, endpoint.interval, rate, frameBytes, feedback?.address, feedback?.interval ?: 1)
}

internal const val FS_MAX_PACKET_BYTES = 1023
private const val HS_MAX_PACKET_BYTES = 1024
private const val HS_MAX_EXTRA_TRANSACTIONS = 2
private const val MAX_USB_INTERVAL = 16

/**
 * Type I PCM little endian, alineado a la izquierda. Quitar un byte de un contenedor de 32 bits requiere conocer
 * de antemano que solo lleva 24 bits útiles. Float: si la muestra escalada ya es un entero exacto dentro del rango
 * (el caso de un FLAC de 16/24 bits decodificado a float, cuya mantisa de 24 bits lo representa sin error) se copia
 * tal cual, sin dither: es bit a bit. Si no, se cuantiza con TPDF de ±1 LSB (dos uniformes independientes) y
 * saturación a la resolución del DAC. O(n) en muestras, sin asignaciones por muestra.
 *
 * @return `true` si todas las muestras float del bloque eran exactas (o la entrada era entera).
 */
internal fun repackUsbPcm(
    source: ByteBuffer, target: ByteBuffer, encoding: UsbPcm, samples: Int,
    targetBytes: Int, targetBits: Int, random: Random = Random.Default,
): Boolean {
    val targetPadding = (targetBytes * Byte.SIZE_BITS - targetBits)
    var exact = true
    repeat(samples) {
        val sample = if (encoding == UsbPcm.FLOAT) {
            val input = Float.fromBits(readSample(source, Float.SIZE_BYTES)).toDouble()
            val scale = 1L shl (targetBits - 1)
            val scaled = if (input.isNaN()) Double.NaN else input * scale
            val quantized = if (scaled == floor(scaled) && scaled >= -scale && scaled <= scale - 1) {
                scaled.toLong()
            } else {
                exact = false
                ditheredSample(input, scale, random)
            }
            quantized.toInt() shl targetPadding
        } else {
            val shift = (targetBytes - encoding.bytes) * Byte.SIZE_BITS
            val value = readSample(source, encoding.bytes)
            if (shift >= 0) value shl shift else value ushr -shift
        }
        repeat(targetBytes) { byte -> target.put((sample ushr (byte * Byte.SIZE_BITS)).toByte()) }
    }
    return exact
}

/** Cuantización con TPDF de ±1 LSB y saturación, para float que no cabe exacto en la resolución del DAC. */
private fun ditheredSample(input: Double, scale: Long, random: Random): Long {
    val dither = random.nextDouble() - random.nextDouble()
    return when {
        input <= -1.0 -> -scale
        input >= 1.0 -> scale - 1
        input.isNaN() -> 0L
        else -> (input * scale + dither).roundToLong().coerceIn(-scale, scale - 1)
    }
}

private fun readSample(source: ByteBuffer, bytes: Int): Int {
    var sample = 0
    repeat(bytes) { sample = sample or ((source.get().toInt() and 0xff) shl (it * Byte.SIZE_BITS)) }
    return sample
}
