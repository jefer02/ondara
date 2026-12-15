package app.ondara.feature.settings

import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.domain.audio.engine.DsdMode
import app.ondara.core.domain.audio.engine.DitherMode
import app.ondara.core.domain.audio.engine.PreampTarget
import app.ondara.core.domain.audio.engine.ReplayGainMode
import app.ondara.core.domain.audio.engine.SrcQuality
import app.ondara.core.domain.audio.engine.LossReason
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.domain.audio.engine.OutputMode
import app.ondara.core.domain.audio.engine.RequestedMode
import app.ondara.core.domain.audio.engine.RouteDecision
import app.ondara.core.domain.audio.engine.SignalPathReport
import app.ondara.core.domain.audio.engine.SignalStage
import app.ondara.core.domain.audio.engine.StageKind
import app.ondara.core.domain.audio.engine.VolumePreference
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.model.QualityBadge
import java.util.Locale

internal data class EngineOption<T>(
    val value: T,
    val label: String,
    val detail: String? = null,
    val unavailable: String? = null,
)

internal fun modeOptions(kind: OutputKind) = buildList {
    if (kind == OutputKind.USB_DAC) {
        add(EngineOption(RequestedMode.BIT_PERFECT, "Bit-perfect", "Conserva las muestras cuando la ruta y el formato lo permiten."))
    }
    if (kind != OutputKind.BLUETOOTH) {
        add(EngineOption(RequestedMode.DIRECT_AUTO, "Directo automático", "Prefiere una ruta directa cuando el dispositivo admite el formato."))
    }
    add(EngineOption(RequestedMode.PROCESSED_HQ, "Procesado HQ", "Usa el procesamiento de Ondara cuando la ruta lo permite."))
    add(EngineOption(RequestedMode.SYSTEM, "Sistema", "Delega la salida al mezclador de Android."))
}

internal fun volumeOptions(hasFeatureUnit: Boolean) = listOf(
    EngineOption(VolumePreference.HARDWARE, "Hardware del DAC",
        unavailable = if (hasFeatureUnit) null else "Requiere un DAC con unidad de volumen (Feature Unit) detectada."),
    EngineOption(VolumePreference.SOFTWARE_HQ, "Software HQ"),
    EngineOption(VolumePreference.FIXED, "Fijo"),
)

internal val dsdOptions = listOf(
    EngineOption(DsdMode.DOP, "DoP", "Transporta DSD en tramas PCM compatibles."),
    EngineOption(DsdMode.NATIVE, "Nativo", unavailable = "DSD nativo aún no disponible; se usa DoP"),
    EngineOption(DsdMode.PCM, "Convertir a PCM"),
)

internal fun AudioRouteKind.outputKind() = when (this) {
    AudioRouteKind.USB_DAC -> OutputKind.USB_DAC
    AudioRouteKind.SPEAKER -> OutputKind.SPEAKER
    AudioRouteKind.WIRED -> OutputKind.WIRED
    AudioRouteKind.BLUETOOTH -> OutputKind.BLUETOOTH
    AudioRouteKind.OTHER -> null
}

internal fun OutputKind.title() = when (this) {
    OutputKind.USB_DAC -> "DAC USB"
    OutputKind.SPEAKER -> "Altavoz"
    OutputKind.WIRED -> "Cable"
    OutputKind.BLUETOOTH -> "Bluetooth"
}

internal data class SignalPathUi(
    val headline: String = "Sin reproducción",
    val verificationDuration: String? = null,
    val decoderCheck: String? = null,
    val stages: List<SignalStageUi> = emptyList(),
    val diagnostics: List<String> = emptyList(),
)

internal data class SignalStageUi(val stage: SignalStage, val loss: String?)

/** Presenta solo datos publicados por la ruta y el controlador. O(n) tiempo y espacio para n etapas. */
internal fun signalPathUi(
    report: SignalPathReport?,
    decision: RouteDecision?,
    usb: UsbDirectState,
): SignalPathUi {
    if (report == null) return SignalPathUi()
    val firstLoss = report.bitPerfectLostAt
    val decisionLoss = decision?.takeIf { it.mode == report.mode }?.loss
    val stageLoss = stageLoss(firstLoss, decisionLoss)
    val loss = decisionLoss?.text ?: stageLoss ?: if (report.mode == OutputMode.DIRECT)
        "Salida directa sin confirmación bit a bit" else "La ruta no confirma una salida bit a bit"
    val mismatch = usb.verification == BitPerfectVerification.MISMATCH ||
        report.verification == BitPerfectVerification.MISMATCH
    val verified = report.isBitPerfect && !mismatch && usb.verification == BitPerfectVerification.VERIFIED
    val headline = when {
        mismatch -> "No bit-perfect: las muestras enviadas y decodificadas no coinciden"
        verified -> "Bit-perfect verificado"
        report.isBitPerfect -> "Bit-perfect (sin verificar todavía)"
        else -> "No bit-perfect: $loss"
    }
    return SignalPathUi(
        headline = headline,
        verificationDuration = verifiedMinutes(usb).takeIf { verified },
        decoderCheck = if (usb.flacMd5 == BitPerfectVerification.VERIFIED) "Decodificador comprobado (MD5)" else null,
        stages = report.stages.map { stage -> SignalStageUi(stage, stageLoss.takeIf { stage === firstLoss }) },
        diagnostics = usbDiagnostics(usb),
    )
}

/** Motivo que se muestra en la etapa donde se pierde el bit a bit. O(1). */
private fun stageLoss(firstLoss: SignalStage?, decisionLoss: LossReason?): String? = when (firstLoss?.kind) {
    StageKind.BLUETOOTH_CODEC -> LossReason.BLUETOOTH.text
    StageKind.SYSTEM_MIXER -> LossReason.SYSTEM_MIXER.text
    StageKind.DSD -> LossReason.DSD_TO_PCM.text
    StageKind.RESAMPLER -> decisionLoss?.takeIf { it == LossReason.FIXED_RATE || it == LossReason.RATE_UNSUPPORTED }?.text
        ?: firstLoss.label
    StageKind.REPLAY_GAIN, StageKind.PREAMP, StageKind.EQ, StageKind.EFFECTS, StageKind.SOUND_MIXER, StageKind.SOFTWARE_VOLUME,
    StageKind.LIMITER, StageKind.DITHER -> LossReason.PROCESSING.text
    else -> firstLoss?.label
}

private fun verifiedMinutes(usb: UsbDirectState): String? {
    val rate = usb.sampleRateHz?.takeIf { it > 0 } ?: return null
    if (usb.verifiedFrames <= 0) return null
    return "${number(usb.verifiedFrames / (rate * 60.0), "%.2f")} min verificados"
}

private fun usbDiagnostics(usb: UsbDirectState): List<String> = if (usb.claimed) buildList {
    add("Llenado del búfer · ${number(usb.bufferFill * 100, "%.0f")} %")
    usb.clockDriftPpm?.let { add("Deriva del reloj · ${number(it, "%.1f")} ppm") }
    usb.audioThreadLoad?.let { add("Carga del hilo de audio · ${number(it * 100, "%.0f")} %") }
    add("Vaciados del búfer · ${usb.underruns}")
    add("Errores de URB · ${usb.errors}")
} else emptyList()

internal fun number(value: Number, format: String = "%.1f") =
    String.format(Locale.forLanguageTag("es"), format, value.toDouble())

internal val preampTargets = listOf(
    EngineOption(PreampTarget.AUTO, "Auto"),
    EngineOption(PreampTarget.HARDWARE, "Hardware"),
    EngineOption(PreampTarget.DIGITAL, "Digital"),
)

internal val replayGainOptions = listOf(
    EngineOption(ReplayGainMode.OFF, "Desactivado"),
    EngineOption(ReplayGainMode.TRACK, "Por pista"),
    EngineOption(ReplayGainMode.ALBUM, "Por álbum"),
)

internal val srcOptions = listOf(
    EngineOption(SrcQuality.HIGH, "Alta"),
    EngineOption(SrcQuality.VERY_HIGH, "Muy alta", "libsoxr VHQ"),
)

internal val ditherOptions = listOf(
    EngineOption(DitherMode.AUTO, "Automático", "TPDF solo cuando se procesa"),
    EngineOption(DitherMode.TPDF, "TPDF"),
    EngineOption(DitherMode.TPDF_SHAPED, "TPDF con modelado"),
    EngineOption(DitherMode.OFF, "Desactivado"),
)

private val commonRates = listOf(44_100, 48_000, 88_200, 96_000, 176_400, 192_000)

/** Ordena las frecuencias publicadas y conserva cualquier valor guardado. O(r log r) tiempo y O(r) espacio. */
internal fun rateOptions(output: EngineOutput, savedRate: Int?): List<EngineOption<Int?>> {
    val rates = output.rates.filter { it > 0 }.ifEmpty { commonRates }.toSortedSet()
    return buildList {
        add(EngineOption(null, "Desactivado"))
        rates.forEach { add(EngineOption(it, "${QualityBadge.formatKhz(it)} kHz")) }
        if (savedRate != null && savedRate !in rates) {
            add(EngineOption(savedRate, "${QualityBadge.formatKhz(savedRate)} kHz", unavailable = "La salida no anuncia esta frecuencia."))
        }
    }
}

internal fun selectionState(selected: Boolean) = if (selected) "Seleccionado" else "Sin seleccionar"

internal fun sliderLabel(value: Number, units: String, decimals: Boolean) =
    listOf(number(value, if (decimals) "%.1f" else "%.0f"), units).filter(String::isNotEmpty).joinToString(" ")

/** Ajustes que se guardan pero esta versión aún no aplica; la pantalla no promete lo que no hace. O(1). */
internal object PendingNotes {
    const val REPLAY_GAIN = "ReplayGain aún no se aplica en la reproducción; el ajuste se guarda."
    const val URB = "URB en vuelo y su duración aún no se aplican: el controlador usa los valores que mejor van con el DAC."
    const val SYSTEM_VOLUME = "En esta salida el volumen lo controla Android."
    const val USB_VOLUME = "Con el controlador propio solo se aplica el volumen por hardware del DAC; Software HQ y Fijo aún no se aplican."
    const val USB_MODE = "Con el controlador propio, Directo automático y Procesado HQ envían las muestras sin cambios salvo que haga falta SRC."
    const val USB_PREAMP_HW = "Se aplica en el volumen del DAC: el bit-perfect se conserva. Lo que pase del máximo del DAC se descarta."
    const val USB_PREAMP_DIGITAL = "En el DAC USB el preamp digital aún no se aplica; solo funciona por hardware (DAC con unidad de volumen)."
}

internal fun volumeNote(kind: OutputKind, volume: VolumePreference) = when {
    kind != OutputKind.USB_DAC -> PendingNotes.SYSTEM_VOLUME
    volume != VolumePreference.HARDWARE -> PendingNotes.USB_VOLUME
    else -> null
}

internal fun modeNote(kind: OutputKind, mode: RequestedMode) =
    PendingNotes.USB_MODE.takeIf { kind == OutputKind.USB_DAC && (mode == RequestedMode.DIRECT_AUTO || mode == RequestedMode.PROCESSED_HQ) }

internal fun preampNote(kind: OutputKind, config: app.ondara.core.domain.audio.engine.OutputConfig, hardwareVolume: Boolean): String? {
    if (config.preamp.isNeutral) return null
    if (kind != OutputKind.USB_DAC) return "Con preamp distinto de 0 dB se pierde el bit-perfect. ${LossReason.PROCESSING.text}."
    val hardware = hardwareVolume && config.volume == VolumePreference.HARDWARE && config.preamp.target != PreampTarget.DIGITAL
    return if (hardware) PendingNotes.USB_PREAMP_HW else PendingNotes.USB_PREAMP_DIGITAL
}
