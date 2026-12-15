package app.ondara.core.domain.audio.engine

import java.util.Locale

/** Datos del transporte USB para el informe ("USB 2.0 isócrono asíncrono"). */
data class UsbTransport(val highSpeed: Boolean, val sync: String)

/** Entrada del constructor de la ruta de la señal. Todo lo que no se sabe va a `null` y no se inventa. */
data class SignalPathInput(
    val kind: OutputKind,
    val codec: String?,
    val source: PcmFormat,
    val decision: RouteDecision,
    val gain: GainPlan,
    val eqOrEffects: Boolean = false,
    val deviceName: String? = null,
    val usbTransport: UsbTransport? = null,
    /** Driver propio de Ondara (USB) o vía oficial de Android 14. */
    val ondaraDriver: Boolean = true,
    /** Solo si una API pública lo devolvió. `null` → "Códec gestionado por el sistema". */
    val bluetoothCodec: String? = null,
    val verification: BitPerfectVerification = BitPerfectVerification.NOT_CHECKED,
)

/**
 * Construye el [SignalPathReport] en el orden real de la cadena. Solo añade las etapas activas. O(1).
 * Bluetooth nunca puede quedar como bit-perfect: el códec siempre altera las muestras.
 */
object SignalPathBuilder {
    fun build(input: SignalPathInput): SignalPathReport {
        val d = input.decision
        val stages = mutableListOf<SignalStage>()
        stages += SignalStage(StageKind.SOURCE, sourceLabel(input.codec, input.source))
        if (d.dsd == DsdMode.PCM) stages += SignalStage(StageKind.DSD, "DSD → PCM ${khz(OutputPolicy.DSD_PCM_RATE)} kHz", altersSamples = true)
        if (input.gain.digitalGainDb != 0.0) {
            stages += SignalStage(StageKind.PREAMP, "Preamp digital ${signedDb(input.gain.digitalGainDb)}", altersSamples = true)
        }
        if (input.eqOrEffects) stages += SignalStage(StageKind.EQ, "Ecualizador y efectos (64 bits)", altersSamples = true)
        d.resampleToHz?.let {
            stages += SignalStage(StageKind.RESAMPLER, "Re-muestreo de Ondara ${khz(input.source.sampleRateHz)} → ${khz(it)} kHz", "libsoxr VHQ, fase lineal", altersSamples = true)
        }
        if (input.gain.softwareVolumeDb != 0.0) {
            stages += SignalStage(StageKind.SOFTWARE_VOLUME, "Volumen por software ${signedDb(input.gain.softwareVolumeDb)}", altersSamples = true)
        }
        if (input.gain.limiter) stages += SignalStage(StageKind.LIMITER, "Limitador true-peak", altersSamples = true)
        d.ditherBits?.let { stages += SignalStage(StageKind.DITHER, "Dither TPDF a $it bits", altersSamples = true) }
        if (d.dsd == DsdMode.DOP) stages += SignalStage(StageKind.DSD, "DoP (DSD sobre PCM)")
        if (d.dsd == DsdMode.NATIVE) stages += SignalStage(StageKind.DSD, "DSD nativo")
        stages += outputStages(input)
        return SignalPathReport(stages, d.mode, input.verification.takeIf { d.mode == OutputMode.BIT_PERFECT } ?: BitPerfectVerification.NOT_CHECKED)
    }

    /** Etapa efectiva, publicada por el mezclador solo al escribir PCM solapado. O(1). */
    fun withOverlap(report: SignalPathReport, active: Boolean, outputMix: Boolean = false): SignalPathReport {
        if (!active || !report.mode.allowsMixer || report.stages.any { it.kind == StageKind.DRIVER }) return report
        val sourceEnd = report.stages.indexOfLast { it.kind == StageKind.SOURCE || it.kind == StageKind.DECODER } + 1
        val outputStart = report.stages.indexOfFirst { it.kind == StageKind.SYSTEM_MIXER }
        val index = if (outputMix && outputStart >= 0) outputStart else sourceEnd
        val stages = report.stages.take(index) +
            SignalStage(StageKind.EFFECTS, "Solapamiento de pistas", altersSamples = true) + report.stages.drop(index)
        return SignalPathReport(stages, OutputMode.PROCESSED, BitPerfectVerification.NOT_CHECKED)
    }

    /** El mezclador PCM va después del solapamiento y antes de la etapa de salida. */
    fun withMixer(report: SignalPathReport, active: Boolean, altersSamples: Boolean = true): SignalPathReport {
        if (!active || !report.mode.allowsMixer) return report
        val index = report.stages.indexOfLast { it.kind == StageKind.SOURCE || it.kind == StageKind.DECODER } + 1
        return report.copy(stages = report.stages.take(index) +
            SignalStage(StageKind.SOUND_MIXER, "Mezclador de sonido", altersSamples = altersSamples) + report.stages.drop(index))
    }

    private fun outputStages(input: SignalPathInput): List<SignalStage> {
        val d = input.decision
        val out = d.outputFormat
        val device = input.deviceName ?: defaultName(input.kind)
        return when (input.kind) {
            OutputKind.USB_DAC -> buildList {
                val driver = if (input.ondaraDriver) "Driver USB de Ondara" else "Android (mezclador bit a bit)"
                add(SignalStage(StageKind.DRIVER, driver))
                input.usbTransport?.let {
                    add(SignalStage(StageKind.TRANSPORT, "USB ${if (it.highSpeed) "2.0" else "1.1"} isócrono ${it.sync}"))
                }
                add(SignalStage(StageKind.DEVICE, "$device ${depth(out)}/${khz(out.sampleRateHz)}"))
                input.gain.hardwareDb?.let { add(SignalStage(StageKind.HARDWARE_VOLUME, "Volumen por hardware ${signedDb(it)}")) }
            }
            OutputKind.BLUETOOTH -> listOf(
                SignalStage(StageKind.SYSTEM_MIXER, "Android ${khz(out.sampleRateHz)} kHz"),
                SignalStage(StageKind.BLUETOOTH_CODEC, input.bluetoothCodec ?: "Códec gestionado por el sistema", altersSamples = true),
                SignalStage(StageKind.DEVICE, device),
            )
            OutputKind.SPEAKER, OutputKind.WIRED -> buildList {
                val path = if (d.mode == OutputMode.DIRECT) "Salida directa de Android" else "Mezclador de Android"
                add(SignalStage(StageKind.SYSTEM_MIXER, "$path ${khz(out.sampleRateHz)} kHz", altersSamples = d.mode == OutputMode.SYSTEM))
                add(SignalStage(StageKind.DEVICE, device))
            }
        }
    }

    /** Línea de una sola frase, p. ej. `FLAC 24 bits / 96 kHz → … · Bit-perfect verificado ✓`. */
    fun summary(report: SignalPathReport): String {
        val chain = buildString {
            report.stages.forEachIndexed { i, stage ->
                if (i > 0) append(if (stage.kind == StageKind.HARDWARE_VOLUME) " · " else " → ")
                append(stage.label)
            }
        }
        val end = when {
            report.isBitPerfect && report.verification == BitPerfectVerification.VERIFIED -> "Bit-perfect verificado ✓"
            report.isBitPerfect -> "Bit-perfect"
            report.mode == OutputMode.DIRECT -> "Directo"
            report.mode == OutputMode.SYSTEM -> "Sistema (Android)"
            else -> "Procesado: se pierde el bit-perfect en «${report.bitPerfectLostAt?.label ?: "el destino"}»"
        }
        return "$chain · $end"
    }

    private fun defaultName(kind: OutputKind) = when (kind) {
        OutputKind.USB_DAC -> "DAC USB"
        OutputKind.SPEAKER -> "Altavoz"
        OutputKind.WIRED -> "Auriculares con cable"
        OutputKind.BLUETOOTH -> "Bluetooth"
    }

    private fun sourceLabel(codec: String?, f: PcmFormat): String {
        val name = codec?.let { "$it " }.orEmpty()
        return if (f.isDsd) codec ?: "DSD" else "$name${f.validBits} bits / ${khz(f.sampleRateHz)} kHz"
    }

    private fun depth(f: PcmFormat): String = when (f.encoding) {
        SampleEncoding.FLOAT32 -> "float32"
        SampleEncoding.DOP, SampleEncoding.DSD_NATIVE -> "DSD"
        else -> "${f.validBits}"
    }

    /** 44 100 → "44,1"; 96 000 → "96". */
    fun khz(hz: Int): String {
        val tenths = (hz + 50) / 100
        return if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10},${tenths % 10}"
    }

    /** −18,5 dB / +6,0 dB con coma decimal. */
    fun signedDb(db: Double): String {
        val text = String.format(Locale.ROOT, "%+.1f", db).replace('.', ',').replace('-', '−')
        return "$text dB"
    }
}

val OutputMode.allowsMixer: Boolean get() = this == OutputMode.PROCESSED || this == OutputMode.SYSTEM
