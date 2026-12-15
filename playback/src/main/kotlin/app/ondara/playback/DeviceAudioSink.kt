package app.ondara.playback

import android.media.AudioDeviceInfo
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioSink
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.dsp.DspChainConfig
import app.ondara.playback.audio.ChainedPort
import app.ondara.playback.audio.CleanDspStage
import app.ondara.playback.audio.DopMarker
import app.ondara.playback.audio.DsdPort
import app.ondara.playback.audio.dopMarker
import app.ondara.playback.audio.DspPort
import app.ondara.playback.audio.FlacReference
import app.ondara.playback.audio.AndroidAudioPlan
import app.ondara.playback.audio.HqPlan
import app.ondara.playback.audio.UsbDirectAudioSink
import app.ondara.playback.audio.UsbPcm
import java.nio.ByteBuffer

/**
 * Media3 fija la ruta float al construir el sink. Conserva los ajustes de sesión en las dos rutas y elige al
 * configurar cada pista: la de alta resolución **solo** para PCM de más de 16 bits (FLAC/ALAC/WAV de 24 bits,
 * float) sin EQ ni saltar silencios; todo lo demás (YouTube, MP3, AAC, Opus a 16 bits) va por la ruta procesada,
 * idéntica a la de v5. O(1).
 *
 * v7: en altavoz, cable y Bluetooth, [internal] decide la ruta de cada pista; si la cadena de Ondara tiene trabajo
 * (SRC hacia el mezclador o el enlace, ganancia), una [CleanDspStage] va delante del sink float de alta resolución.
 */
@UnstableApi
internal class DeviceAudioSink(
    private val highResolution: AudioSink,
    private val processed: AudioSink,
    private val direct: UsbDirectAudioSink? = null,
    private val directRequested: () -> Boolean = { false },
    private val internal: ((Format, Int?, String?, Boolean) -> AndroidAudioPlan)? = null,
    private val dspChain: (DspChainConfig) -> DspPort? = DspPort::native,
    private val dsdConverter: (channels: Int, dsdRate: Int) -> DspPort? = DsdPort::create,
    private val mix: SinkMix? = null,
    private val soundMixer: SoundMixerStage? = null,
    private val cleanMixerRoute: () -> MixerRoute? = { null },
    private val needsProcessing: () -> Boolean,
) : AudioSink {
    /** Etapa HQ activa delante de [highResolution] (ruta PROCESSED de una salida interna), o `null`. */
    private var stage: CleanDspStage? = null
    private var hqPlan: HqPlan? = null
    private val writeActive: (ByteBuffer, Long) -> Boolean = { out, timeUs -> active.handleBuffer(out, timeUs, 1) }

    private var active = processed
    private var configuration: Configuration? = null
    private var pending: Configuration? = null
    private var bufferInFlight: ByteBuffer? = null
    private var mixedBuffer: ByteBuffer? = null
    private var mixerActive = false
    private var mixerPending = false
    private var mixerRoute = MixerRoute.WAITING
    private var pendingReport: (() -> Boolean)? = null
    private var offload = false
    private var tunneling = false
    private var initialPosition = 0
    private var androidPresentationTimeUs = C.TIME_UNSET
    private var listener: AudioSink.Listener? = null
    internal val waitingForMixer: Boolean get() = mixerPending
    internal fun setMixerWakeupListener(listener: Renderer.WakeupListener) {
        soundMixer?.wakeupListener = listener
    }
    var decodedSourceBits: Int? = null

    /** STREAMINFO de la pista FLAC que acaba de configurar el decodificador (para comprobar su MD5). */
    var decodedFlac: FlacReference? = null

    /** Códec de la pista para la «Ruta de la señal» («FLAC», «MP3»…). */
    var decodedCodec: String? = null

    /** [resumed]: se reabre tras un `flush` (seek), no tras configurar una pista: sin recorte del retardo inicial. */
    private data class Configuration(
        val sink: AudioSink.AudioSinkConfig, val sourceBits: Int?, val flac: FlacReference? = null, val resumed: Boolean = false,
        val codec: String? = null,
        val androidPlan: AndroidAudioPlan? = null,
    )

    private fun sinkFor(format: Format): AudioSink =
        if (!needsProcessing() && format.pcmEncoding in HIGH_RESOLUTION) highResolution else processed
    private var playing = false
    private var endOfStream = false

    /** Las dos rutas reciben la misma configuración; sin tipo función con receptor (lint no ve ahí el opt-in). */
    private val sinks = listOf(highResolution, processed)

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val androidPlan = if (!directRequested() && config.format.dopMarker() == null) {
            internal?.invoke(config.format, decodedSourceBits, decodedCodec, needsProcessing())
        } else null
        val next = Configuration(config, decodedSourceBits, decodedFlac, codec = decodedCodec, androidPlan = androidPlan)
        decodedSourceBits = null
        decodedFlac = null
        decodedCodec = null
        if (bufferInFlight == null && continueAndroid(next)) return
        val changingAndroidSink = configuration != null && androidSinkFor(next) !== active
        val canSelectNow = bufferInFlight == null && stage == null
        if (!canSelectNow || active === direct || directRequested() || changingAndroidSink) {
            pending = next
        } else {
            select(next)
        }
    }

    /** La identidad de la pista no modifica el formato PCM continuo. O(1). */
    private fun continueAndroid(next: Configuration): Boolean {
        val old = configuration?.sink ?: return false
        val format = next.sink.format
        if (endOfStream || active === direct || directRequested() || pending != null) return false
        if (!sameAndroidPcm(old, next.sink)) return false
        val plan = next.androidPlan
        val continuing = if (stage != null) {
            stage?.canContinue == true && hqPlan == plan?.hq
        } else {
            plan?.hq == null && active === sinkFor(format) && canOverlap(old.format) && canOverlap(format)
        }
        if (!continuing) return false
        stage?.continueWith(format.encoderDelay, format.encoderPadding)
        configuration = next
        configureMixer(format, mixerRouteFor(format, plan))
        publishAndroidPlan(plan)
        return true
    }

    @Suppress("DEPRECATION")
    private fun sameAndroidPcm(old: AudioSink.AudioSinkConfig, next: AudioSink.AudioSinkConfig): Boolean {
        val oldFormat = old.format
        val format = next.format
        if (!oldFormat.samePcmLayout(format) || oldFormat.dopMarker() != null || format.dopMarker() != null) return false
        return oldFormat.channelMask == format.channelMask && old.outputChannelMapping == next.outputChannelMapping &&
            old.preferredBufferSizeOverride == next.preferredBufferSizeOverride
    }

    private fun select(next: Configuration) {
        val previous = active
        endOfStream = false
        configuration = next
        if (direct != null && directRequested()) {
            previous.flush()
            if (playing) direct.play() else direct.pause()
            if (direct.start(next.sink, next.sourceBits, next.flac, trimStart = !next.resumed, codec = next.codec)) {
                active = direct
                pendingReport = null
                configureMixer(next.sink.format, MixerRoute.USB)
                return
            }
        }
        configureAndroid(next)
    }

    private fun configureAndroid(next: Configuration) {
        direct?.releaseDevice()
        closeStage()
        next.sink.format.dopMarker()?.let { return configureDsd(next, it) }
        val format = next.sink.format
        val routePlan = next.androidPlan ?: internal?.invoke(format, next.sourceBits, next.codec, needsProcessing())
        configureMixer(format, mixerRouteFor(format, routePlan))
        publishAndroidPlan(routePlan)
        val plan = routePlan?.hq
        val chain = plan?.let { dspChain(it.dsp) }
        val target = if (plan != null) highResolution else sinkFor(format)
        if (target !== active) {
            active.pause()
            active.flush()
            active = target
        }
        if (plan != null && chain != null) {
            hqPlan = plan
            stage = CleanDspStage(
                chain, plan.dsp.input.frameBytes, plan.dsp.output.frameBytes, format.sampleRate, plan.outputRateHz,
                encoderDelay = if (next.resumed) 0 else format.encoderDelay, encoderPadding = format.encoderPadding,
            )
            active.configure(AudioSink.AudioSinkConfig.Builder(floatFormat(format.channelCount, plan.outputRateHz)).build())
        } else {
            active.configure(next.sink)
        }
        if (playing) active.play()
    }

    private fun androidSinkFor(next: Configuration): AudioSink =
        if (next.androidPlan?.hq != null || next.sink.format.dopMarker() != null) highResolution else sinkFor(next.sink.format)

    private fun mixerRouteFor(format: Format, plan: AndroidAudioPlan?): MixerRoute = when {
        tunneling -> MixerRoute.TUNNELING
        offload && format.sampleMimeType != MimeTypes.AUDIO_RAW -> MixerRoute.OFFLOAD
        else -> cleanMixerRoute() ?: plan?.mixerRoute ?: MixerRoute.PCM
    }

    private fun publishAndroidPlan(plan: AndroidAudioPlan?) {
        pendingReport = plan?.publish
        retryReport()
    }

    /** Una salida preparada para el fundido publica sus datos al tomar la sesión. */
    private fun retryReport() {
        if (pendingReport?.invoke() == true) pendingReport = null
    }

    private fun configureMixer(format: Format, route: MixerRoute) {
        val mixer = soundMixer ?: return
        mixerActive = mixer.configure(format, allowed = route == MixerRoute.PCM)
        mixerRoute = if (route == MixerRoute.PCM && !mixerActive) MixerRoute.UNSUPPORTED else route
        mixer.publishRoute(mixerRoute)
    }

    /**
     * DoP por Android: **nunca** se entrega como PCM (sonaría a ruido). Se convierte a PCM float a 88,2 kHz y, si la
     * salida lo pide, el SRC de Ondara lo lleva a la frecuencia del mezclador o del enlace en la misma etapa.
     */
    private fun configureDsd(next: Configuration, dop: DopMarker) {
        val format = next.sink.format
        val channels = format.channelCount
        val converter = dsdConverter(channels, dop.dsdRate)
            ?: throw AudioSink.ConfigurationException("Este dispositivo no puede convertir DSD a PCM", format)
        val pcm = floatFormat(channels, DSD_PCM_RATE).buildUpon().setMetadata(format.metadata).build()
        configureMixer(format, MixerRoute.DSD)
        val routePlan = internal?.invoke(pcm, Float.SIZE_BITS, next.codec, false)
        publishAndroidPlan(routePlan)
        val plan = routePlan?.hq
        val src = plan?.let { dspChain(it.dsp) }
        val port = if (src != null) ChainedPort(converter, src, DSD_MID_FRAMES, channels * Float.SIZE_BYTES) else converter
        val outRate = if (src != null) checkNotNull(plan).outputRateHz else DSD_PCM_RATE
        if (active !== highResolution) {
            active.pause()
            active.flush()
            active = highResolution
        }
        stage = CleanDspStage(port, channels * DOP_BYTES, channels * Float.SIZE_BYTES, format.sampleRate, outRate)
        active.configure(AudioSink.AudioSinkConfig.Builder(floatFormat(channels, outRate)).build())
        if (playing) active.play()
    }

    private fun closeStage() {
        stage?.close()
        stage = null
        hqPlan = null
    }

    override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val config = AudioSink.AudioSinkConfig.Builder(format).setPreferredBufferSizeOverride(specifiedBufferSize)
        if (outputChannels != null) config.setOutputChannelMapping(com.google.common.primitives.ImmutableIntArray.copyOf(outputChannels))
        configure(config.build())
    }

    override fun supportsFormat(format: Format) = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
    override fun getFormatSupport(format: Format): Int {
        val android = sinkFor(format).getFormatSupport(format)
        val usb = direct?.takeIf { directRequested() }?.getFormatSupport(format) ?: AudioSink.SINK_FORMAT_UNSUPPORTED
        return maxOf(android, usb)
    }
    override fun getFormatOffloadSupport(format: Format) = processed.getFormatOffloadSupport(format)
    override fun getAudioCapabilities() = active.audioCapabilities
    override fun getCurrentPositionUs(sourceEnded: Boolean) = active.getCurrentPositionUs(sourceEnded)
    override fun handleDiscontinuity() = active.handleDiscontinuity()
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, count: Int): Boolean {
        if (bufferInFlight == null && !applyPending()) return false
        if (bufferInFlight !== buffer) prepareBuffer(buffer, presentationTimeUs)
        if (mixerPending && !takeMixerBuffer(buffer)) return false
        val audio = mixedBuffer ?: buffer
        val hq = stage
        val consumed = when {
            !audio.hasRemaining() && buffer.position() != initialPosition -> true
            hq != null -> hq.handle(audio, androidPresentationTimeUs, writeActive)
            active === direct -> writeDirect(buffer, presentationTimeUs, count)
            else -> active.handleBuffer(audio, androidPresentationTimeUs, count)
        }
        return finishBuffer(consumed)
    }

    private fun writeDirect(buffer: ByteBuffer, presentationTimeUs: Long, count: Int): Boolean {
        val usb = checkNotNull(direct)
        val consumed = usb.failure == null && usb.handleBuffer(buffer, presentationTimeUs, count)
        if (usb.failure == null || consumed) return consumed
        fallBack(buffer, presentationTimeUs)
        return active.handleBuffer(buffer, androidPresentationTimeUs, count)
    }

    private fun applyPending(): Boolean {
        val next = pending ?: return true
        if (continueDirect(next) || continuePendingAndroid(next)) return true
        // La cola del SRC sale antes de entregar el siguiente formato al sink.
        if (stage?.drain(writeActive) == false) return false
        val switchingSink = active === direct || directRequested() || androidSinkFor(next) !== active
        if (configuration != null && switchingSink && active.hasPendingData()) {
            active.playToEndOfStream()
            if (active.hasPendingData()) return false
        }
        pending = null
        configureFromBuffer(next.sink.format) { select(next) }
        return true
    }

    private fun continuePendingAndroid(next: Configuration): Boolean {
        pending = null
        if (continueAndroid(next)) return true
        pending = next
        return false
    }

    private fun prepareBuffer(buffer: ByteBuffer, timestamp: Long) {
        bufferInFlight = buffer
        initialPosition = buffer.position()
        androidPresentationTimeUs = timestamp
        val format = configuration?.sink?.format
        mixedBuffer = null
        mixerPending = false
        if (active === direct || format == null) return
        retryReport()
        soundMixer?.publishRoute(mixerRoute)
        val overlap = if (!directRequested() && canOverlap(format)) mix else null
        mixedBuffer = overlap?.buffer(buffer, timestamp, format)?.takeUnless { it === buffer }
        mixerPending = mixerActive && (mixedBuffer ?: buffer).hasRemaining()
        if (buffer.position() != initialPosition) {
            val frameBytes = checkNotNull(UsbPcm.from(format)).bytes * format.channelCount
            androidPresentationTimeUs += (buffer.position() - initialPosition) / frameBytes * C.MICROS_PER_SECOND / format.sampleRate
        }
        if (overlap?.resumed == true) stage?.reanchor(androidPresentationTimeUs)
    }

    private fun takeMixerBuffer(buffer: ByteBuffer): Boolean {
        val pcm = mixedBuffer ?: buffer
        val output = soundMixer?.buffer(pcm) ?: return false
        if (output !== pcm) mixedBuffer = output
        mixerPending = false
        return true
    }

    private fun canOverlap(format: Format) =
        format.dopMarker() == null && format.encoderDelay == 0 && format.encoderPadding == 0

    /** Pista siguiente con el mismo formato en el DAC: sin vaciar ni reabrir (gapless real). O(1). */
    private fun continueDirect(next: Configuration): Boolean {
        val usb = direct ?: return false
        if (active !== usb || configuration == null || next.resumed || !directRequested()) return false
        if (!usb.canContinue(next.sink, next.sourceBits)) return false
        pending = null
        configuration = next
        usb.continueWith(next.sink, next.sourceBits, next.flac, next.codec)
        return true
    }

    private fun fallBack(buffer: ByteBuffer, presentationTimeUs: Long) {
        val config = checkNotNull(configuration).sink
        val frameBytes = checkNotNull(UsbPcm.from(config.format)).bytes * config.format.channelCount
        val frames = (buffer.position() - initialPosition) / frameBytes
        androidPresentationTimeUs = presentationTimeUs + frames.toLong() * C.MICROS_PER_SECOND / config.format.sampleRate
        configureFromBuffer(config.format) { configureAndroid(checkNotNull(configuration)) }
        listener?.onPositionDiscontinuity()
    }

    private inline fun configureFromBuffer(format: Format, block: () -> Unit) {
        try {
            block()
        } catch (failure: AudioSink.ConfigurationException) {
            throw AudioSink.InitializationException("No se pudo configurar la salida de Android", 0, format, false, failure)
        }
    }

    private fun finishBuffer(consumed: Boolean): Boolean {
        if (consumed) {
            if (mixedBuffer != null) bufferInFlight?.let { it.position(it.limit()) }
            mixedBuffer = null
            if (mixerActive) soundMixer?.consumed()
            bufferInFlight = null
        }
        return consumed
    }

    override fun playToEndOfStream() {
        endOfStream = true
        if (stage?.drain(writeActive) == false) return
        active.playToEndOfStream()
    }

    override fun isEnded() = stage?.hasPending != true && active.isEnded
    override fun hasPendingData() = stage?.hasPending == true || active.hasPendingData()
    override fun play() {
        playing = true
        active.play()
    }

    override fun pause() {
        playing = false
        active.pause()
    }
    internal fun registerMixStream(offsetUs: Long, uid: Any) = mix?.stream(offsetUs, uid)

    override fun flush() {
        mix?.flush()
        soundMixer?.flush()
        endOfStream = false
        mixerPending = false
        mixedBuffer = null
        val reselect = active === direct || pending != null || directRequested()
        active.flush()
        stage?.flush()
        if (reselect) {
            pending = pending ?: configuration?.copy(resumed = true)
            configuration = null
        }
        bufferInFlight = null
    }

    override fun reset() {
        flush()
        sinks.forEach { with(it) { reset() } }
        direct?.reset()
        closeStage()
        configuration = null
        pending = null
        pendingReport = null
        active = processed
        mixerActive = false
        mixerRoute = MixerRoute.WAITING
        soundMixer?.publishRoute(mixerRoute)
    }

    override fun release() {
        soundMixer?.close()
        closeStage()
        sinks.forEach { with(it) { release() } }
        direct?.release()
    }

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
        sinks.forEach { with(it) { setListener(listener) } }
        direct?.setListener(listener)
    }
    override fun setPlayerId(playerId: PlayerId?) = sinks.forEach { with(it) { setPlayerId(playerId) } }
    override fun setClock(clock: Clock) = sinks.forEach { with(it) { setClock(clock) } }
    override fun setPlaybackParameters(parameters: PlaybackParameters) = sinks.forEach { with(it) { playbackParameters = parameters } }
    override fun getPlaybackParameters() = active.playbackParameters
    override fun setSkipSilenceEnabled(enabled: Boolean) = sinks.forEach { with(it) { skipSilenceEnabled = enabled } }
    override fun getSkipSilenceEnabled() = active.skipSilenceEnabled
    override fun setAudioAttributes(attributes: AudioAttributes) {
        sinks.forEach { with(it) { setAudioAttributes(attributes) } }
        direct?.setAudioAttributes(attributes)
    }
    override fun getAudioAttributes() = active.audioAttributes
    override fun setAudioSessionId(id: Int) = sinks.forEach { with(it) { setAudioSessionId(id) } }
    override fun setAuxEffectInfo(info: AuxEffectInfo) = sinks.forEach { with(it) { setAuxEffectInfo(info) } }
    override fun setPreferredDevice(device: AudioDeviceInfo?) = sinks.forEach { with(it) { setPreferredDevice(device) } }
    override fun setVirtualDeviceId(id: Int) = sinks.forEach { with(it) { setVirtualDeviceId(id) } }
    override fun setOutputStreamOffsetUs(offset: Long) {
        mix?.offsetUs = offset
        sinks.forEach { with(it) { setOutputStreamOffsetUs(offset) } }
    }
    override fun getAudioTrackBufferSizeUs() = active.audioTrackBufferSizeUs
    override fun enableTunnelingV21() {
        tunneling = true
        sinks.forEach { with(it) { enableTunnelingV21() } }
    }

    override fun disableTunneling() {
        tunneling = false
        sinks.forEach { with(it) { disableTunneling() } }
    }

    @RequiresApi(29)
    override fun setOffloadMode(mode: Int) {
        offload = mode != AudioSink.OFFLOAD_MODE_DISABLED
        sinks.forEach { with(it) { setOffloadMode(mode) } }
    }

    @RequiresApi(29)
    override fun setOffloadDelayPadding(delay: Int, padding: Int) = sinks.forEach { with(it) { setOffloadDelayPadding(delay, padding) } }
    override fun setVolume(volume: Float) = sinks.forEach { with(it) { setVolume(volume) } }
}

private const val DSD_PCM_RATE = 88_200
private const val DOP_BYTES = 3

/** Tope de fotogramas PCM que produce un bloque DoP de la etapa (1024 fotogramas DoP → ≤ 513 en DSD64). */
private const val DSD_MID_FRAMES = 1_024

/** Lo que entrega la etapa HQ al sink float: Media3 lo pasa tal cual a un `AudioTrack` float. */
@OptIn(UnstableApi::class)
private fun floatFormat(channels: Int, sampleRate: Int): Format = Format.Builder()
    .setSampleMimeType(MimeTypes.AUDIO_RAW)
    .setPcmEncoding(androidx.media3.common.C.ENCODING_PCM_FLOAT)
    .setChannelCount(channels)
    .setSampleRate(sampleRate)
    .build()

/** PCM de alta resolución: lo único que justifica la ruta float sin procesadores. */
private val HIGH_RESOLUTION = setOf(
    androidx.media3.common.C.ENCODING_PCM_24BIT, androidx.media3.common.C.ENCODING_PCM_32BIT, androidx.media3.common.C.ENCODING_PCM_FLOAT,
)
