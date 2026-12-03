package app.ondara.playback.audio

import androidx.media3.common.MimeTypes
import app.ondara.core.domain.audio.engine.BitPerfectVerification
import app.ondara.core.domain.audio.engine.DsdMode
import app.ondara.core.domain.audio.engine.GainPlan
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.domain.audio.engine.OutputMode
import app.ondara.core.domain.audio.engine.PcmFormat
import app.ondara.core.domain.audio.engine.RouteDecision
import app.ondara.core.domain.audio.engine.SampleEncoding
import app.ondara.core.domain.audio.engine.SignalPathBuilder
import app.ondara.core.domain.audio.engine.SignalPathInput
import app.ondara.core.domain.audio.engine.SignalPathReport
import app.ondara.core.domain.audio.engine.UsbTransport
import app.ondara.core.domain.audio.engine.LossReason
import app.ondara.core.usbaudio.StreamingAlt
import app.ondara.core.usbaudio.SyncType

/** Ondara re-muestrea hacia [toHz] porque el DAC no admite la fuente ([LossReason.RATE_UNSUPPORTED]) o por frecuencia fija. */
internal data class UsbResample(val toHz: Int, val ditherBits: Int?, val loss: LossReason)

/**
 * Lo que el sink USB sabe de la pista al abrir el DAC: base de la «Ruta de la señal». El volumen por hardware y la
 * verificación cambian durante la pista y los pone [report]. Nada se infiere que el sink no haga de verdad.
 */
internal data class UsbRouteInfo(
    val codec: String?,
    val source: PcmFormat,
    val decision: RouteDecision,
    val transport: UsbTransport,
) {
    /** O(1). [hardwareDb] es el volumen que el DAC confirmó, si tiene Feature Unit. */
    fun report(deviceName: String?, hardwareDb: Double?, verification: BitPerfectVerification): SignalPathReport =
        SignalPathBuilder.build(
            SignalPathInput(
                kind = OutputKind.USB_DAC,
                codec = codec,
                source = source,
                decision = decision,
                gain = GainPlan(hardwareDb = hardwareDb, digitalGainDb = 0.0, softwareVolumeDb = 0.0, limiter = decision.usesOndaraChain),
                deviceName = deviceName,
                usbTransport = transport,
                verification = verification,
            ),
        )

    companion object {
        /**
         * El controlador propio solo transporta (sin SRC, ganancia ni dither): con la profundidad de la fuente
         * conocida, la ruta es BIT_PERFECT; si llega float sin saber de cuántos bits venía, se entrega sin pasar por
         * Android pero no se puede afirmar que sea bit a bit → DIRECT. O(1).
         */
        fun of(
            codec: String?, sampleRate: Int, channels: Int, pcm: UsbPcm, sourceBits: Int?, session: UsbDirectSession,
            resample: UsbResample? = null,
            dop: Boolean = false,
        ): UsbRouteInfo {
            val bits = sourceBits ?: pcm.bits.takeUnless { pcm == UsbPcm.FLOAT }
            val encoding = if (dop) SampleEncoding.DOP else bits?.let(::integerEncoding) ?: SampleEncoding.FLOAT32
            val source = PcmFormat(sampleRate, channels, encoding, bits ?: Float.SIZE_BITS)
            val alt = session.alt
            val output = PcmFormat(resample?.toHz ?: sampleRate, channels, dacEncoding(alt), alt.bitResolution)
            val mode = if (bits != null) OutputMode.BIT_PERFECT else OutputMode.DIRECT
            val sync = when (alt.endpoint.sync) {
                SyncType.ASYNC -> "asíncrono"
                SyncType.ADAPTIVE -> "adaptativo"
                SyncType.SYNC -> "síncrono"
                SyncType.NONE -> "sin sincronía"
            }
            val decision = resample?.let {
                RouteDecision(OutputMode.PROCESSED, output, resampleToHz = it.toHz, ditherBits = it.ditherBits, loss = it.loss)
            } ?: RouteDecision(mode, output, dsd = DsdMode.DOP.takeIf { dop })
            return UsbRouteInfo(codec, source, decision, UsbTransport(session.highSpeed, sync))
        }

        private fun integerEncoding(bits: Int) = when {
            bits <= 16 -> SampleEncoding.INT16
            bits <= 24 -> SampleEncoding.INT24_PACKED
            else -> SampleEncoding.INT32
        }

        /** Contenedor del ajuste alternativo del DAC (24 en 32 alineado arriba, como USB Audio). O(1). */
        fun dacEncoding(alt: StreamingAlt) = when {
            alt.subslotBytes <= 2 -> SampleEncoding.INT16
            alt.subslotBytes == 3 -> SampleEncoding.INT24_PACKED
            alt.bitResolution <= 24 -> SampleEncoding.INT24_IN_32
            else -> SampleEncoding.INT32
        }

        /** Nombre corto del códec de la pista para la ruta («FLAC», «MP3»…), o `null` si no se sabe. O(1). */
        fun codecName(mime: String?): String? = when (mime) {
            MimeTypes.AUDIO_FLAC, "audio/x-flac" -> "FLAC"
            MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_OPUS -> "Opus"
            MimeTypes.AUDIO_VORBIS -> "Vorbis"
            MimeTypes.AUDIO_RAW, MimeTypes.AUDIO_WAV -> "PCM"
            else -> null
        }
    }
}
