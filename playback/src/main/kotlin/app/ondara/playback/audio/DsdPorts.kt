package app.ondara.playback.audio

import app.ondara.core.dsp.NativeDsdToPcm
import java.nio.ByteBuffer

/** [NativeDsdToPcm] como etapa de [CleanDspStage]: DoP de 24 bits → float a 88,2 kHz. Sin cola que drenar. */
internal class DsdPort(private val converter: NativeDsdToPcm) : DspPort {
    override fun process(input: ByteBuffer, output: ByteBuffer): Int = converter.process(input, output)
    override fun drain(output: ByteBuffer): Int = 0
    override fun reset() = converter.reset()
    override fun close() = converter.close()

    companion object {
        fun create(channels: Int, dsdRate: Int): DspPort? = NativeDsdToPcm.create(channels, dsdRate)?.let(::DsdPort)
    }
}

/**
 * Dos etapas seguidas (DSD → PCM y después el SRC de Ondara hacia el mezclador): una sola conversión de frecuencia.
 * [midFrames] acota lo que [first] produce por bloque. Sin asignaciones tras construirse. O(n) más las etapas.
 */
internal class ChainedPort(
    private val first: DspPort,
    private val second: DspPort,
    midFrames: Int,
    midFrameBytes: Int,
) : DspPort {
    private val mid = ByteBuffer.allocateDirect(midFrames * midFrameBytes).order(java.nio.ByteOrder.nativeOrder())

    override fun process(input: ByteBuffer, output: ByteBuffer): Int {
        mid.clear()
        first.process(input, mid)
        mid.flip()
        return second.process(mid, output)
    }

    override fun drain(output: ByteBuffer): Int {
        mid.clear()
        first.drain(mid)
        mid.flip()
        return if (mid.hasRemaining()) second.process(mid, output) else second.drain(output)
    }

    override fun reset() {
        first.reset()
        second.reset()
    }

    override fun close() {
        try {
            first.close()
        } finally {
            second.close()
        }
    }
}
