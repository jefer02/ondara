package app.ondara.playback.audio

import app.ondara.core.usbaudio.StreamingAlt
import app.ondara.core.usbaudio.UacPlaybackControl
import app.ondara.core.usbaudio.UacVersion
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

private const val CLASS_INTERFACE = 0x21
private const val CLASS_ENDPOINT = 0x22
private const val INPUT = 0x80
private const val SET_CUR = 0x01
private const val GET_CUR_UAC1 = 0x81
private const val GET_MIN_UAC1 = 0x82
private const val GET_MAX_UAC1 = 0x83
private const val GET_RES_UAC1 = 0x84
private const val RANGE_UAC2 = 0x02
private const val FREQUENCY = 1
private const val CLOCK_SELECTOR = 1
private const val MUTE = 1
private const val VOLUME = 2
private const val UAC1_RATE_BYTES = 3
private const val RANGE_BUFFER_BYTES = 2 + 12 * 32
private const val READABLE = 1
private const val READ_WRITE = 3

internal data class UacRequest(val type: Int, val request: Int, val value: Int, val index: Int)

internal fun interface UsbControlTransfer {
    /** Devuelve la cantidad transferida o un valor negativo si el DAC rechaza la petición. */
    fun transfer(request: UacRequest, data: ByteArray): Int
}

internal fun UsbControlTransfer.setRate(alt: StreamingAlt, rate: Int): Boolean = when (alt.version) {
    UacVersion.UAC1 -> setEndpointRate(alt, rate)
    UacVersion.UAC2 -> alt.control?.let { setClockRate(it, rate) } == true
    UacVersion.UNKNOWN -> false
}

private fun UsbControlTransfer.setEndpointRate(alt: StreamingAlt, rate: Int): Boolean {
    if (!alt.samplingFrequencyControl) {
        return alt.sampleRates.singleOrNull() == rate || alt.sampleRateRangeHz == rate..rate
    }
    val command = UacRequest(CLASS_ENDPOINT, SET_CUR, FREQUENCY shl Byte.SIZE_BITS, alt.endpoint.address)
    return write(command, UAC1_RATE_BYTES, rate)
}

private fun UsbControlTransfer.setClockRate(control: UacPlaybackControl, rate: Int): Boolean {
    val clock = resolveClock(control) ?: return false
    val flags = control.clockSources.getValue(clock)
    if (flags and READABLE == 0) return false
    val command = entity(control, clock, FREQUENCY)
    if (read(command, Int.SIZE_BYTES) == rate) return true
    if (flags and READ_WRITE != READ_WRITE) return false
    val ranges = ranges(command, Int.SIZE_BYTES)
    return (ranges == null || ranges.any { it.accepts(rate) }) &&
        write(command, Int.SIZE_BYTES, rate) && read(command, Int.SIZE_BYTES) == rate
}

/** Sigue los selectores activos sin cambiarlos. O(e) en el número de entidades de reloj. */
private fun UsbControlTransfer.resolveClock(control: UacPlaybackControl): Int? {
    var id = control.terminalClockId
    val seen = mutableSetOf<Int>()
    while (seen.add(id)) {
        if (id in control.clockSources) return id
        val sources = control.clockSelectors[id] ?: break
        val selected = read(entity(control, id, CLOCK_SELECTOR), Byte.SIZE_BYTES) ?: break
        id = sources.getOrNull(selected - 1) ?: break
    }
    return null
}

internal class UsbFeatureControls private constructor(
    private val transfer: UsbControlTransfer,
    private val volumes: List<ChannelVolume>,
    private val mutes: List<UacRequest>,
    private val currentRequest: Int,
) {
    fun volume(): Float? = volumes.firstOrNull()?.let { channel ->
        transfer.read(channel.request, Short.SIZE_BYTES, currentRequest)?.toShort()?.toInt()?.let(channel.range::fraction)
    }

    fun muted(): Boolean? = mutes.firstOrNull()?.let { transfer.read(it, Byte.SIZE_BYTES, currentRequest)?.let { value -> value != 0 } }

    fun setVolume(fraction: Float): Boolean = volumes.all { transfer.write(it.request, Short.SIZE_BYTES, it.range.quantize(fraction)) }

    fun setMute(muted: Boolean): Boolean = mutes.all { transfer.write(it, Byte.SIZE_BYTES, if (muted) 1 else 0) }

    companion object {
        fun open(transfer: UsbControlTransfer, alt: StreamingAlt): UsbFeatureControls? {
            val control = alt.control ?: return null
            val feature = control.feature ?: return null
            val uac2 = alt.version == UacVersion.UAC2
            fun requests(selector: Int): List<UacRequest> {
                val channels = feature.channelControls.indices.filter { channel ->
                    val flags = feature.channelControls[channel]
                    if (uac2) flags shr ((selector - 1) * 2) and READ_WRITE == READ_WRITE else flags and (1 shl (selector - 1)) != 0
                }
                val selected = when {
                    0 in channels -> listOf(0)
                    channels.size == alt.channels -> channels
                    else -> emptyList()
                }
                return selected.map { entity(control, feature.id, selector, it) }
            }
            val volumeRequests = requests(VOLUME)
            val volumes = volumeRequests.mapNotNull { request ->
                transfer.volumeRange(request, uac2)?.let { ChannelVolume(request, it) }
            }.takeIf { it.size == volumeRequests.size }.orEmpty()
            return UsbFeatureControls(transfer, volumes, requests(MUTE), if (uac2) SET_CUR else GET_CUR_UAC1)
        }
    }

    private data class ChannelVolume(val request: UacRequest, val range: UacRange)
}

private fun UsbControlTransfer.volumeRange(request: UacRequest, uac2: Boolean): UacRange? {
    if (uac2) return ranges(request, Short.SIZE_BYTES)?.singleOrNull()?.takeIf { it.min < it.max }
    val min = read(request, Short.SIZE_BYTES, GET_MIN_UAC1)?.toShort()?.toInt() ?: return null
    val max = read(request, Short.SIZE_BYTES, GET_MAX_UAC1)?.toShort()?.toInt() ?: return null
    val step = read(request, Short.SIZE_BYTES, GET_RES_UAC1)?.toShort()?.toInt() ?: return null
    return UacRange(min, max, step).takeIf { min < max }
}

private data class UacRange(val min: Int, val max: Int, val step: Int) {
    fun accepts(value: Int): Boolean = value in min..max && (step <= 0 || (value - min) % step == 0)

    fun fraction(value: Int): Float = ((value - min).toFloat() / (max - min)).coerceIn(0f, 1f)

    fun quantize(fraction: Float): Int {
        val increment = step.coerceAtLeast(1)
        val steps = (max - min) / increment
        return min + (fraction * (max - min) / increment).roundToInt().coerceIn(0, steps) * increment
    }
}

private fun entity(control: UacPlaybackControl, id: Int, selector: Int, channel: Int = 0) =
    UacRequest(CLASS_INTERFACE, SET_CUR, (selector shl Byte.SIZE_BITS) or channel, (id shl Byte.SIZE_BITS) or control.interfaceNumber)

private fun UsbControlTransfer.write(command: UacRequest, bytes: Int, value: Int): Boolean {
    val buffer = ByteArray(bytes) { (value shr (it * Byte.SIZE_BITS)).toByte() }
    return transfer(command, buffer) == bytes
}

private fun UsbControlTransfer.read(command: UacRequest, bytes: Int, request: Int = SET_CUR): Int? {
    val buffer = ByteArray(bytes)
    if (transfer(command.copy(type = command.type or INPUT, request = request), buffer) != bytes) return null
    return buffer.foldIndexed(0) { index, value, byte -> value or ((byte.toInt() and 0xff) shl (index * Byte.SIZE_BITS)) }
}

private fun UsbControlTransfer.ranges(command: UacRequest, bytes: Int): List<UacRange>? {
    val buffer = ByteArray(RANGE_BUFFER_BYTES)
    val received = transfer(command.copy(type = command.type or INPUT, request = RANGE_UAC2), buffer)
    if (received < Short.SIZE_BYTES) return null
    val data = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN)
    val count = data.short.toInt() and 0xffff
    if (count > (received - Short.SIZE_BYTES) / (3 * bytes)) return null
    fun value() = if (bytes == Short.SIZE_BYTES) data.short.toInt() else data.int
    return List(count) { UacRange(value(), value(), value()) }
}
