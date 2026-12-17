package app.ondara.core.domain.audio

import kotlin.math.pow

/**
 * Cadena completa de Ondara sobre PCM float intercalado:
 * preamplificación → b biquads → espacialidad (crossfeed / amplitud / Ondara Spatial, solo estéreo) → limitador.
 *
 * - **Coste**: O(n · b) por búfer, con n muestras y b bandas (la espacialidad y el limitador son O(n)).
 * - **Cambios sin clics**: al llegar una configuración nueva, los coeficientes, la preamplificación y las
 *   intensidades se interpolan linealmente durante [RAMP_MS] (bloques de [BLOCK] tramas); encender, apagar
 *   o el A/B hacen un fundido seco/húmedo de la misma duración.
 * - **Hilos**: [setConfig] puede llamarse desde cualquier hilo (referencia `@Volatile`); [process] solo desde el
 *   hilo de audio, que consume la configuración pendiente al inicio de cada búfer.
 */
class EffectsEngine(private val maxBands: Int = MAX_BANDS, private val limitOutput: Boolean = true) {
    @Volatile private var pending: EffectsConfig? = EffectsConfig()
    private var config = EffectsConfig()
    private var sampleRate = 48_000
    private var channels = 2

    private var start = Array(maxBands) { BiquadCoefficients.IDENTITY }
    private var target = Array(maxBands) { BiquadCoefficients.IDENTITY }
    private var current = Array(maxBands) { BiquadCoefficients.IDENTITY }
    private var states = Array(0) { Array(maxBands) { BiquadState() } }
    private var activeBands = 0

    private var preampFrom = 1.0
    private var preampTo = 1.0
    private var wetFrom = 0.0
    private var wetTo = 0.0
    private var spatialFrom = SpatialAmounts()
    private var spatialTo = SpatialAmounts()
    private var rampLength = 1
    private var rampPos = 1

    private var crossfeed: Crossfeed? = null
    private val width = StereoWidth()
    private var spatial: OndaraSpatial? = null
    private var stage = StereoStage(48_000)
    private var limiter: SoftLimiter? = null
    private var lab = LabDsp(sampleRate, channels)
    private var dry = DoubleArray(2)
    private var frameBuffer = DoubleArray(2)

    /** Intensidades efectivas (0 = apagado) para interpolar. */
    private data class SpatialAmounts(val crossfeed: Double = 0.0, val width: Double = 0.5, val spatial: Double = 0.0,
        val pan: Double = 0.0, val distance: Double = 1.0, val damping: Double = 0.0,
        val center: Double = 1.0, val side: Double = 1.0, val master: Double = 1.0,
    )

    fun setConfig(config: EffectsConfig) {
        pending = config
    }

    /** `true` si el último estado aplicado procesa algo (o aún se está apagando con el fundido). */
    val isProcessing: Boolean get() = wetTo > 0.0 || wetFrom > 0.0 && rampPos < rampLength

    /** (Re)configura para un formato nuevo. Reinicia el estado de los filtros. O(c · b). */
    fun configure(sampleRate: Int, channels: Int) {
        this.sampleRate = sampleRate
        this.channels = channels
        states = Array(channels) { Array(maxBands) { BiquadState() } }
        crossfeed = Crossfeed(sampleRate.toDouble())
        spatial = OndaraSpatial(sampleRate.toDouble())
        stage = StereoStage(sampleRate)
        limiter = if (limitOutput) SoftLimiter(sampleRate, channels) else null
        lab = LabDsp(sampleRate, channels)
        dry = DoubleArray(channels)
        frameBuffer = DoubleArray(channels)
        rampLength = (RAMP_MS * sampleRate / 1000).coerceAtLeast(1)
        // Se aplica sin rampa: no hay audio previo en este formato.
        val next = pending ?: config
        pending = null
        apply(next, immediate = true)
    }

    fun reset() {
        states.forEach { channel -> channel.forEach { it.reset() } }
        configure(sampleRate, channels)
    }

    /** Procesa [frames] tramas intercaladas de [buffer] in situ. */
    fun process(buffer: FloatArray, frames: Int) {
        pending?.let {
            pending = null
            apply(it, immediate = false)
        }
        if (!isProcessing && rampPos >= rampLength) return
        var frame = 0
        while (frame < frames) {
            val blockEnd = minOf(frames, frame + BLOCK)
            val t = if (rampPos >= rampLength) 1.0 else rampPos.toDouble() / rampLength
            updateBlock(t)
            val preamp = preampFrom + (preampTo - preampFrom) * t
            val wet = wetFrom + (wetTo - wetFrom) * t
            val amounts = lerp(spatialFrom, spatialTo, t)
            for (f in frame until blockEnd) processFrame(buffer, f * channels, preamp, wet, amounts)
            rampPos = minOf(rampLength, rampPos + (blockEnd - frame))
            frame = blockEnd
        }
    }

    private fun processFrame(buffer: FloatArray, offset: Int, preamp: Double, wet: Double, amounts: SpatialAmounts) {
        for (c in 0 until channels) {
            val x = buffer[offset + c].toDouble()
            dry[c] = x
            var y = x * preamp
            val chain = states[c]
            for (b in 0 until activeBands) y = chain[b].process(y, current[b])
            frameBuffer[c] = y
        }
        if (channels == 2) spatialize(amounts)
        lab.process(frameBuffer)
        for (c in frameBuffer.indices) frameBuffer[c] *= amounts.master
        limiter?.processFrame(frameBuffer)
        for (c in 0 until channels) {
            val mixed = if (wet >= 1.0) frameBuffer[c] else dry[c] + (frameBuffer[c] - dry[c]) * wet
            buffer[offset + c] = mixed.toFloat()
        }
    }

    private fun spatialize(amounts: SpatialAmounts) {
        var l = frameBuffer[0]
        var r = frameBuffer[1]
        if (amounts.crossfeed > 0) crossfeed?.let { it.process(l, r, amounts.crossfeed); l = it.outL; r = it.outR }
        if (amounts.width != 0.5) width.process(l, r, amounts.width).also { l = width.outL; r = width.outR }
        if (amounts.spatial > 0) spatial?.let { it.process(l, r, amounts.spatial); l = it.outL; r = it.outR }
        val mid = (l + r) * 0.5 * amounts.center
        val side = (l - r) * 0.5 * amounts.side
        stage.process(mid + side, mid - side, amounts.pan, amounts.distance, amounts.damping)
        frameBuffer[0] = stage.left
        frameBuffer[1] = stage.right
    }

    private fun updateBlock(t: Double) {
        if (t >= 1.0) {
            if (current !== target) for (b in 0 until activeBands) current[b] = target[b]
            return
        }
        for (b in 0 until activeBands) current[b] = start[b].lerp(target[b], t)
    }

    @Suppress("CyclomaticComplexMethod") // fija toda la cadena de una vez para que el cambio sea atómico en el hilo de audio
    private fun apply(next: EffectsConfig, immediate: Boolean) {
        val fs = sampleRate.toDouble()
        val t = if (rampPos >= rampLength) 1.0 else rampPos.toDouble() / rampLength
        // El punto de partida de la nueva rampa es lo que suena ahora mismo.
        for (b in 0 until maxBands) start[b] = if (b < activeBands) start[b].lerp(target[b], t) else BiquadCoefficients.IDENTITY
        preampFrom = preampFrom + (preampTo - preampFrom) * t
        wetFrom = wetFrom + (wetTo - wetFrom) * t
        spatialFrom = lerp(spatialFrom, spatialTo, t)

        val bands = next.bands.take(maxBands)
        for (b in 0 until maxBands) target[b] = bands.getOrNull(b)?.let { BiquadCoefficients.design(it, fs) } ?: BiquadCoefficients.IDENTITY
        activeBands = maxOf(bands.size, if (immediate) 0 else activeBands).coerceAtMost(maxBands)
        preampTo = 10.0.pow(next.preampDb / 20.0)
        wetTo = if (next.processing) 1.0 else 0.0
        val s = next.spatial
        spatialTo = SpatialAmounts(
            crossfeed = if (s.crossfeed) s.crossfeedAmount.toDouble() else 0.0,
            width = if (s.stereoWidth) s.stereoWidthAmount.toDouble() else 0.5,
            spatial = if (s.ondaraSpatial && next.spatialAllowed) s.spatialAmount.toDouble() else 0.0,
            pan = if (s.stageEnabled) s.stageX.coerceIn(-1f, 1f).toDouble() else 0.0,
            distance = if (s.stageEnabled) 1.0 / (1.0 + (s.stageZ.coerceIn(-1f, 1f) + 1) * 0.4) else 1.0,
            damping = if (s.stageEnabled) (1.0 - s.stageY.coerceIn(0f, 1f)) * 0.65 else 0.0,
            center = s.centerGain.coerceIn(0f, 1f).toDouble(),
            side = s.sideGain.coerceIn(0f, 1f).toDouble(),
            master = s.masterGain.coerceIn(0f, 1f).toDouble(),
        )
        lab.configure(next.lab, immediate)
        config = next
        if (immediate) {
            for (b in 0 until maxBands) { start[b] = target[b]; current[b] = target[b] }
            preampFrom = preampTo
            wetFrom = wetTo
            spatialFrom = spatialTo
            rampPos = rampLength
        } else {
            rampPos = 0
        }
    }

    private fun lerp(a: SpatialAmounts, b: SpatialAmounts, t: Double) = if (t >= 1.0) b else SpatialAmounts(
        a.crossfeed + (b.crossfeed - a.crossfeed) * t,
        a.width + (b.width - a.width) * t,
        a.spatial + (b.spatial - a.spatial) * t,
        a.pan + (b.pan - a.pan) * t,
        a.distance + (b.distance - a.distance) * t,
        a.damping + (b.damping - a.damping) * t,
        a.center + (b.center - a.center) * t,
        a.side + (b.side - a.side) * t,
        a.master + (b.master - a.master) * t,
    )

    companion object {
        /** 10 bandas de EQ + 4 de efectos de tono + margen. */
        const val MAX_BANDS = 16
        const val RAMP_MS = 50
        const val BLOCK = 16
    }
}
