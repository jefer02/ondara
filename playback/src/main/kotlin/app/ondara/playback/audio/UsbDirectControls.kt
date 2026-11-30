package app.ondara.playback.audio

import app.ondara.core.domain.audio.engine.VolumeControl
import app.ondara.core.domain.audio.engine.VolumeDb
import app.ondara.core.domain.audio.engine.toUacUnits
import app.ondara.core.usbaudio.ControlAccess
import app.ondara.core.usbaudio.StreamingAlt
import app.ondara.core.usbaudio.UacPlaybackControl
import app.ondara.core.usbaudio.UacDescriptors
import app.ondara.core.usbaudio.UacVersion
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

internal data class RateResult(val verified: Boolean)

/** Configura y verifica el reloj. Un resultado nulo rechaza el formato. */
internal fun UsbControlTransfer.setRate(alt: StreamingAlt, rate: Int): RateResult? = when (alt.version) {
    UacVersion.UAC1 -> setEndpointRate(alt, rate)
    UacVersion.UAC2 -> alt.control?.takeIf { setClockRate(it, rate) }?.let { RateResult(true) }
    UacVersion.UAC3, UacVersion.UNKNOWN -> null
}

private fun UsbControlTransfer.setEndpointRate(alt: StreamingAlt, rate: Int): RateResult? {
    if (!alt.samplingFrequencyControl) {
        return RateResult(false).takeIf { alt.sampleRates.singleOrNull() == rate || alt.sampleRateRangeHz == rate..rate }
    }
    val command = UacRequest(CLASS_ENDPOINT, SET_CUR, FREQUENCY shl Byte.SIZE_BITS, alt.endpoint.address)
    if (!write(command, UAC1_RATE_BYTES, rate)) return null
    val response = ByteArray(UAC1_RATE_BYTES)
    val received = transfer(command.copy(type = CLASS_ENDPOINT or INPUT, request = GET_CUR_UAC1), response)
    if (received <= 0) return RateResult(false)
    if (received != response.size) return null
    val value = response.foldIndexed(0) { i, v, byte -> v or ((byte.toInt() and 0xff) shl (8 * i)) }
    return RateResult(true).takeIf { value == rate }
}

/**
 * Busca desde el selector activo, prueba primero su pin actual y verifica cada cambio.
 * Cada entidad se visita una vez. O(e + p) en entidades y pines, más las consultas RANGE.
 */
private fun UsbControlTransfer.setClockRate(control: UacPlaybackControl, rate: Int): Boolean =
    ClockConfigurator(this, control, rate).configure(control.terminalClockId, alternative = false)

private class ClockConfigurator(val usb: UsbControlTransfer, val control: UacPlaybackControl, val rate: Int) {
    private val seen = mutableSetOf<Int>()

    fun configure(id: Int, alternative: Boolean): Boolean {
        if (!seen.add(id)) return false
        val flags = control.clockSources[id]
        return if (flags != null) source(id, flags, alternative) else selector(id, alternative)
    }

    /** Una fuente alternativa solo vale si declara RANGE y la frecuencia está dentro. */
    private fun source(id: Int, flags: Int, alternative: Boolean): Boolean {
        if (flags and READABLE == 0) return false
        val command = entity(control, id, FREQUENCY)
        val current = usb.read(command, Int.SIZE_BYTES)
        val supported = usb.ranges(command, Int.SIZE_BYTES)
        val inRange = supported?.any { it.accepts(rate) } ?: !alternative
        return inRange && (current == rate || writable(flags) && usb.write(command, Int.SIZE_BYTES, rate) && usb.read(command, Int.SIZE_BYTES) == rate)
    }

    private fun selector(id: Int, alternative: Boolean): Boolean {
        val sources = control.clockSelectors[id] ?: return false
        val selector = entity(control, id, CLOCK_SELECTOR)
        val active = usb.read(selector, 1)
        val source = active?.let { sources.getOrNull(it - 1) } ?: return false
        if (configure(source, alternative)) return true
        val pin = sources.indices.map { it + 1 }.firstOrNull { it != active && configure(sources[it - 1], true) } ?: return false
        val switched = usb.write(selector, 1, pin) && usb.read(selector, 1) == pin
        // Si falla la confirmación, intenta recuperar el pin que se leyó al entrar.
        if (!switched) usb.write(selector, 1, active)
        return switched
    }

    private fun writable(flags: Int) = flags and READ_WRITE == READ_WRITE
}

/**
 * Volumen y mute del Feature Unit del camino de reproducción, en dB (UAC: `int16` en 1/256 dB, 0x8000 = −∞).
 * El rango se lee una vez al abrir (UAC2 `RANGE`; UAC1 `GET_MIN/MAX/RES`). Si hay varios subrangos se usa el
 * envolvente con la resolución más fina. Se escribe en el canal maestro si existe, si no en cada canal. O(c) por
 * operación, c = canales controlados.
 */
internal class UsbFeatureControls private constructor(
    private val transfer: UsbControlTransfer,
    private val volumes: List<UacRequest>,
    private val mutes: List<UacRequest>,
    private val currentRequest: Int,
    /** `null` si el DAC no tiene volumen por hardware utilizable. */
    val hardware: VolumeControl.Hardware?,
) {
    fun volumeDb(): Double? = volumes.firstOrNull()?.let { request ->
        transfer.read(request, Short.SIZE_BYTES, currentRequest)?.toShort()?.toInt()?.let(VolumeDb::fromUac)
    }

    fun muted(): Boolean? = mutes.firstOrNull()?.let { transfer.read(it, Byte.SIZE_BYTES, currentRequest)?.let { value -> value != 0 } }

    /** Escribe el nivel cuantizado a la resolución del DAC en todos los canales y devuelve el valor **releído**. */
    fun setVolumeDb(db: Double): Double? {
        val range = hardware ?: return null
        val units = range.toUacUnits(db)
        if (!volumes.all { transfer.write(it, Short.SIZE_BYTES, units) }) return null
        return volumeDb()
    }

    fun setMute(muted: Boolean): Boolean = mutes.all { transfer.write(it, Byte.SIZE_BYTES, if (muted) 1 else 0) }

    companion object {
        fun open(transfer: UsbControlTransfer, alt: StreamingAlt, ignoreVolume: Boolean = false): UsbFeatureControls? {
            val control = alt.control ?: return null
            val feature = control.feature ?: return null
            val uac2 = alt.version == UacVersion.UAC2
            fun requests(selector: Int): List<UacRequest> {
                val channels = feature.channelControls.indices.filter { channel ->
                    val access = if (selector == VOLUME) feature.volume(channel) else feature.mute(channel)
                    access == ControlAccess.READ_WRITE
                }
                val selected = when {
                    0 in channels -> listOf(0)
                    channels.size == alt.channels -> channels
                    else -> emptyList()
                }
                return selected.map { entity(control, feature.id, selector, it) }
            }
            val volumeRequests = if (ignoreVolume) emptyList() else requests(VOLUME)
            val ranges = volumeRequests.map { transfer.volumeRange(it, uac2) }
            val mutes = requests(MUTE)
            val usable = volumeRequests.isNotEmpty() && ranges.all { it != null }
            val range = ranges.filterNotNull().takeIf { usable }?.let { all ->
                VolumeControl.Hardware(
                    minDb = VolumeDb.fromUac(all.maxOf { it.min }),
                    maxDb = VolumeDb.fromUac(all.minOf { it.max }),
                    resolutionDb = all.maxOf { it.step.coerceAtLeast(1) } / VolumeDb.UAC_UNITS_PER_DB,
                    hasMute = mutes.isNotEmpty(),
                )
            }?.takeIf { it.minDb < it.maxDb }
            return UsbFeatureControls(
                transfer, if (range != null) volumeRequests else emptyList(), mutes, if (uac2) SET_CUR else GET_CUR_UAC1, range,
            )
        }
    }
}

/** Rango de un canal. Varios subrangos UAC2 → envolvente con el paso más fino. */
private fun UsbControlTransfer.volumeRange(request: UacRequest, uac2: Boolean): UacRange? {
    if (uac2) {
        val all = ranges(request, Short.SIZE_BYTES)?.filter { it.min < it.max }?.takeIf { it.isNotEmpty() } ?: return null
        return UacRange(all.minOf { it.min }, all.maxOf { it.max }, all.minOf { it.step.coerceAtLeast(1) })
    }
    val (min, max, step) = listOf(GET_MIN_UAC1, GET_MAX_UAC1, GET_RES_UAC1)
        .map { read(request, Short.SIZE_BYTES, it)?.toShort()?.toInt() ?: return null }
    return UacRange(min, max, step).takeIf { min < max }
}

/** Valores UAC en bruto (1/256 dB para volumen, Hz para reloj). */
/**
 * Frecuencias que declara el reloj del DAC (UAC2 `GET_RANGE`), siguiendo los selectores desde el reloj del
 * terminal. Un rango continuo se reduce a las frecuencias estándar que contiene. O(e·r).
 */
internal fun UsbControlTransfer.clockRates(alt: StreamingAlt): Set<Int> {
    val control = alt.control ?: return emptySet()
    val rates = sortedSetOf<Int>()
    val seen = mutableSetOf<Int>()
    fun visit(id: Int) {
        if (!seen.add(id)) return
        val flags = control.clockSources[id]
        if (flags == null) {
            control.clockSelectors[id]?.forEach(::visit)
            return
        }
        if (flags and READABLE == 0) return
        ranges(entity(control, id, FREQUENCY), Int.SIZE_BYTES)?.forEach { range ->
            if (range.min == range.max) rates += range.min
            UacDescriptors.STANDARD_RATES.filterTo(rates) { range.accepts(it) }
        }
    }
    visit(control.terminalClockId)
    return rates.filter { it > 0 }.toSet()
}

/** Frecuencias de un ajuste UAC1 según sus descriptores (discretas o rango continuo). O(r). */
internal fun StreamingAlt.declaredRates(): Set<Int> =
    sampleRates.toSet() + UacDescriptors.STANDARD_RATES.filter { sampleRateRangeHz?.contains(it) == true }

private data class UacRange(val min: Int, val max: Int, val step: Int) {
    fun accepts(value: Int): Boolean = value in min..max && (step <= 0 || (value - min) % step == 0)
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
