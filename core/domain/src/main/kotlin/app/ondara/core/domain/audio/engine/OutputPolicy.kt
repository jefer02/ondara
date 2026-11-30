package app.ondara.core.domain.audio.engine

/**
 * Procesamiento que el usuario tiene activo **además** del formato. Lo resuelve quien conoce los ajustes (EQ, efectos,
 * preamp, ReplayGain, volumen) antes de pedir la ruta.
 */
data class ProcessingRequest(
    val eqOrEffects: Boolean = false,
    /** Ganancia digital total (ReplayGain + preamp) que **no** se pudo llevar al hardware, en dB. */
    val digitalGainDb: Double = 0.0,
    /** Volumen por software por debajo de 0 dB (solo con [VolumePreference.SOFTWARE_HQ] sin volumen por hardware). */
    val softwareVolumeDb: Double = 0.0,
    /** Velocidad ≠ 1, crossfade o fundidos activos. */
    val timeEffects: Boolean = false,
) {
    val altersSamples: Boolean
        get() = eqOrEffects || digitalGainDb != 0.0 || softwareVolumeDb != 0.0 || timeEffects
}

/** Por qué una ruta no es bit-perfect. La UI la muestra tal cual. */
enum class LossReason(val text: String) {
    RATE_UNSUPPORTED("El DAC no admite la frecuencia de la fuente: re-muestrea Ondara"),
    FIXED_RATE("Frecuencia fija activada: re-muestrea Ondara"),
    DEPTH_UNSUPPORTED("El destino no admite la profundidad de la fuente"),
    PROCESSING("Procesamiento activo (EQ, efectos, preamp digital o volumen por software)"),
    DSD_TO_PCM("DSD convertido a PCM"),
    BLUETOOTH("Bluetooth vuelve a comprimir con su códec: nunca es bit-perfect"),
    SYSTEM_MIXER("Android mezcla la señal y puede re-muestrear"),
    NOT_EXCLUSIVE("La salida interna pasa por el mezclador de Android"),
}

/**
 * Decisión de ruta para una pista. [outputFormat] es lo que se entrega al destino; [resampleToHz] no es nulo solo si
 * Ondara re-muestrea (con libsoxr). [ditherBits] es la longitud de palabra a la que se aplica dither, o `null` si no
 * hace falta (ruta sin procesamiento o salida float).
 */
data class RouteDecision(
    val mode: OutputMode,
    val outputFormat: PcmFormat,
    val resampleToHz: Int? = null,
    val ditherBits: Int? = null,
    val dsd: DsdMode? = null,
    val loss: LossReason? = null,
) {
    val usesOndaraChain: Boolean get() = mode == OutputMode.PROCESSED
}

/**
 * Política de rutas de v7 (principios 1–4). Función pura y determinista: O(r) en las frecuencias del destino.
 *
 * - Bit-perfect solo en un destino exclusivo, sin procesamiento, a la frecuencia de la fuente y con profundidad ≥ la
 *   de la fuente (16 bits en ranura de 24/32 sigue siendo bit-perfect).
 * - Si hay que re-muestrear, lo hace Ondara, hacia la frecuencia del destino ([bestRate]).
 * - Bluetooth nunca es bit-perfect ni directo.
 */
object OutputPolicy {
    private val FAMILY_44 = listOf(44_100, 88_200, 176_400, 352_800, 705_600)
    private val FAMILY_48 = listOf(48_000, 96_000, 192_000, 384_000, 768_000)

    fun decide(
        kind: OutputKind,
        source: PcmFormat,
        caps: OutputCapabilities,
        config: OutputConfig,
        processing: ProcessingRequest = ProcessingRequest(),
    ): RouteDecision {
        if (config.mode == RequestedMode.SYSTEM) {
            return RouteDecision(OutputMode.SYSTEM, source, loss = LossReason.SYSTEM_MIXER)
        }
        if (source.isDsd) return decideDsd(kind, source, caps, config, processing)
        return when (kind) {
            OutputKind.USB_DAC -> decideUsb(source, caps, config, processing)
            OutputKind.SPEAKER, OutputKind.WIRED -> decideInternal(source, caps, config, processing)
            OutputKind.BLUETOOTH -> processed(source, caps, linkRate(source, caps), LossReason.BLUETOOTH, config)
        }
    }

    private fun decideUsb(source: PcmFormat, caps: OutputCapabilities, config: OutputConfig, processing: ProcessingRequest): RouteDecision {
        val fixed = config.fixedSampleRateHz?.takeIf { it in caps.sampleRatesHz }
        val rateOk = source.sampleRateHz in caps.sampleRatesHz
        val depthOk = caps.maxIntegerBits >= source.validBits
        val targetRate = when {
            fixed != null -> fixed
            rateOk -> source.sampleRateHz
            else -> bestRate(source.sampleRateHz, caps.sampleRatesHz) ?: source.sampleRateHz
        }
        val clean = config.mode == RequestedMode.BIT_PERFECT && !processing.altersSamples &&
            source.encoding != SampleEncoding.FLOAT32 && caps.exclusive
        if (clean && targetRate == source.sampleRateHz && depthOk) {
            return RouteDecision(OutputMode.BIT_PERFECT, source.copy(encoding = integerContainer(source.validBits, caps)))
        }
        val loss = when {
            fixed != null && fixed != source.sampleRateHz -> LossReason.FIXED_RATE
            targetRate != source.sampleRateHz -> LossReason.RATE_UNSUPPORTED
            !depthOk -> LossReason.DEPTH_UNSUPPORTED
            else -> LossReason.PROCESSING
        }
        return processed(source, caps, targetRate, loss, config)
    }

    private fun decideInternal(source: PcmFormat, caps: OutputCapabilities, config: OutputConfig, processing: ProcessingRequest): RouteDecision {
        val directOk = config.mode == RequestedMode.DIRECT_AUTO && caps.exclusive && !processing.altersSamples &&
            source.sampleRateHz in caps.sampleRatesHz && caps.maxIntegerBits >= source.validBits
        if (directOk) return RouteDecision(OutputMode.DIRECT, source.copy(encoding = integerContainer(source.validBits, caps)))
        val rate = caps.nativeSampleRateHz ?: bestRate(source.sampleRateHz, caps.sampleRatesHz) ?: source.sampleRateHz
        return processed(source, caps, rate, LossReason.NOT_EXCLUSIVE, config)
    }

    private fun decideDsd(
        kind: OutputKind, source: PcmFormat, caps: OutputCapabilities, config: OutputConfig, processing: ProcessingRequest,
    ): RouteDecision {
        val usb = kind == OutputKind.USB_DAC && caps.exclusive && config.mode == RequestedMode.BIT_PERFECT && !processing.altersSamples
        if (usb && config.dsd == DsdMode.NATIVE && caps.supportsNativeDsd) {
            return RouteDecision(OutputMode.BIT_PERFECT, source.copy(encoding = SampleEncoding.DSD_NATIVE), dsd = DsdMode.NATIVE)
        }
        if (usb && config.dsd != DsdMode.PCM && caps.supportsDop && source.sampleRateHz in caps.sampleRatesHz) {
            return RouteDecision(OutputMode.BIT_PERFECT, source.copy(encoding = SampleEncoding.DOP, validBits = 24), dsd = DsdMode.DOP)
        }
        // DSD → PCM: el decodificador entrega PCM (p. ej. 88,2 kHz para DSD64); se trata como fuente procesada.
        val pcmRate = caps.nativeSampleRateHz ?: bestRate(DSD_PCM_RATE, caps.sampleRatesHz) ?: DSD_PCM_RATE
        val pcm = source.copy(sampleRateHz = DSD_PCM_RATE, encoding = SampleEncoding.FLOAT32, validBits = 32)
        return processed(pcm, caps, pcmRate, LossReason.DSD_TO_PCM, config).copy(dsd = DsdMode.PCM)
    }

    private fun processed(source: PcmFormat, caps: OutputCapabilities, rate: Int, loss: LossReason, config: OutputConfig): RouteDecision {
        val encoding = when {
            caps.acceptsFloat -> SampleEncoding.FLOAT32
            caps.maxIntegerBits >= 32 -> SampleEncoding.INT32
            caps.maxIntegerBits >= 24 -> SampleEncoding.INT24_IN_32.takeIf { caps.supports24In32 } ?: SampleEncoding.INT24_PACKED
            else -> SampleEncoding.INT16
        }
        val format = PcmFormat(rate, source.channels, encoding)
        val dither = format.validBits.takeIf { encoding != SampleEncoding.FLOAT32 && config.dither != DitherMode.OFF }
        return RouteDecision(OutputMode.PROCESSED, format, resampleToHz = rate.takeIf { it != source.sampleRateHz }, ditherBits = dither, loss = loss)
    }

    private fun linkRate(source: PcmFormat, caps: OutputCapabilities): Int =
        caps.nativeSampleRateHz ?: bestRate(source.sampleRateHz, caps.sampleRatesHz) ?: DEFAULT_BT_RATE

    /**
     * Mejor frecuencia de destino cuando la de la fuente no está disponible (principio 3). Preferencia: múltiplo entero
     * de la misma familia ≥ fuente (44,1 → 88,2 → 176,4), después la mayor de la familia, después la menor de la otra
     * familia ≥ fuente, y por último la mayor disponible. O(r).
     */
    fun bestRate(sourceHz: Int, supported: Set<Int>): Int? {
        if (supported.isEmpty()) return null
        if (sourceHz in supported) return sourceHz
        val family = if (sourceHz % 11_025 == 0) FAMILY_44 else FAMILY_48
        val sameFamily = supported.filter { it in family || (it % sourceHz == 0) }
        return sameFamily.filter { it >= sourceHz }.minOrNull()
            ?: sameFamily.maxOrNull()
            ?: supported.filter { it >= sourceHz }.minOrNull()
            ?: supported.max()
    }

    /** Contenedor entero más pequeño que conserva [bits] entre los que ofrece el destino: nunca reduce la profundidad. */
    private fun integerContainer(bits: Int, caps: OutputCapabilities): SampleEncoding {
        caps.integerContainers
            .filter { it.integerBits >= bits }
            .minWithOrNull(compareBy({ it.integerBits }, { it.containerBytes }))
            ?.let { return it }
        return when {
            bits <= 16 && caps.maxIntegerBits == 16 -> SampleEncoding.INT16
            caps.maxIntegerBits in 24..31 -> SampleEncoding.INT24_PACKED
            else -> SampleEncoding.INT32
        }
    }

    /** DSD → PCM a 88,2 kHz (DSD64 / 32): conserva la banda útil y es múltiplo entero de 44,1 kHz. */
    const val DSD_PCM_RATE = 88_200
    private const val DEFAULT_BT_RATE = 48_000
}

private val OutputCapabilities.supports24In32: Boolean get() = SampleEncoding.INT24_IN_32 in integerContainers

private val SampleEncoding.integerBits: Int
    get() = when (this) {
        SampleEncoding.INT16 -> 16
        SampleEncoding.INT24_PACKED, SampleEncoding.INT24_IN_32 -> 24
        SampleEncoding.INT32 -> 32
        else -> 0
    }
