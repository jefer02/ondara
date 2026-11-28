package app.ondara.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.ondara.core.domain.audio.EffectsConfig
import app.ondara.core.domain.audio.EffectsEngine
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArraySet
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Configuración compartida por los dos ExoPlayer (el principal y el del crossfade). Cada reproductor tiene
 * su propio [OndaraEffectsProcessor] (estado de filtros propio) y todos leen de aquí. O(p) por cambio,
 * con p procesadores vivos (2).
 */
@Singleton
class EffectsHub @Inject constructor() {
    @Volatile var config: EffectsConfig = EffectsConfig()
        private set

    /** El interruptor general en el momento de configurar: decide si el procesador entra en la cadena. */
    val wantsProcessor: Boolean get() = config.enabled

    private val engines = CopyOnWriteArraySet<EffectsEngine>()

    fun update(config: EffectsConfig) {
        this.config = config
        engines.forEach { it.setConfig(config) }
    }

    internal fun register(engine: EffectsEngine) {
        engines += engine
        engine.setConfig(config)
    }
}

/**
 * Procesador de Media3 que aplica la cadena de Ondara ([EffectsEngine]) en **float de 32 bits**.
 *
 * Acepta PCM de 16 bits y float, de 1 a 8 canales; la salida es siempre float (margen para el EQ antes del
 * limitador, sin saturar). La espacialidad solo se aplica en estéreo.
 *
 * **Activo/inactivo**: Media3 solo decide la cadena al configurar un formato. Por eso el procesador se
 * activa si el interruptor general está encendido en ese momento ([EffectsHub.wantsProcessor]); con él
 * encendido, todos los cambios (curva, efectos, A/B, incluso dejarla plana) se aplican al instante con
 * interpolación de 50 ms. Con el interruptor apagado el procesador queda **fuera** de la cadena: ruta
 * bit-exact y offload posible. Al cambiar el interruptor, el controlador vuelve a preparar el reproductor
 * en la misma posición para que el cambio de cadena sea inmediato.
 *
 * Coste O(n · b) por búfer (n muestras, b bandas).
 */
@UnstableApi
class OndaraEffectsProcessor(private val hub: EffectsHub) : BaseAudioProcessor() {
    private val engine = EffectsEngine().also(hub::register)
    private var scratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        if (!hub.wantsProcessor || inputAudioFormat.channelCount !in 1..MAX_CHANNELS) return AudioProcessor.AudioFormat.NOT_SET
        engine.setConfig(hub.config)
        engine.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = inputAudioFormat.channelCount
        val sixteen = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT
        val bytesPerSample = if (sixteen) 2 else 4
        val samples = inputBuffer.remaining() / bytesPerSample
        if (samples == 0) return
        if (scratch.size < samples) scratch = FloatArray(samples)
        val ordered = inputBuffer.order(ByteOrder.nativeOrder())
        if (sixteen) {
            for (i in 0 until samples) scratch[i] = ordered.getShort() / 32_768f
        } else {
            for (i in 0 until samples) scratch[i] = ordered.getFloat()
        }
        engine.process(scratch, samples / channels)
        val output = replaceOutputBuffer(samples * 4)
        for (i in 0 until samples) output.putFloat(scratch[i])
        output.flip()
    }

    override fun onFlush() {
        engine.reset()
    }

    override fun onReset() {
        scratch = FloatArray(0)
    }

    private companion object {
        const val MAX_CHANNELS = 8
    }
}
