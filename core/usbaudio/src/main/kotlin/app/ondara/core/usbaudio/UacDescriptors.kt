package app.ondara.core.usbaudio

/**
 * Parser de descriptores USB Audio Class 1.0 y 2.0 (base del driver USB propio experimental, v6 `usb-driver-propio`).
 *
 * Entrada: los bytes de `UsbDeviceConnection.getRawDescriptors()` (descriptor de dispositivo + configuración
 * completa). Salida: las interfaces AudioStreaming de salida con sus formatos, frecuencias declaradas y endpoint
 * isócrono. Recorrido único, O(n) en bytes, sin asignaciones por byte. JVM puro para poder probarlo sin Android.
 *
 * Referencias: USB Device Class Definition for Audio Devices 1.0 (§4.5, §4.6) y 2.0 (§4.9, §4.10) y el documento de
 * formatos (Type I). En UAC2 las frecuencias **no** están en los descriptores: se piden a la fuente de reloj con
 * `GET_RANGE` (ver [parseClockRanges]).
 */
object UacDescriptors {
    private const val DT_INTERFACE = 0x04
    private const val DT_ENDPOINT = 0x05
    private const val DT_CS_INTERFACE = 0x24
    private const val CLASS_AUDIO = 0x01
    private const val SUBCLASS_CONTROL = 0x01
    private const val SUBCLASS_STREAMING = 0x02
    private const val PROTOCOL_UAC2 = 0x20
    private const val AS_GENERAL = 0x01
    private const val FORMAT_TYPE = 0x02
    private const val AC_CLOCK_SOURCE = 0x0A
    private const val FORMAT_TYPE_I = 0x01

    fun parse(raw: ByteArray): UsbAudioDevice {
        val state = ParseState()
        var i = 0
        while (i + 1 < raw.size) {
            val length = raw.u8(i)
            if (length < 2 || i + length > raw.size) break
            when (raw.u8(i + 1)) {
                DT_INTERFACE -> state.interfaceDescriptor(raw, i)
                DT_CS_INTERFACE -> state.classSpecific(raw, i, length)
                DT_ENDPOINT -> state.current?.endpoint(raw, i)
            }
            i += length
        }
        return state.finish()
    }

    /** Estado del recorrido: interfaz actual y ajuste alternativo en construcción. */
    private class ParseState {
        val alts = mutableListOf<StreamingAlt>()
        val clocks = mutableListOf<Int>()
        var version = UacVersion.UNKNOWN
        var current: AltBuilder? = null
        var inStreaming = false
        var inControl = false

        fun interfaceDescriptor(raw: ByteArray, i: Int) {
            current?.build()?.let(alts::add)
            current = null
            val audio = raw.u8(i + 5) == CLASS_AUDIO
            inControl = audio && raw.u8(i + 6) == SUBCLASS_CONTROL
            inStreaming = audio && raw.u8(i + 6) == SUBCLASS_STREAMING
            if (audio) version = if (raw.u8(i + 7) == PROTOCOL_UAC2) UacVersion.UAC2 else UacVersion.UAC1
            if (inStreaming && raw.u8(i + 4) > 0) current = AltBuilder(raw.u8(i + 2), raw.u8(i + 3), version)
        }

        fun classSpecific(raw: ByteArray, i: Int, length: Int) {
            when {
                inControl && version == UacVersion.UAC2 && raw.u8(i + 2) == AC_CLOCK_SOURCE -> clocks += raw.u8(i + 3)
                inStreaming -> current?.classSpecific(raw, i, length)
            }
        }

        fun finish(): UsbAudioDevice {
            current?.build()?.let(alts::add)
            return UsbAudioDevice(version, alts, clocks)
        }
    }

    /**
     * Respuesta de `GET_RANGE` de `CS_SAM_FREQ_CONTROL` (UAC2 §5.2.1): `wNumSubRanges` y tripletas (mín, máx, paso)
     * de 4 bytes little endian. Devuelve las frecuencias discretas (paso 0 = solo mín/máx). O(r).
     */
    fun parseClockRanges(bytes: ByteArray): List<Int> {
        if (bytes.size < 2) return emptyList()
        val count = bytes.u16(0)
        val rates = sortedSetOf<Int>()
        for (r in 0 until count) {
            val base = 2 + r * 12
            if (base + 12 > bytes.size) break
            val min = bytes.u32(base)
            val max = bytes.u32(base + 4)
            val step = bytes.u32(base + 8)
            if (step <= 0 || min == max) {
                rates += min; rates += max
            } else {
                STANDARD_RATES.filter { it in min..max && (it - min) % step == 0 }.forEach(rates::add)
            }
        }
        return rates.toList()
    }

    /** Frecuencias estándar que se prueban dentro de un rango continuo. */
    val STANDARD_RATES = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000, 352_800, 384_000, 705_600, 768_000)

    private class AltBuilder(val iface: Int, val alt: Int, val version: UacVersion) {
        var channels = 0
        var subslotBytes = 0
        var bitResolution = 0
        var rates = emptyList<Int>()
        var pcm = false
        var raw = false
        var endpoint: IsoEndpoint? = null
        var feedback: IsoEndpoint? = null

        fun classSpecific(b: ByteArray, i: Int, length: Int) {
            when (b.u8(i + 2)) {
                AS_GENERAL -> if (version == UacVersion.UAC2) {
                    val formats = b.u32(i + 6)
                    pcm = formats and 1 != 0
                    raw = formats ushr 31 and 1 != 0
                    channels = b.u8(i + 10)
                } else {
                    pcm = b.u16(i + 5) == 1
                }
                FORMAT_TYPE -> if (b.u8(i + 3) == FORMAT_TYPE_I) {
                    if (version == UacVersion.UAC2) {
                        subslotBytes = b.u8(i + 4); bitResolution = b.u8(i + 5)
                    } else {
                        channels = b.u8(i + 4); subslotBytes = b.u8(i + 5); bitResolution = b.u8(i + 6)
                        rates = uac1Rates(b, i, length)
                    }
                }
            }
        }

        private fun uac1Rates(b: ByteArray, i: Int, length: Int): List<Int> {
            val type = b.u8(i + 7)
            return if (type == 0) {
                val min = b.u24(i + 8); val max = b.u24(i + 11)
                STANDARD_RATES.filter { it in min..max }
            } else {
                (0 until type).mapNotNull { k -> (i + 8 + k * 3).takeIf { it + 3 <= i + length }?.let(b::u24) }
            }
        }

        fun endpoint(b: ByteArray, i: Int) {
            val attributes = b.u8(i + 3)
            if (attributes and 0x03 != 1) return // solo isócronos
            val ep = IsoEndpoint(
                address = b.u8(i + 2),
                maxPacketBytes = b.u16(i + 4) and 0x7FF,
                extraTransactions = (b.u16(i + 4) ushr 11) and 0x3,
                interval = b.u8(i + 6),
                sync = SyncType.entries[(attributes ushr 2) and 0x3],
                usage = (attributes ushr 4) and 0x3,
            )
            if (ep.usage == 1) feedback = ep else if (ep.isOut) endpoint = ep
        }

        fun build(): StreamingAlt? {
            val ep = endpoint ?: return null
            return StreamingAlt(iface, alt, channels, subslotBytes, bitResolution, rates, pcm, raw, ep, feedback)
        }
    }
}

enum class UacVersion { UAC1, UAC2, UNKNOWN }

enum class SyncType { NONE, ASYNC, ADAPTIVE, SYNC }

/** Endpoint isócrono. [extraTransactions] > 0 solo en high-speed high-bandwidth. */
data class IsoEndpoint(
    val address: Int,
    val maxPacketBytes: Int,
    val extraTransactions: Int,
    val interval: Int,
    val sync: SyncType,
    /** 0 = datos, 1 = realimentación explícita, 2 = realimentación implícita. */
    val usage: Int,
) {
    val isOut: Boolean get() = address and 0x80 == 0
}

/** Un ajuste alternativo de una interfaz AudioStreaming de salida: un formato concreto. */
data class StreamingAlt(
    val interfaceNumber: Int,
    val altSetting: Int,
    val channels: Int,
    /** Bytes por muestra en el bus (2, 3 o 4). */
    val subslotBytes: Int,
    /** Bits útiles (16, 24, 32). */
    val bitResolution: Int,
    /** Frecuencias declaradas (UAC1). Vacío en UAC2: se piden a la fuente de reloj. */
    val sampleRates: List<Int>,
    val pcm: Boolean,
    /** UAC2 "RAW data" (p. ej. DSD nativo); no se usa: Ondara solo envía PCM o DoP. */
    val rawData: Boolean,
    val endpoint: IsoEndpoint,
    val feedback: IsoEndpoint?,
)

data class UsbAudioDevice(val version: UacVersion, val alts: List<StreamingAlt>, val clockSourceIds: List<Int>) {
    /**
     * Mejor ajuste para una pista: PCM, canales iguales y **resolución ≥ la de la fuente** (nunca truncar);
     * entre esos, el de menor resolución suficiente (evita relleno innecesario). En UAC1 además la frecuencia debe
     * estar declarada; en UAC2 la valida la fuente de reloj aparte. O(a).
     */
    fun bestAlt(sampleRateHz: Int, bits: Int, channels: Int): StreamingAlt? = alts
        .filter { it.pcm && it.channels == channels && it.bitResolution >= bits }
        .filter { version != UacVersion.UAC1 || sampleRateHz in it.sampleRates }
        .minWithOrNull(compareBy({ it.bitResolution }, { it.subslotBytes }))
}

internal fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
internal fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.u24(i: Int) = u16(i) or (u8(i + 2) shl 16)
internal fun ByteArray.u32(i: Int) = u24(i) or (u8(i + 3) shl 24)
