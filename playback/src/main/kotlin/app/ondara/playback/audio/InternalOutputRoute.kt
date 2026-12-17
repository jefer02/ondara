package app.ondara.playback.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.domain.audio.engine.AudioEngineSettings
import app.ondara.core.domain.audio.engine.DitherMode
import app.ondara.core.domain.audio.engine.DsdMode
import app.ondara.core.domain.audio.engine.InternalOutputs
import app.ondara.core.domain.audio.engine.InternalProbe
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.OutputKind
import app.ondara.core.domain.audio.engine.PcmFormat
import app.ondara.core.domain.audio.engine.SampleEncoding
import app.ondara.core.domain.audio.engine.RequestedMode
import app.ondara.core.domain.audio.engine.allowsMixer
import app.ondara.core.dsp.DspChainConfig
import app.ondara.core.dsp.NativeDspChain
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioRouteKind

/** Lo que [DeviceAudioSink] necesita para armar la etapa HQ: la cadena y el formato float que recibe Android. */
internal data class AndroidAudioPlan(
    val hq: HqPlan?,
    val mixerRoute: MixerRoute,
    val publish: (() -> Boolean)? = null,
)

internal data class HqPlan(val dsp: DspChainConfig, val outputRateHz: Int)

/**
 * Ruta de las salidas internas (altavoz, cable, Bluetooth) para cada pista que va por Android. Lee del sistema lo que
 * las API públicas dan ([probe]), decide con [InternalOutputs] y publica la decisión y la «Ruta de la señal» en el
 * monitor. Devuelve un [HqPlan] solo si la cadena de Ondara tiene trabajo (SRC o ganancia).
 *
 * Códec Bluetooth: no hay API pública sin permisos de sistema (`BluetoothA2dp.getCodecStatus` es `@SystemApi` y pide
 * `BLUETOOTH_PRIVILEGED`): siempre `null` → «Códec gestionado por el sistema».
 *
 * Se llama desde el hilo de Media3 al configurar una pista (llamadas Binder al `AudioManager`, nunca por búfer).
 */
@UnstableApi
internal class InternalOutputRoute(
    private val audio: AudioManager?,
    private val activeRoute: () -> AudioOutputRoute?,
    private val settings: AudioEngineSettings,
    private val publish: (InternalPlanResult?) -> Boolean,
) {
    /** Resultado publicado (para el monitor de rutas). */
    data class InternalPlanResult(
        val decision: app.ondara.core.domain.audio.engine.RouteDecision,
        val report: app.ondara.core.domain.audio.engine.SignalPathReport,
    )

    /**
     * [effectsActive]: EQ, efectos o «saltar silencios» (la etapa no se arma). [sourceBits]: profundidad real si el
     * decodificador entrega float. O(r).
     */
    fun plan(format: Format, sourceBits: Int?, codec: String?, effectsActive: Boolean): AndroidAudioPlan {
        val route = activeRoute()
        val kind = route?.kind?.toOutputKind()
        val input = inputFormat(format, sourceBits)
        if (kind == null || input == null) {
            val mixerRoute = when {
                route?.kind == AudioRouteKind.USB_DAC -> MixerRoute.USB
                input == null -> MixerRoute.UNSUPPORTED
                else -> MixerRoute.PCM
            }
            return AndroidAudioPlan(null, mixerRoute) { publish(null) }
        }
        val key = OutputKey(kind, if (kind == OutputKind.BLUETOOTH) route.name else "")
        val explicit = settings.configs.value[key]
        val config = explicit ?: OutputConfig.defaultFor(kind)
        val probe = InternalProbe(
            kind = kind,
            deviceName = route.name,
            deviceRatesHz = route.sampleRatesHz.toSet(),
            mixerRateHz = mixerRate(),
            // Las salidas internas predeterminadas conservan PCM disponible para el mezclador en caliente.
            directForSource = explicit?.mode == RequestedMode.DIRECT_AUTO && kind != OutputKind.BLUETOOTH && directSupported(input),
        )
        val routed = InternalOutputs.route(probe, input, config, effectsActive, input.channels <= MAX_DSP_CHANNELS && NativeDspChain.isAvailable)
        // DSD convertido a PCM (DoP por Android): la ruta lo muestra como fuente DSD con su conversión.
        val dsd = format.dopMarker() != null
        val decided = if (dsd) routed.copy(decision = routed.decision.copy(dsd = DsdMode.PCM)) else routed
        val reportSource = if (dsd) input.copy(encoding = SampleEncoding.DOP) else input
        val mixerRoute = when {
            dsd -> MixerRoute.DSD
            !decided.decision.mode.allowsMixer -> MixerRoute.DIRECT
            else -> MixerRoute.PCM
        }
        val report = InternalOutputs.report(decided, codec, reportSource, effectsActive)
        val result = InternalPlanResult(decided.decision, report)
        if (!decided.dsp) return AndroidAudioPlan(null, mixerRoute) { publish(result) }
        val out = decided.decision.outputFormat
        val dsp = DspChainConfig(
            input = input,
            output = PcmFormat(out.sampleRateHz, input.channels, SampleEncoding.FLOAT32),
            preGainDb = decided.gain.digitalGainDb,
            limiterEnabled = decided.gain.limiter,
            ceilingDbtp = config.preamp.normalized().limiterCeilingDbtp,
            dither = DitherMode.OFF,
            srcQuality = config.srcQuality,
        )
        return AndroidAudioPlan(HqPlan(dsp, out.sampleRateHz), mixerRoute) { publish(result) }
    }

    private fun mixerRate(): Int? = audio?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()

    /**
     * Salida directa para el formato que Media3 entregará (16 bits, o float para más de 16). API 33+:
     * `getDirectPlaybackSupport` con el bit de reproducción directa (no offload: Ondara no usa offload); 29–32:
     * `AudioTrack.isDirectPlaybackSupported`; antes no hay forma pública de saberlo.
     */
    private fun directSupported(input: PcmFormat): Boolean {
        val encoding = if (input.validBits > 16 || input.encoding == SampleEncoding.FLOAT32) {
            AudioFormat.ENCODING_PCM_FLOAT
        } else {
            AudioFormat.ENCODING_PCM_16BIT
        }
        val mask = if (input.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        if (input.channels > 2) return false
        val format = AudioFormat.Builder().setEncoding(encoding).setSampleRate(input.sampleRateHz).setChannelMask(mask).build()
        val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
        return runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> Api33.direct(format, attributes)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> Api29.direct(format, attributes)
                else -> false
            }
        }.getOrDefault(false)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private object Api33 {
        fun direct(format: AudioFormat, attributes: AudioAttributes): Boolean =
            (AudioManager.getDirectPlaybackSupport(format, attributes) and AudioManager.DIRECT_PLAYBACK_BITSTREAM_SUPPORTED) != 0
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private object Api29 {
        @Suppress("DEPRECATION")
        fun direct(format: AudioFormat, attributes: AudioAttributes): Boolean = AudioTrack.isDirectPlaybackSupported(format, attributes)
    }

    companion object {
        /** PCM de Media3 → formato de entrada de la cadena; `null` si la cadena no lo admite. O(1). */
        fun inputFormat(format: Format, sourceBits: Int?): PcmFormat? {
            if (format.channelCount !in 1..MAX_CHANNELS || format.sampleRate <= 0) return null
            val encoding = when (format.pcmEncoding) {
                C.ENCODING_PCM_16BIT -> SampleEncoding.INT16
                C.ENCODING_PCM_24BIT -> SampleEncoding.INT24_PACKED
                C.ENCODING_PCM_32BIT -> SampleEncoding.INT32
                C.ENCODING_PCM_FLOAT -> SampleEncoding.FLOAT32
                else -> return null
            }
            val bits = when (encoding) {
                SampleEncoding.INT16 -> 16
                SampleEncoding.INT24_PACKED -> 24
                else -> sourceBits ?: 32
            }
            return PcmFormat(format.sampleRate, format.channelCount, encoding, bits)
        }

        private fun AudioRouteKind.toOutputKind(): OutputKind? = when (this) {
            AudioRouteKind.SPEAKER -> OutputKind.SPEAKER
            AudioRouteKind.WIRED -> OutputKind.WIRED
            AudioRouteKind.BLUETOOTH -> OutputKind.BLUETOOTH
            AudioRouteKind.USB_DAC, AudioRouteKind.OTHER -> null
        }

        private const val MAX_DSP_CHANNELS = 8
        private const val MAX_CHANNELS = 12
    }
}
