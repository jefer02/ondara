package app.ondara.core.usbaudio

/**
 * Parser de descriptores USB Audio Class 1.0 y 2.0 (base del driver USB propio experimental, v6 `usb-driver-propio`).
 *
 * Entrada: los bytes de `UsbDeviceConnection.getRawDescriptors()` (descriptor de dispositivo + configuración
 * completa). Salida: las interfaces AudioStreaming de salida con sus formatos, frecuencias declaradas y endpoint
 * isócrono. El recorrido de bytes es O(n), seguido del enlace de los perfiles a las entidades de control.
 * JVM puro para poder probarlo sin Android.
 *
 * Referencias: USB Device Class Definition for Audio Devices 1.0 (§4.5, §4.6) y 2.0 (§4.9, §4.10) y el documento de
 * formatos (Type I). En UAC2 las frecuencias **no** están en los descriptores: se piden a la fuente de reloj con
 * `GET_RANGE` (ver [parseClockRanges]).
 */
object UacDescriptors {
    private const val DT_CONFIGURATION = 0x02
    private const val DT_INTERFACE = 0x04
    private const val DT_ENDPOINT = 0x05
    private const val DT_CS_INTERFACE = 0x24
    private const val DT_CS_ENDPOINT = 0x25
    private const val DT_INTERFACE_ASSOCIATION = 0x0B
    private const val AC_HEADER = 0x01
    private const val AC_INPUT_TERMINAL = 0x02
    private const val AC_OUTPUT_TERMINAL = 0x03
    private const val AC_FEATURE_UNIT = 0x06
    private const val AC_CLOCK_SELECTOR = 0x0B
    private const val USB_STREAMING_TERMINAL = 0x0101
    private const val MIN_IAD_LENGTH = 8
    private const val CLASS_AUDIO = 0x01
    private const val SUBCLASS_CONTROL = 0x01
    private const val SUBCLASS_STREAMING = 0x02
    private const val PROTOCOL_UAC1 = 0x00
    private const val PROTOCOL_UAC2 = 0x20
    private const val AS_GENERAL = 0x01
    private const val FORMAT_TYPE = 0x02
    private const val AC_CLOCK_SOURCE = 0x0A
    private const val FORMAT_TYPE_I = 0x01
    private const val INTERFACE_LENGTH = 9
    private const val ENDPOINT_LENGTH = 7
    private const val CLASS_HEADER_LENGTH = 3
    private const val CLOCK_SOURCE_LENGTH = 8
    private const val UAC1_GENERAL_LENGTH = 7
    private const val UAC2_GENERAL_LENGTH = 16
    private const val UAC1_FORMAT_HEADER_LENGTH = 8
    private const val UAC2_FORMAT_LENGTH = 6
    private const val UAC1_RATE_LENGTH = 3
    private const val BITS_PER_BYTE = 8

    /** Selecciona AudioStreaming UAC2 con preferencia sobre UAC1. O(n) en bytes. */
    fun selectConfiguration(raw: ByteArray): Int? {
        var current: Int? = null
        var fallback: Int? = null
        var i = 0
        while (i + 1 < raw.size) {
            val length = raw.u8(i)
            if (length < 2 || length > raw.size - i) break
            when (raw.u8(i + 1)) {
                DT_CONFIGURATION -> current = if (length >= 9) raw.u8(i + 5) else null
                DT_INTERFACE -> when (current?.let { streamingProtocol(raw, i, length) }) {
                    PROTOCOL_UAC2 -> return current
                    PROTOCOL_UAC1 -> if (fallback == null) fallback = current
                }
            }
            i += length
        }
        return fallback
    }

    /** Protocolo de una interfaz AudioStreaming, o `null` si el descriptor no lo es. O(1). */
    private fun streamingProtocol(raw: ByteArray, i: Int, length: Int): Int? =
        raw.u8(i + 7).takeIf { length >= INTERFACE_LENGTH && raw.u8(i + 5) == CLASS_AUDIO && raw.u8(i + 6) == SUBCLASS_STREAMING }

    fun parse(raw: ByteArray, configurationId: Int? = null): UsbAudioDevice {
        val state = ParseState()
        var i = if (configurationId == null) 0 else findConfiguration(raw, configurationId) ?: return state.finish()
        val first = i
        while (i + 1 < raw.size) {
            val length = raw.u8(i)
            if (length < 2 || i + length > raw.size) break
            val descriptorType = raw.u8(i + 1)
            if (descriptorType == DT_CONFIGURATION && configurationId != null && i != first) break
            state.descriptor(raw, i, length, descriptorType)
            i += length
        }
        return state.finish()
    }

    private fun findConfiguration(raw: ByteArray, id: Int): Int? {
        var i = 0
        while (i + 1 < raw.size) {
            val length = raw.u8(i)
            if (length < 2 || i + length > raw.size) break
            if (raw.u8(i + 1) == DT_CONFIGURATION && length >= 9 && raw.u8(i + 5) == id) return i
            i += length
        }
        return null
    }

    /** Estado del recorrido: interfaz actual y ajuste alternativo en construcción. */
    private class ParseState {
        val alts = mutableListOf<StreamingAlt>()
        val clocks = mutableListOf<Int>()
        var version = UacVersion.UNKNOWN
        var current: AltBuilder? = null
        val controls = mutableListOf<ControlBuilder>()
        val associations = mutableMapOf<Int, IntRange>()
        var control: ControlBuilder? = null

        fun descriptor(raw: ByteArray, i: Int, length: Int, type: Int) {
            when (type) {
                DT_INTERFACE -> interfaceDescriptor(raw, i, length)
                DT_CS_INTERFACE -> if (length >= CLASS_HEADER_LENGTH) classSpecific(raw, i, length)
                DT_ENDPOINT -> if (length >= ENDPOINT_LENGTH) current?.endpoint(raw, i, length)
                DT_CS_ENDPOINT -> if (length >= 4) current?.endpointControls(raw, i)
                DT_INTERFACE_ASSOCIATION -> if (length >= MIN_IAD_LENGTH) association(raw, i)
            }
        }

        fun association(raw: ByteArray, i: Int) {
            if (raw.u8(i + 4) != CLASS_AUDIO) return
            val first = raw.u8(i + 2)
            associations[first] = first until first + raw.u8(i + 3)
        }

        fun interfaceDescriptor(raw: ByteArray, i: Int, length: Int) {
            current?.build()?.let(alts::add)
            current = null
            control = null
            if (length < INTERFACE_LENGTH || raw.u8(i + 5) != CLASS_AUDIO) return
            val subclass = raw.u8(i + 6)
            if (subclass != SUBCLASS_CONTROL && subclass != SUBCLASS_STREAMING) return
            version = when (raw.u8(i + 7)) {
                PROTOCOL_UAC1 -> UacVersion.UAC1
                PROTOCOL_UAC2 -> UacVersion.UAC2
                0x30 -> {
                    version = UacVersion.UAC3
                    return
                }
                else -> return
            }
            val number = raw.u8(i + 2)
            val alt = raw.u8(i + 3)
            when (subclass) {
                SUBCLASS_CONTROL -> if (alt == 0) {
                    control = ControlBuilder(number, version).also(controls::add)
                }
                SUBCLASS_STREAMING -> if (raw.u8(i + 4) > 0) current = AltBuilder(number, alt, version)
            }
        }

        fun classSpecific(raw: ByteArray, i: Int, length: Int) {
            control?.read(raw, i, length)
            if (control == null) current?.classSpecific(raw, i, length)
            if (control?.version == UacVersion.UAC2 && length >= CLOCK_SOURCE_LENGTH && raw.u8(i + 2) == AC_CLOCK_SOURCE) {
                clocks += raw.u8(i + 3)
            }
        }

        fun finish(): UsbAudioDevice {
            current?.build()?.let(alts::add)
            return UsbAudioDevice(version, alts.map(::link), clocks)
        }

        private fun link(alt: StreamingAlt): StreamingAlt {
            val matching = controls.filter { it.version == alt.version && alt.terminalLink in it.inputs }
            val ac = matching.singleOrNull {
                alt.interfaceNumber in it.streamingInterfaces || alt.interfaceNumber in associations[it.number].orEmptyRange()
            } ?: matching.singleOrNull() ?: return alt
            val terminal = ac.inputs.getValue(alt.terminalLink)
            val route = ac.routeFor(alt.terminalLink)
            return alt.copy(
                control = UacPlaybackControl(ac.number, terminal, ac.clockSources, ac.clockSelectors, route.feature, route.output),
            )
        }
    }

    private fun IntRange?.orEmptyRange(): IntRange = this ?: IntRange.EMPTY

    private data class Route(val output: Int?, val feature: UacFeatureUnit?)

    /** Lee las entidades y sigue la ruta lineal al terminal físico, O(e) por salida y terminal de origen. */
    private class ControlBuilder(val number: Int, val version: UacVersion) {
        val inputs = mutableMapOf<Int, Int>()
        val clockSources = mutableMapOf<Int, Int>()
        val clockSelectors = mutableMapOf<Int, List<Int>>()
        val streamingInterfaces = mutableListOf<Int>()
        private val outputs = mutableMapOf<Int, Int>()
        private val features = mutableMapOf<Int, Pair<Int, UacFeatureUnit>>()
        private val routes = mutableMapOf<Int, Route>()
        private val uac2 = version == UacVersion.UAC2

        fun read(b: ByteArray, i: Int, length: Int) {
            if (length < 4) return
            val id = b.u8(i + 3)
            when (b.u8(i + 2)) {
                AC_HEADER -> collection(b, i, length)
                AC_INPUT_TERMINAL -> input(b, i, length, id)
                AC_OUTPUT_TERMINAL -> if (length >= 9 && b.u16(i + 4) != USB_STREAMING_TERMINAL) outputs[id] = b.u8(i + 7)
                AC_FEATURE_UNIT -> feature(b, i, length, id)
                AC_CLOCK_SOURCE -> if (uac2 && length >= CLOCK_SOURCE_LENGTH) clockSources[id] = b.u8(i + 5)
                AC_CLOCK_SELECTOR -> selector(b, i, length, id)
            }
        }

        private fun collection(b: ByteArray, i: Int, length: Int) {
            if (uac2 || length < 8) return
            val count = b.u8(i + 7)
            if (length >= 8 + count) repeat(count) { streamingInterfaces += b.u8(i + 8 + it) }
        }

        private fun input(b: ByteArray, i: Int, length: Int, id: Int) {
            val minimum = if (uac2) 17 else 12
            if (length >= minimum && b.u16(i + 4) == USB_STREAMING_TERMINAL) inputs[id] = if (uac2) b.u8(i + 7) else 0
        }

        private fun selector(b: ByteArray, i: Int, length: Int, id: Int) {
            if (!uac2 || length < 5) return
            val count = b.u8(i + 4)
            if (length >= 7 + count) clockSelectors[id] = List(count) { b.u8(i + 5 + it) }
        }

        private fun feature(b: ByteArray, i: Int, length: Int, id: Int) {
            if (length < 7) return
            val start = if (uac2) 5 else 6
            val size = if (uac2) 4 else b.u8(i + 5)
            if (size == 0) return
            val controls = List((length - start - 1) / size) { channel -> b.u8(i + start + channel * size) }
            features[id] = b.u8(i + 4) to UacFeatureUnit(id, controls, version)
        }

        /** Sigue cada salida hasta la entrada USB y corta ciclos. O(s · e), con caché por terminal. */
        fun routeFor(terminal: Int): Route = routes.getOrPut(terminal) {
            val paths = outputs.mapNotNull { (output, source) ->
                val seen = mutableSetOf<Int>()
                var current = source
                var feature: UacFeatureUnit? = null
                while (seen.add(current)) {
                    if (current == terminal) return@mapNotNull Route(output, feature)
                    val unit = features[current] ?: break
                    if (feature == null) feature = unit.second
                    current = unit.first
                }
                null
            }
            Route(paths.singleOrNull()?.output, paths.map { it.feature }.distinct().singleOrNull())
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
        var rateRange: IntRange? = null
        var pcm = false
        var raw = false
        var endpoint: IsoEndpoint? = null
        var feedback: IsoEndpoint? = null
        val inputEndpoints = mutableListOf<IsoEndpoint>()
        var synchAddress = 0
        var terminalLink = 0
        var samplingFrequencyControl = false
        var lastEndpointWasData = false

        fun classSpecific(b: ByteArray, i: Int, length: Int) {
            when (b.u8(i + 2)) {
                AS_GENERAL -> general(b, i, length)
                FORMAT_TYPE -> format(b, i, length)
            }
        }

        private fun general(b: ByteArray, i: Int, length: Int) {
            if (length >= 4) terminalLink = b.u8(i + 3)
            if (version == UacVersion.UAC2 && length >= UAC2_GENERAL_LENGTH) {
                val formats = b.u32(i + 6)
                pcm = formats and 1 != 0
                raw = formats ushr 31 and 1 != 0
                channels = b.u8(i + 10)
            } else if (version == UacVersion.UAC1 && length >= UAC1_GENERAL_LENGTH) {
                pcm = b.u16(i + 5) == 1
            }
        }

        private fun format(b: ByteArray, i: Int, length: Int) {
            val uac2 = version == UacVersion.UAC2
            val minimum = if (uac2) UAC2_FORMAT_LENGTH else UAC1_FORMAT_HEADER_LENGTH
            if (length < minimum || b.u8(i + 3) != FORMAT_TYPE_I) return
            if (uac2) {
                subslotBytes = b.u8(i + 4)
                bitResolution = b.u8(i + 5)
            } else {
                channels = b.u8(i + 4)
                subslotBytes = b.u8(i + 5)
                bitResolution = b.u8(i + 6)
                uac1Rates(b, i, length)
            }
        }

        private fun uac1Rates(b: ByteArray, i: Int, length: Int) {
            val count = b.u8(i + 7)
            val first = i + UAC1_FORMAT_HEADER_LENGTH
            val required = UAC1_FORMAT_HEADER_LENGTH + (if (count == 0) 2 else count) * UAC1_RATE_LENGTH
            if (length < required) return
            if (count == 0) {
                val min = b.u24(first)
                val max = b.u24(first + UAC1_RATE_LENGTH)
                rateRange = (min..max).takeIf { min > 0 && !it.isEmpty() }
            } else {
                rates = List(count) { b.u24(first + it * UAC1_RATE_LENGTH) }.filter { it > 0 }
            }
        }

        fun endpoint(b: ByteArray, i: Int, length: Int) {
            val attributes = b.u8(i + 3)
            lastEndpointWasData = false
            if (attributes and 0x03 != 1) return // solo isócronos
            val ep = IsoEndpoint(
                address = b.u8(i + 2),
                maxPacketBytes = b.u16(i + 4) and 0x7FF,
                extraTransactions = (b.u16(i + 4) ushr 11) and 0x3,
                interval = b.u8(i + 6),
                sync = SyncType.entries[(attributes ushr 2) and 0x3],
                usage = (attributes ushr 4) and 0x3,
            )
            if (!ep.isOut) {
                inputEndpoints += ep
                if (ep.usage == 1) feedback = ep
            }
            if (ep.usage == 0 && ep.isOut) {
                endpoint = ep
                if (version == UacVersion.UAC1 && length >= 9) synchAddress = b.u8(i + 8)
                lastEndpointWasData = true
            }
        }

        fun endpointControls(b: ByteArray, i: Int) {
            if (lastEndpointWasData && version == UacVersion.UAC1 && b.u8(i + 2) == 1) {
                samplingFrequencyControl = b.u8(i + 3) and 1 != 0
            }
        }

        fun build(): StreamingAlt? {
            val ep = endpoint ?: return null
            if (bitResolution !in 1..(subslotBytes * BITS_PER_BYTE)) return null
            return StreamingAlt(
                iface, alt, channels, subslotBytes, bitResolution, rates, pcm, raw, ep, feedback ?: legacyFeedback(), rateRange,
                version, terminalLink, samplingFrequencyControl,
            )
        }

        /** USB 1.1 señaliza la realimentación explícita con bSynchAddress. */
        private fun legacyFeedback(): IsoEndpoint? = inputEndpoints.firstOrNull {
            it.address == synchAddress && it.usage == 0
        }
    }
}

enum class UacVersion { UAC1, UAC2, UAC3, UNKNOWN }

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
    /** Frecuencias discretas declaradas (UAC1). Vacío si se declara un rango o si es UAC2. */
    val sampleRates: List<Int>,
    val pcm: Boolean,
    /** UAC2 "RAW data" (p. ej. DSD nativo); no se usa: Ondara solo envía PCM o DoP. */
    val rawData: Boolean,
    val endpoint: IsoEndpoint,
    val feedback: IsoEndpoint?,
    /** Rango continuo declarado por UAC1. En UAC2 las frecuencias se piden al reloj. */
    val sampleRateRangeHz: IntRange? = null,
    val version: UacVersion = UacVersion.UNKNOWN,
    val terminalLink: Int = 0,
    val samplingFrequencyControl: Boolean = false,
    val control: UacPlaybackControl? = null,
) {
    val maxSampleRateHz: Int? get() = sampleRateRangeHz?.last ?: sampleRates.maxOrNull()
}

enum class ControlAccess { NONE, READ, READ_WRITE }

data class UacFeatureUnit(val id: Int, val channelControls: List<Int>, val version: UacVersion = UacVersion.UAC1) {
    fun volume(channel: Int): ControlAccess = access(channel, 1)

    fun mute(channel: Int): ControlAccess = access(channel, 0)

    /** Decodifica el bitmap del canal (cero = maestro). O(1). */
    private fun access(channel: Int, index: Int): ControlAccess {
        val bitmap = channelControls.getOrNull(channel) ?: return ControlAccess.NONE
        if (version == UacVersion.UAC1) return if (bitmap and (1 shl index) != 0) ControlAccess.READ_WRITE else ControlAccess.NONE
        return when ((bitmap ushr (2 * index)) and 3) {
            1 -> ControlAccess.READ
            3 -> ControlAccess.READ_WRITE
            else -> ControlAccess.NONE
        }
    }
}

data class UacPlaybackControl(
    val interfaceNumber: Int,
    val terminalClockId: Int,
    val clockSources: Map<Int, Int>,
    val clockSelectors: Map<Int, List<Int>>,
    val feature: UacFeatureUnit?,
    val outputTerminalId: Int? = null,
)

data class UsbAudioDevice(val version: UacVersion, val alts: List<StreamingAlt>, val clockSourceIds: List<Int>) {
    /**
     * Mejor ajuste para una pista: PCM, canales iguales y **resolución ≥ la de la fuente** (nunca truncar);
     * entre esos, el de menor resolución suficiente (evita relleno innecesario). En UAC1 además la frecuencia debe
     * estar declarada; en UAC2 la valida la fuente de reloj aparte. O(a).
     */
    fun bestAlt(sampleRateHz: Int, bits: Int, channels: Int): StreamingAlt? = alts
        .filter { it.pcm && it.channels == channels && it.bitResolution >= bits }
        .filter { (it.version.takeUnless { v -> v == UacVersion.UNKNOWN } ?: version) != UacVersion.UAC1 || sampleRateHz in it.sampleRates || it.sampleRateRangeHz?.contains(sampleRateHz) == true }
        .minWithOrNull(compareBy({ it.bitResolution }, { it.subslotBytes }))
}

internal fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
internal fun ByteArray.u16(i: Int) = u8(i) or (u8(i + 1) shl 8)
internal fun ByteArray.u24(i: Int) = u16(i) or (u8(i + 2) shl 16)
internal fun ByteArray.u32(i: Int) = u24(i) or (u8(i + 3) shl 24)
