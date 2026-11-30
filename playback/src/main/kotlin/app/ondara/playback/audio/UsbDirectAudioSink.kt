package app.ondara.playback.audio

import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.engine.BitPerfectVerification
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.min

private const val MIN_INTEGER_BITS = 16

private const val MAX_CONVERSION_FRAMES = 1024
private const val STALL_NS = 750_000_000L
private const val STATS_INTERVAL_NS = 500_000_000L

/** Como `DefaultAudioSink`: una marca de tiempo dentro de esta tolerancia no es una discontinuidad real. */
private const val DISCONTINUITY_TOLERANCE_US = 200_000L

/** Sink PCM para un solo DAC. Se usa desde el hilo de reproducción de Media3. */
@UnstableApi
internal class UsbDirectAudioSink(
    private val supports: (Format, Int) -> Boolean,
    private val open: (Format, Int) -> UsbDirectOpenResult,
    private val publish: (UsbDirectSession?, UsbDirectState) -> Unit,
    private val connected: () -> Boolean,
    private val nowNs: () -> Long = System::nanoTime,
    /** Base de la «Ruta de la señal» al abrir el DAC; `null` al soltarlo. */
    private val route: (UsbRouteInfo?) -> Unit = {},
) : AudioSink {
    private var session: UsbDirectSession? = null
    private var format: Format? = null
    private var encoding: UsbPcm? = null
    private var sourceBits: Int? = null
    private var listener: AudioSink.Listener? = null
    private var attributes = AudioAttributes.DEFAULT
    private var playing = false
    private var ended = false
    private var draining = false
    private var discontinuity = false
    private var anchorUs = AudioSink.CURRENT_POSITION_NOT_SET
    private var anchorFrames = 0L
    private var writtenFrames = 0L
    private var playedFrames = 0L
    private var lastProgressNs = 0L
    private var nextStatsNs = 0L
    private var converted = ByteBuffer.allocateDirect(0)
    private var conversionInput: ByteBuffer? = null
    private var conversionOffset = 0

    /** Todo el float de la pista actual cupo exacto en la resolución del DAC (sin dither): cuenta como bit a bit. */
    private var floatExact = true
    private var verifier: BitPerfectVerifier? = null
    private var flacCheck: FlacMd5Check? = null
    private var trim: GaplessTrim? = null
    var failure: String? = null
        private set

    /**
     * Abre el DAC para la pista. [trimStart]: descartar el `encoderDelay` (solo tras configurar, no al reanudar tras
     * un seek, como Media3).
     */
    fun start(
        config: AudioSink.AudioSinkConfig, decodedSourceBits: Int?, flac: FlacReference? = null, trimStart: Boolean = true,
        codec: String? = null,
    ): Boolean {
        configure(config)
        sourceBits = decodedSourceBits
        val pcm = encoding ?: return fail("Codificación PCM no admitida por el controlador propio")
        val bits = bitsRequired(pcm, decodedSourceBits)
        validate(config, pcm, decodedSourceBits)?.let { return fail(it) }
        publish(null, UsbDirectState(claimed = true))
        val result = usbCall { open(config.format, bits) } ?: UsbDirectOpenResult.Failure.START
        val opened = when (result) {
            is UsbDirectOpenResult.Started -> result.session
            is UsbDirectOpenResult.Failure -> return fail(result.message)
        }
        session = opened
        verifier = if (opened.hashesOutput) BitPerfectVerifier(pcm, bits, config.format.channelCount, config.format.sampleRate) else null
        val source = config.format
        trim = if (source.encoderDelay > 0 || source.encoderPadding > 0) {
            GaplessTrim(source.channelCount * pcm.bytes, if (trimStart) source.encoderDelay else 0, source.encoderPadding)
        } else {
            null
        }
        flacCheck = flac?.takeIf { it.channels == config.format.channelCount && it.bitsPerSample <= pcm.bits }?.let { FlacMd5Check(pcm, it) }
        if (!playing && usbCall(opened.stream::pause) == null) return fail("No se pudo pausar el flujo USB")
        publish(opened, UsbDirectState(claimed = true))
        route(UsbRouteInfo.of(codec, source.sampleRate, source.channelCount, pcm, decodedSourceBits, opened))
        return true
    }

    /**
     * La pista siguiente llega al DAC con el mismo formato (frecuencia, canales, codificación y bits): puede seguir la
     * misma sesión sin vaciar ni cerrar el flujo, como hace Media3 al reutilizar el `AudioTrack`. O(1).
     */
    fun canContinue(config: AudioSink.AudioSinkConfig, decodedSourceBits: Int?): Boolean {
        val current = format ?: return false
        val pcm = encoding ?: return false
        val next = config.format
        return session != null && failure == null && !draining && UsbPcm.from(next) == pcm &&
            next.sampleRate == current.sampleRate && next.channelCount == current.channelCount &&
            bitsRequired(pcm, decodedSourceBits) == bitsRequired(pcm, sourceBits) && validate(config, pcm, decodedSourceBits) == null
    }

    /**
     * Gapless real: cambia a la pista siguiente sin tocar el flujo USB. El relleno retenido de la pista anterior se
     * descarta (como Media3 al reconfigurar) y empieza el recorte y la comprobación MD5 de la nueva. La verificación
     * por hash sigue: cubre el flujo continuo. Requiere [canContinue]. O(1).
     */
    fun continueWith(config: AudioSink.AudioSinkConfig, decodedSourceBits: Int?, flac: FlacReference? = null, codec: String? = null) {
        val active = checkNotNull(session)
        val pcm = checkNotNull(encoding)
        val source = config.format
        trim?.discardTail()
        format = source
        sourceBits = decodedSourceBits
        floatExact = true
        trim = if (source.encoderDelay > 0 || source.encoderPadding > 0) {
            GaplessTrim(source.channelCount * pcm.bytes, source.encoderDelay, source.encoderPadding)
        } else {
            null
        }
        flacCheck = flac?.takeIf { it.channels == source.channelCount && it.bitsPerSample <= pcm.bits }?.let { FlacMd5Check(pcm, it) }
        route(UsbRouteInfo.of(codec, source.sampleRate, source.channelCount, pcm, decodedSourceBits, active))
    }

    private fun validate(config: AudioSink.AudioSinkConfig, pcm: UsbPcm, decodedBits: Int?): String? = when {
        pcm != UsbPcm.FLOAT && decodedBits != null && decodedBits > pcm.bits -> "El decodificador redujo la resolución PCM de la pista"
        !canUse(config) -> "La pista requiere reordenar los canales"
        else -> null
    }

    private fun canUse(config: AudioSink.AudioSinkConfig): Boolean {
        val mapping = config.outputChannelMapping
        val channels = config.format.channelCount
        // Deja a Media3 las pistas que exigen reordenar canales (multicanal de algunos decodificadores). El recorte
        // gapless lo hace este sink ([GaplessTrim]).
        return mapping == null || (mapping.length() == channels && (0 until mapping.length()).all { mapping[it] == it })
    }

    override fun configure(config: AudioSink.AudioSinkConfig) {
        flush()
        format = config.format
        encoding = UsbPcm.from(config.format)
        floatExact = true
    }

    override fun supportsFormat(format: Format): Boolean = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        val pcm = UsbPcm.from(format) ?: return AudioSink.SINK_FORMAT_UNSUPPORTED
        if (!supports(format, pcm.bits)) return AudioSink.SINK_FORMAT_UNSUPPORTED
        return if (pcm == UsbPcm.FLOAT) AudioSink.SINK_FORMAT_SUPPORTED_WITH_TRANSCODING else AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
    }

    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, count: Int): Boolean {
        poll()
        val active = session ?: return false
        val pcm = checkNotNull(encoding)
        val channels = checkNotNull(format).channelCount
        if (!preparePosition(presentationTimeUs)) return false
        if (!buffer.hasRemaining()) return true
        val trimmer = trim ?: return writeBuffer(buffer, active, pcm, channels)
        return trimmer.process(buffer) { writeBuffer(it, active, pcm, channels) }
    }

    private fun preparePosition(presentationTimeUs: Long): Boolean {
        if (anchorUs != AudioSink.CURRENT_POSITION_NOT_SET && !discontinuity) return true
        val rate = format?.sampleRate
        if (anchorUs != AudioSink.CURRENT_POSITION_NOT_SET && rate != null) {
            // Cambio de pista o salto pequeño: si la marca encaja con lo escrito, se sigue sin vaciar (gapless).
            val expectedUs = anchorUs + (writtenFrames - anchorFrames) * C.MICROS_PER_SECOND / rate
            if (abs(presentationTimeUs - expectedUs) <= DISCONTINUITY_TOLERANCE_US) {
                discontinuity = false
                return true
            }
        }
        if (writtenFrames > playedFrames) return false
        anchorUs = presentationTimeUs
        anchorFrames = writtenFrames
        if (discontinuity) listener?.onPositionDiscontinuity()
        discontinuity = false
        return true
    }

    private fun writeBuffer(buffer: ByteBuffer, active: UsbDirectSession, pcm: UsbPcm, channels: Int): Boolean {
        val frameBytes = channels * pcm.bytes
        if (buffer.remaining() % frameBytes != 0) return fail("El decodificador entregó un fotograma PCM incompleto")
        val offset = buffer.position()
        val target = prepare(buffer, active, pcm, channels, frameBytes) ?: return false
        val targetFrameBytes = active.alt.subslotBytes * channels
        val bytes = usbCall { active.stream.write(target) } ?: return fail("Se interrumpió el envío isócrono")
        val frames = bytes / targetFrameBytes
        val accepted = buffer.duplicate().apply { position(offset) }
        flacCheck?.onAccepted(accepted, frames)
        verifier?.let { v ->
            v.onAccepted(accepted, frames)
            usbCall { v.maybeRequest(active.stream) }
        }
        buffer.position(offset + frames * frameBytes)
        conversionOffset = buffer.position()
        if (!target.hasRemaining()) conversionInput = null
        if (writtenFrames == playedFrames) lastProgressNs = nowNs()
        writtenFrames += frames
        return !buffer.hasRemaining()
    }

    /** Convierte a un área directa acotada. La entrada avanza solo lo que confirmó el motor. O(n) por bloque. */
    private fun prepare(buffer: ByteBuffer, active: UsbDirectSession, pcm: UsbPcm, channels: Int, frameBytes: Int): ByteBuffer? {
        if (conversionInput === buffer && conversionOffset == buffer.position()) return converted
        val targetBytes = active.alt.subslotBytes
        val paddingBits = (pcm.bits - active.alt.bitResolution).coerceAtLeast(0)
        val frames = min(buffer.remaining() / frameBytes, MAX_CONVERSION_FRAMES)
        val samples = frames * channels
        if (buffer.isDirect && pcm != UsbPcm.FLOAT && pcm.bytes == targetBytes && paddingBits == 0) return buffer
        val input = buffer.duplicate()
        if (pcm != UsbPcm.FLOAT && paddingBits > 0 && !hasZeroPadding(input, samples, pcm.bytes, paddingBits)) {
            fail("El PCM contiene datos fuera de la resolución declarada por el decodificador")
            return null
        }
        if (samples * targetBytes > converted.capacity()) converted = ByteBuffer.allocateDirect(MAX_CONVERSION_FRAMES * channels * targetBytes)
        converted.clear()
        if (!repackUsbPcm(input, converted, pcm, samples, targetBytes, active.alt.bitResolution)) floatExact = false
        converted.flip()
        conversionInput = buffer
        return converted
    }

    /** O(1). Se mide PCM confirmado en el bus, incluida la parte ya fuera del anillo pero aún en vuelo. */
    private fun poll() {
        val active = session ?: return
        val progress = usbCall { active.stream.playedFrames().takeUnless { active.stream.isFailed() } }
        if (progress == null || !connected()) {
            fail("Se interrumpió la conexión con el DAC")
            return
        }
        val now = nowNs()
        val firstPcm = playedFrames == 0L && progress > 0L
        val advanced = progress > playedFrames
        if (advanced) {
            if (playedFrames == 0L) listener?.onPositionAdvancing(System.currentTimeMillis())
            playedFrames = progress
            lastProgressNs = now
        }
        verifier?.takeIf { it.hasPending }?.let { v -> usbCall(active.stream::stats)?.let { v.check(progress, it) } }
        if (playing && writtenFrames > playedFrames && now - lastProgressNs > STALL_NS) {
            fail("El DAC dejó de recibir audio")
        } else if (draining && writtenFrames <= playedFrames) {
            ended = true
            close()
        } else if (now >= nextStatsNs || firstPcm) {
            publishProgress(active)
            nextStatsNs = now + STATS_INTERVAL_NS
        }
    }

    private fun publishProgress(active: UsbDirectSession) {
        val stats = usbCall(active.stream::stats) ?: return
        val audible = playing && playedFrames > 0L
        val pcm = checkNotNull(encoding)
        val bits = sourceBits
        val exact = bits != null && if (pcm == UsbPcm.FLOAT) floatExact && bits <= active.alt.bitResolution else bits <= pcm.bits
        // Un hash distinto anula el bit-perfect deducido del formato: manda la medida.
        val verification = verifier?.state?.takeIf { exact } ?: BitPerfectVerification.NOT_CHECKED
        publish(
            active,
            UsbDirectState(
                claimed = true,
                sampleRateHz = format?.sampleRate?.takeIf { audible },
                bitDepth = active.alt.bitResolution.takeIf { audible },
                bitPerfect = audible && exact && verification != BitPerfectVerification.MISMATCH,
                underruns = stats.underruns,
                errors = stats.urbErrors,
                bufferFill = if (stats.capacityBytes > 0) stats.bufferedBytes.toFloat() / stats.capacityBytes else 0f,
                clockDriftPpm = stats.clockDriftPpm.takeIf { stats.feedbackRate16 != 0L },
                audioThreadLoad = stats.audioThreadLoad.toFloat(),
                verification = verification,
                verifiedFrames = verifier?.verifiedFrames ?: 0,
                flacMd5 = flacCheck?.state ?: BitPerfectVerification.NOT_CHECKED,
            ),
        )
    }

    private fun fail(message: String): Boolean {
        val stats = session?.stream?.let { usbCall(it::stats) }
        failure = message
        close(UsbDirectState(failure = message, underruns = stats?.underruns ?: 0, errors = stats?.urbErrors ?: 0))
        return false
    }

    private fun close(state: UsbDirectState = UsbDirectState()) {
        if (session != null) route(null)
        session?.let { usbCall(it::close) }
        session = null
        verifier = null
        flacCheck = null
        conversionInput = null
        publish(null, state)
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        poll()
        val rate = format?.sampleRate ?: return AudioSink.CURRENT_POSITION_NOT_SET
        return if (anchorUs == AudioSink.CURRENT_POSITION_NOT_SET) anchorUs
        else anchorUs + (playedFrames - anchorFrames) * C.MICROS_PER_SECOND / rate
    }

    override fun hasPendingData(): Boolean {
        poll()
        return session != null && playedFrames < writtenFrames
    }

    override fun playToEndOfStream() {
        // Lo retenido al final de la pista es el relleno del codificador.
        trim?.discardTail()
        if (!draining) session?.let { active -> verifier?.let { v -> usbCall { v.requestFinal(active.stream) } } }
        draining = true
        poll()
    }

    override fun isEnded(): Boolean = ended || session == null
    override fun handleDiscontinuity() { discontinuity = true }

    override fun play() {
        playing = true
        lastProgressNs = nowNs()
        nextStatsNs = 0L
        session?.let { if (usbCall(it.stream::resume) == null) fail("No se pudo reanudar el flujo USB") }
    }

    override fun pause() {
        playing = false
        nextStatsNs = 0L
        session?.let { if (usbCall(it.stream::pause) == null) fail("No se pudo pausar el flujo USB") }
        poll()
    }

    override fun flush() {
        if (session != null) close()
        trim = null
        failure = null
        ended = false
        draining = false
        discontinuity = false
        anchorUs = AudioSink.CURRENT_POSITION_NOT_SET
        anchorFrames = 0
        writtenFrames = 0
        playedFrames = 0
        nextStatsNs = 0
    }

    override fun reset() {
        flush()
        format = null
        encoding = null
        converted = ByteBuffer.allocateDirect(0)
    }

    override fun release() = reset()
    override fun setListener(listener: AudioSink.Listener) { this.listener = listener }
    override fun setPlaybackParameters(parameters: PlaybackParameters) = Unit
    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
    override fun setSkipSilenceEnabled(enabled: Boolean) = Unit
    override fun getSkipSilenceEnabled() = false
    override fun setAudioAttributes(attributes: AudioAttributes) { this.attributes = attributes }
    override fun getAudioAttributes() = attributes
    override fun setAudioSessionId(id: Int) = Unit
    override fun setAuxEffectInfo(info: AuxEffectInfo) = Unit
    override fun getAudioTrackBufferSizeUs(): Long = C.TIME_UNSET
    override fun enableTunnelingV21() = Unit
    override fun disableTunneling() = Unit
    override fun setVolume(volume: Float) = Unit
}

private fun bitsRequired(pcm: UsbPcm, sourceBits: Int?): Int =
    if (pcm != UsbPcm.FLOAT && sourceBits != null) sourceBits.coerceIn(MIN_INTEGER_BITS, pcm.bits) else pcm.bits

/** Comprueba que la parte que descarta el DAC contiene solo ceros. O(n) en muestras. */
private fun hasZeroPadding(input: ByteBuffer, samples: Int, bytes: Int, bits: Int): Boolean {
    val fullBytes = bits / Byte.SIZE_BITS
    val partialMask = (1 shl (bits % Byte.SIZE_BITS)) - 1
    return (0 until samples).all { sample ->
        val offset = input.position() + sample * bytes
        (0 until fullBytes).all { input.get(offset + it).toInt() == 0 } &&
            input.get(offset + fullBytes).toInt() and partialMask == 0
    }
}

private inline fun <T> usbCall(block: () -> T): T? = try {
    block()
} catch (_: RuntimeException) {
    null
} catch (_: LinkageError) {
    null
}
