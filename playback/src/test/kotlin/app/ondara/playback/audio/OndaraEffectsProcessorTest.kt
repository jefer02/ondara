package app.ondara.playback.audio

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import app.ondara.core.domain.audio.EffectsConfig
import app.ondara.core.model.EqBand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Regresión del fallo visto en el teléfono: con el EQ encendido la salida pasaba a float y el procesador de
 * «saltar silencios» de Media3 (solo 16 bits) lanzaba `UnhandledAudioFormatException`, así que ninguna
 * canción sonaba y la cola se recorría entera.
 */
class OndaraEffectsProcessorTest {
    private val stereo16 = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)

    private fun hub(enabled: Boolean) = EffectsHub().apply {
        update(EffectsConfig(enabled = enabled, bands = listOf(EqBand(frequencyHz = 1_000f, gainDb = 6f))))
    }

    @Test
    fun `encendido conserva 16 bits y la cadena de Media3 acepta su salida`() {
        val processor = OndaraEffectsProcessor(hub(enabled = true))
        val out = processor.configure(stereo16)
        assertEquals(stereo16, out)
        assertTrue(processor.isActive)
        // Lo que Media3 pone detrás: no debe lanzar.
        SilenceSkippingAudioProcessor().configure(out)
        SonicAudioProcessor().configure(out)
    }

    @Test
    fun `un formato no soportado pasa sin efectos en lugar de lanzar`() {
        val processor = OndaraEffectsProcessor(hub(enabled = true))
        processor.configure(AudioProcessor.AudioFormat(96_000, 2, C.ENCODING_PCM_24BIT))
        assertFalse(processor.isActive)
    }

    @Test
    fun `apagado queda fuera de la cadena`() {
        val processor = OndaraEffectsProcessor(hub(enabled = false))
        processor.configure(stereo16)
        assertFalse(processor.isActive)
    }

    @Test
    fun `procesa 16 bits sin recortar ni cambiar el tamano`() {
        val processor = OndaraEffectsProcessor(hub(enabled = true))
        processor.configure(stereo16)
        processor.flush()
        val frames = 4_800
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        repeat(frames) { i ->
            val s = (Math.sin(2 * Math.PI * 1_000 * i / 48_000.0) * 30_000).toInt().toShort()
            input.putShort(s).putShort(s)
        }
        input.flip()
        processor.queueInput(input)
        val output = processor.output.order(ByteOrder.nativeOrder())
        assertEquals(frames * 4, output.remaining())
        var peak = 0
        while (output.hasRemaining()) peak = maxOf(peak, kotlin.math.abs(output.getShort().toInt()))
        assertTrue(peak in 20_000..32_767, "pico $peak")
    }

    @Test
    fun `la cuantizacion respeta los extremos`() {
        assertEquals(32_767.toShort(), Pcm16.quantize(1.5f, null))
        assertEquals((-32_768).toShort(), Pcm16.quantize(-2f, null))
        assertEquals(0.toShort(), Pcm16.quantize(0f, null))
        val d = Pcm16.Dither()
        repeat(1_000) { assertTrue(kotlin.math.abs(Pcm16.quantize(0f, d).toInt()) <= 1) }
    }
}
