package app.ondara.core.dsp

import app.ondara.core.domain.audio.engine.DitherMode
import app.ondara.core.domain.audio.engine.PcmFormat
import app.ondara.core.domain.audio.engine.SampleEncoding
import app.ondara.core.domain.audio.engine.SrcQuality

/** [preGainDb] suma el preamplificador y ReplayGain, ambos en dB. */
data class DspChainConfig(
    val input: PcmFormat,
    val output: PcmFormat = input,
    val preGainDb: Double = 0.0,
    val volumeDb: Double = 0.0,
    val limiterEnabled: Boolean = false,
    val ceilingDbtp: Double = -1.0,
    val releaseMs: Double = 100.0,
    val dither: DitherMode = DitherMode.AUTO,
    val srcQuality: SrcQuality = SrcQuality.VERY_HIGH,
)

internal val SampleEncoding.nativeCode: Int
    get() = when (this) {
        SampleEncoding.INT16 -> 0
        SampleEncoding.INT24_PACKED -> 1
        SampleEncoding.INT24_IN_32 -> 2
        SampleEncoding.INT32 -> 3
        SampleEncoding.FLOAT32 -> 4
        SampleEncoding.DOP, SampleEncoding.DSD_NATIVE -> -1
    }

internal val DitherMode.nativeCode: Int
    get() = when (this) {
        DitherMode.AUTO -> 0
        DitherMode.TPDF -> 1
        DitherMode.TPDF_SHAPED -> 2
        DitherMode.OFF -> 3
    }

internal val SrcQuality.nativeCode: Int
    get() = when (this) {
        SrcQuality.HIGH -> 0
        SrcQuality.VERY_HIGH -> 1
    }
