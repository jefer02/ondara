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

    private val meterClients = java.util.concurrent.atomic.AtomicInteger()

    @Volatile private var peaks = FloatArray(3)

    @Volatile private var measuredAt = 0L

    fun monitorMixer(active: Boolean) {
        if (active) meterClients.incrementAndGet() else meterClients.decrementAndGet()
    }

    fun mixerPeaks() = if (android.os.SystemClock.elapsedRealtime() - measuredAt < 250) peaks else FloatArray(3)

    internal fun measure(samples: FloatArray, count: Int, channels: Int) {
        if (meterClients.get() <= 0) return
        var center = 0f
        var side = 0f
        var master = 0f
        var i = 0
        while (i < count) {
            val l = samples[i]
            val r = if (channels == 1) l else samples[i + 1]
            center = maxOf(center, kotlin.math.abs((l + r) * 0.5f))
            side = maxOf(side, kotlin.math.abs((l - r) * 0.5f))
            for (c in 0 until channels) master = maxOf(master, kotlin.math.abs(samples[i + c]))
            i += channels
        }
        peaks = floatArrayOf(center, side, master)
        measuredAt = android.os.SystemClock.elapsedRealtime()
    }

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
 * Acepta PCM de 16 bits y float, de 1 a 8 canales, y entrega la misma codificación que recibe: el cálculo
 * va en float (el limitador deja |y| < 1) y, en 16 bits, se cuantiza con *dither* TPDF. Otros formatos pasan
 * sin efectos. La espacialidad solo se aplica en estéreo.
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
    private val dither = Pcm16.Dither()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        // Nunca se lanza UnhandledAudioFormatException: un formato que no se sabe tratar (24/32 bits enteros,
        // más de 8 canales) simplemente pasa sin efectos. Lanzar aquí rompe la reproducción de toda la cola.
        val supported = encoding == C.ENCODING_PCM_16BIT || encoding == C.ENCODING_PCM_FLOAT
        if (!supported || !hub.wantsProcessor || inputAudioFormat.channelCount !in 1..MAX_CHANNELS) return AudioProcessor.AudioFormat.NOT_SET
        engine.setConfig(hub.config)
        engine.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount)
        // La salida conserva la codificación de entrada: los procesadores que Media3 pone después
        // (saltar silencios, velocidad) solo aceptan PCM de 16 bits. El cálculo interno sigue en float.
        return inputAudioFormat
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
        hub.measure(scratch, samples - samples % channels, channels)
        if (app.ondara.core.domain.audio.AudioTap.wanted) {
            app.ondara.core.domain.audio.AudioTap.write(hashCode(), scratch, samples / channels, channels, inputAudioFormat.sampleRate)
        }
        val output = replaceOutputBuffer(samples * bytesPerSample)
        if (sixteen) {
            for (i in 0 until samples) output.putShort(Pcm16.quantize(scratch[i], dither))
        } else {
            for (i in 0 until samples) output.putFloat(scratch[i])
        }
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

/** Cuantización float → PCM de 16 bits con dither TPDF (±1 LSB). O(1) por muestra, sin asignaciones. */
internal object Pcm16 {
    /** Generador xorshift32: barato, sin sincronización (cada procesador tiene el suyo). */
    class Dither(private var state: Int = 0x2545F491) {
        fun next(): Float {
            state = state xor (state shl 13)
            state = state xor (state ushr 17)
            state = state xor (state shl 5)
            return (state ushr 8) / 16_777_216f
        }

        /** Ruido triangular en [−1, 1) LSB. */
        fun tpdf(): Float = next() - next()
    }

    fun quantize(sample: Float, dither: Dither?): Short {
        val scaled = sample * 32_767f + (dither?.tpdf() ?: 0f)
        return Math.round(scaled).coerceIn(-32_768, 32_767).toShort()
    }
}
