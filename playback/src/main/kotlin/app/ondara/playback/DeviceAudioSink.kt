package app.ondara.playback

import android.media.AudioDeviceInfo
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioSink
import java.nio.ByteBuffer

/**
 * Media3 fija la ruta float al construir el sink. Conserva los ajustes de sesión en las dos rutas y elige al
 * configurar cada pista: la de alta resolución **solo** para PCM de más de 16 bits (FLAC/ALAC/WAV de 24 bits,
 * float) sin EQ ni saltar silencios; todo lo demás (YouTube, MP3, AAC, Opus a 16 bits) va por la ruta procesada,
 * idéntica a la de v5. O(1).
 */
@UnstableApi
internal class DeviceAudioSink(
    private val highResolution: AudioSink, private val processed: AudioSink, private val needsProcessing: () -> Boolean,
) : AudioSink {
    private var active = processed

    private fun sinkFor(format: Format): AudioSink =
        if (!needsProcessing() && format.pcmEncoding in HIGH_RESOLUTION) highResolution else processed
    private var playing = false

    private inline fun both(set: AudioSink.() -> Unit) { highResolution.set(); processed.set() }

    override fun configure(config: AudioSink.AudioSinkConfig) {
        val next = sinkFor(config.format)
        if (next !== active) {
            active.pause()
            active.flush()
            active = next
        }
        active.configure(config)
        if (playing) active.play()
    }

    override fun configure(format: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val config = AudioSink.AudioSinkConfig.Builder(format).setPreferredBufferSizeOverride(specifiedBufferSize)
        if (outputChannels != null) config.setOutputChannelMapping(com.google.common.primitives.ImmutableIntArray.copyOf(outputChannels))
        configure(config.build())
    }

    override fun supportsFormat(format: Format) = sinkFor(format).supportsFormat(format)
    override fun getFormatSupport(format: Format) = sinkFor(format).getFormatSupport(format)
    override fun getFormatOffloadSupport(format: Format) = processed.getFormatOffloadSupport(format)
    override fun getAudioCapabilities() = active.audioCapabilities
    override fun getCurrentPositionUs(sourceEnded: Boolean) = active.getCurrentPositionUs(sourceEnded)
    override fun handleDiscontinuity() = active.handleDiscontinuity()
    override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, count: Int) =
        active.handleBuffer(buffer, presentationTimeUs, count)
    override fun playToEndOfStream() = active.playToEndOfStream()
    override fun isEnded() = active.isEnded
    override fun hasPendingData() = active.hasPendingData()
    override fun play() { playing = true; active.play() }
    override fun pause() { playing = false; active.pause() }
    override fun flush() = active.flush()
    override fun reset() = both { reset() }
    override fun release() = both { release() }
    override fun setListener(listener: AudioSink.Listener) = both { setListener(listener) }
    override fun setPlayerId(playerId: PlayerId?) = both { setPlayerId(playerId) }
    override fun setClock(clock: Clock) = both { setClock(clock) }
    override fun setPlaybackParameters(parameters: PlaybackParameters) = both { playbackParameters = parameters }
    override fun getPlaybackParameters() = active.playbackParameters
    override fun setSkipSilenceEnabled(enabled: Boolean) = both { skipSilenceEnabled = enabled }
    override fun getSkipSilenceEnabled() = active.skipSilenceEnabled
    override fun setAudioAttributes(attributes: AudioAttributes) = both { setAudioAttributes(attributes) }
    override fun getAudioAttributes() = active.audioAttributes
    override fun setAudioSessionId(id: Int) = both { setAudioSessionId(id) }
    override fun setAuxEffectInfo(info: AuxEffectInfo) = both { setAuxEffectInfo(info) }
    override fun setPreferredDevice(device: AudioDeviceInfo?) = both { setPreferredDevice(device) }
    override fun setVirtualDeviceId(id: Int) = both { setVirtualDeviceId(id) }
    override fun setOutputStreamOffsetUs(offset: Long) = both { setOutputStreamOffsetUs(offset) }
    override fun getAudioTrackBufferSizeUs() = active.audioTrackBufferSizeUs
    override fun enableTunnelingV21() = both { enableTunnelingV21() }
    override fun disableTunneling() = both { disableTunneling() }
    override fun setOffloadMode(mode: Int) = both { setOffloadMode(mode) }
    override fun setOffloadDelayPadding(delay: Int, padding: Int) = both { setOffloadDelayPadding(delay, padding) }
    override fun setVolume(volume: Float) = both { setVolume(volume) }
}

/** PCM de alta resolución: lo único que justifica la ruta float sin procesadores. */
private val HIGH_RESOLUTION = setOf(
    androidx.media3.common.C.ENCODING_PCM_24BIT, androidx.media3.common.C.ENCODING_PCM_32BIT, androidx.media3.common.C.ENCODING_PCM_FLOAT,
)
