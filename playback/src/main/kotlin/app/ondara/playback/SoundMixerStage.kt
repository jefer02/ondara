package app.ondara.playback

import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.Renderer
import app.ondara.core.data.ApplicationScope
import app.ondara.core.data.SettingsCache
import app.ondara.core.domain.PerformanceGovernor
import app.ondara.core.domain.audio.EffectsConfig
import app.ondara.core.domain.audio.EffectsEngine
import app.ondara.core.domain.audio.EqCurve
import app.ondara.core.domain.audio.LoudnessMeter
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.domain.audio.SoundMixerMeter
import app.ondara.core.model.MixerChannel
import app.ondara.core.model.MixerEffect
import app.ondara.core.model.MixerFocus
import app.ondara.core.model.MixerLayout
import app.ondara.core.model.MixerSlot
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.SoundMixerSettings
import app.ondara.core.model.SpatialEffects
import app.ondara.core.model.ToneEffects
import app.ondara.playback.audio.UsbPcm
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.locks.LockSupport
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * El renderer intercambia un búfer con un worker normal mediante estados volátiles. Al retornar null,
 * Media3 conserva el búfer de entrada y reintenta como con cualquier contrapresión del sink.
 */
@UnstableApi
internal class SoundMixerStage(
    private val settings: () -> SoundMixerSettings,
    private val tier: () -> PerformanceTier,
    private val meter: SoundMixerMeter,
    private val cleanOutput: () -> Boolean,
    private val ownsMeters: () -> Boolean,
) {
    private enum class State { EMPTY, QUEUED, READY, LEASED }

    @Volatile private var state = State.EMPTY

    @Volatile private var transfer: ByteBuffer? = null

    @Volatile private var capacityNeeded = 64 * 1024

    @Volatile private var closed = false

    @Volatile private var workerEnabled = false

    @Volatile private var workerGeneration = 0L

    @Volatile private var worker: Thread? = null

    @Volatile var wakeupListener: Renderer.WakeupListener? = null
    private var active = false
    private var format: Format? = null
    private var revision = 0L
    private var submittedArea: ByteBuffer? = null
    private var submittedFormat: Format? = null
    private var submittedRevision = 0L
    private var submittedGeneration = 0L
    private var inlineRevision = -1L
    private var submittedAfterInline = false
    private var result: ByteBuffer? = null

    /** Solo se invoca desde control; el renderer nunca crea ni espera un hilo. */
    @Synchronized
    fun setWorkerEnabled(enabled: Boolean): Thread? {
        if (workerEnabled != enabled) {
            workerGeneration++
            workerEnabled = enabled
        }
        if (enabled) startWorker() else worker?.let(LockSupport::unpark)
        return worker
    }

    private fun startWorker() {
        if (closed || worker != null || !workerEnabled) return
        val thread = Thread(::runWorker, "OndaraMixer").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY
        }
        worker = thread
        thread.start()
    }

    @Synchronized
    private fun workerStopped() {
        worker = null
        startWorker()
    }

    fun configure(format: Format, allowed: Boolean): Boolean {
        val next = allowed && format.sampleMimeType == MimeTypes.AUDIO_RAW && UsbPcm.from(format) != null &&
            format.channelCount in 1..MAX_LANES && format.sampleRate >= 8_000
        val previous = this.format
        if (previous == null || !previous.samePcmLayout(format) || active != next) flush()
        this.format = format
        active = next
        return next
    }

    fun publishRoute(route: MixerRoute) {
        if (ownsMeters() && meter.route.value != route) meter.publishRoute(route)
    }

    fun flush() {
        revision++
        if (state == State.LEASED) state = State.EMPTY
    }

    fun close() {
        closed = true
        publishRoute(MixerRoute.WAITING)
        wakeupListener = null
        LockSupport.unpark(worker)
    }

    @Suppress("ReturnCount") // cada estado decide en O(1) si el renderer conserva o entrega el búfer
    fun buffer(input: ByteBuffer): ByteBuffer? {
        val current = settings()
        if (!active || closed || !workerEnabled || !current.enabled) {
            if (state != State.EMPTY) flush()
            return input
        }
        val generation = workerGeneration
        if (state == State.READY) {
            if (submittedRevision == revision && submittedGeneration == generation) {
                state = State.LEASED
                return result ?: input
            }
            state = State.EMPTY
        }
        if (state != State.EMPTY) return null
        val metersVisible = ownsMeters() && meter.observed
        if (current.layout.transparent && !metersVisible) {
            inlineRevision = revision
            return input
        }
        val area = transfer
        if (area == null || area.capacity() < input.remaining()) {
            capacityNeeded = maxOf(capacityNeeded, input.remaining())
            LockSupport.unpark(worker)
            return null
        }
        // El worker recibe una copia. El códec puede reutilizar su memoria al hacer seek o flush.
        val start = input.position()
        area.clear()
        area.put(input)
        area.flip()
        input.position(start)
        submittedArea = area
        submittedFormat = format
        submittedRevision = revision
        submittedGeneration = generation
        submittedAfterInline = inlineRevision == revision
        inlineRevision = -1L
        state = State.QUEUED
        LockSupport.unpark(worker)
        return null
    }

    fun consumed() {
        if (state == State.LEASED) state = State.EMPTY
    }

    @Suppress("NestedBlockDepth") // los estados y el despertar permanecen juntos en el bucle del worker
    private fun runWorker() {
        var previousRevision = -1L
        var previousGeneration = -1L
        var mixer: MixerPcm? = null
        try {
            while (!closed && workerEnabled) {
                val area = transfer
                val needed = capacityNeeded
                when {
                    state == State.QUEUED -> {
                        result = null
                        try {
                            if (submittedGeneration == workerGeneration) {
                                val input = checkNotNull(submittedArea)
                                val pcm = checkNotNull(submittedFormat)
                                val processor = mixer ?: MixerPcm(settings, tier, meter, cleanOutput, ownsMeters).also { mixer = it }
                                if (previousRevision != submittedRevision || previousGeneration != submittedGeneration) {
                                    processor.configure(pcm)
                                    processor.flush()
                                    previousRevision = submittedRevision
                                    previousGeneration = submittedGeneration
                                }
                                result = processor.buffer(input, submittedAfterInline).takeUnless { it === input }
                            }
                        } catch (_: RuntimeException) {
                            // Se entrega el PCM original y el siguiente trabajo rearma la cadena.
                            previousRevision = -1L
                        }
                        state = State.READY
                        wakeupListener?.onWakeup()
                    }
                    state == State.EMPTY && needed > (area?.capacity() ?: 0) -> {
                        transfer = ByteBuffer.allocateDirect(needed).order(ByteOrder.LITTLE_ENDIAN)
                        wakeupListener?.onWakeup()
                    }
                    else -> LockSupport.park()
                }
            }
        } finally {
            workerStopped()
        }
    }
}

@UnstableApi
internal fun Format.samePcmLayout(other: Format): Boolean =
    sampleMimeType == MimeTypes.AUDIO_RAW && other.sampleMimeType == MimeTypes.AUDIO_RAW &&
        sampleRate == other.sampleRate && channelCount == other.channelCount && pcmEncoding == other.pcmEncoding

/** Buses posfader y medidores sobre PCM de Android, antes del DSP de salida. Confinado al worker. */
@UnstableApi
private class MixerPcm(
    private val settings: () -> SoundMixerSettings,
    private val tier: () -> PerformanceTier,
    private val meter: SoundMixerMeter,
    private val cleanOutput: () -> Boolean,
    private val ownsMeters: () -> Boolean,
) {
    private var pcm: UsbPcm? = null
    private var graph: MixerGraph? = null
    private var rate = 0
    private var channels = 0
    private var storage = ByteBuffer.allocateDirect(0)
    private val song = FloatArray(BLOCK * MAX_LANES)
    private var layout: MixerLayout? = null
    private var transparent = false

    fun configure(format: Format) {
        pcm = UsbPcm.from(format)
        if (rate != format.sampleRate || channels != format.channelCount || pcm == null) graph = null
        rate = format.sampleRate
        channels = format.channelCount
    }

    fun flush() { graph?.resetEffects() }

    fun buffer(input: ByteBuffer, afterInline: Boolean): ByteBuffer {
        val encoding = pcm
        val state = settings()
        if (encoding == null || cleanOutput()) return input
        if (!state.enabled) {
            graph = null
            return input
        }
        return render(input, encoding, state.layout, afterInline)
    }

    @Suppress("CyclomaticComplexMethod") // un solo recorrido para medidores y salida PCM
    private fun render(input: ByteBuffer, encoding: UsbPcm, next: MixerLayout, afterInline: Boolean): ByteBuffer {
        if (layout !== next) {
            layout = next
            transparent = next.transparent
        }
        val currentOwner = ownsMeters()
        if (transparent && (!currentOwner || !meter.observed)) return input
        val quality = tier()
        val engine = if (afterInline && !transparent) {
            // Parte de la ganancia unitaria del último búfer, aunque aún no existiera un grafo.
            MixerGraph(rate, channels, meter).also {
                it.update(MixerLayout(), quality)
                graph = it
            }
        } else graph ?: MixerGraph(rate, channels, meter).also { graph = it }
        engine.update(next, quality)
        val bytes = input.remaining()
        val frameBytes = encoding.bytes * channels
        if (bytes % frameBytes != 0) return input
        if (!transparent) {
            if (storage.capacity() < bytes) storage = ByteBuffer.allocateDirect(bytes).order(ByteOrder.LITTLE_ENDIAN)
            storage.clear()
        }
        val source = input.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        while (source.hasRemaining()) {
            val frames = minOf(BLOCK, source.remaining() / frameBytes)
            val samples = frames * channels
            for (i in 0 until samples) song[i] = read(source, encoding)
            val master = engine.process(song, frames, ownsMeters())
            if (!transparent) for (i in 0 until samples) write(storage, encoding, master[i])
        }
        if (transparent) return input
        storage.flip()
        return storage
    }

    private fun read(input: ByteBuffer, pcm: UsbPcm): Float = when (pcm) {
        UsbPcm.INT16 -> input.short / 32768f
        UsbPcm.INT24 -> ((input.get().toInt() and 255) or ((input.get().toInt() and 255) shl 8) or
            (input.get().toInt() shl 16)) / 8388608f
        UsbPcm.INT32 -> (input.int / 2147483648.0).toFloat()
        UsbPcm.FLOAT -> input.float
    }

    private fun write(output: ByteBuffer, pcm: UsbPcm, value: Float) {
        val sample = if (value.isFinite()) value.coerceIn(-1f, 1f) else 0f
        when (pcm) {
            UsbPcm.INT16 -> output.putShort(quantize(sample, 32768).toShort())
            UsbPcm.INT24 -> {
                val bits = quantize(sample, 8388608)
                repeat(3) { byte -> output.put((bits shr (byte * 8)).toByte()) }
            }
            UsbPcm.INT32 -> output.putInt(quantize(sample, 2147483648L))
            UsbPcm.FLOAT -> output.putFloat(sample)
        }
    }

    private fun quantize(value: Float, scale: Long) =
        (value.toDouble() * scale).roundToLong().coerceIn(-scale, scale - 1).toInt()
}

private const val BLOCK = 256
private const val MAX_LANES = 12

/** O(n · (c + e + f)): c buses, e envíos y f efectos activos. */
internal class MixerGraph(private val rate: Int, private val lanes: Int, private val meter: SoundMixerMeter) {
    private val pool = Array<Bus?>(MixerChannel.MASTER + 1) { null }
    private var order = emptyList<Bus>()
    private val master = Bus(MixerChannel.MASTER)
    private val stereoSide = IntArray(lanes) { lane ->
        val center = lane == 2 && lanes != 4
        val subwoofer = lane == 3 && lanes >= 6
        val rearCenter = lane == 4 && lanes == 7
        val usesEvenLeft = lane <= 1 || lanes == 4 || (lanes >= 6 && lanes != 7)
        when {
            lanes == 1 || center || subwoofer || rearCenter -> 0
            (lane % 2 == 0) == usesEvenLeft -> -1
            else -> 1
        }
    }
    private var layout: MixerLayout? = null
    private var quality: PerformanceTier? = null
    private var reset = meter.resetVersion
    private var loudness: LoudnessMeter? = null
    private var framesToPublish = 0
    private var publishedHops = 0L
    private var publishedSequence = 0L

    fun update(next: MixerLayout, tier: PerformanceTier) {
        if (next === layout && tier == quality) return
        val sorted = next.signalOrder() ?: return
        val heard = audibleChannels(sorted)
        val current = BooleanArray(pool.size)
        order = sorted.map { channel ->
            current[channel.id] = true
            val bus = pool[channel.id] ?: Bus(channel.id).also { pool[channel.id] = it }
            bus.configure(channel, heard[channel.id], tier)
            bus
        }
        for (id in 0 until MixerChannel.MASTER) if (!current[id]) pool[id] = null
        master.configure(next.master, !next.master.muted, tier)
        layout = next
        quality = tier
    }

    fun resetEffects() {
        order.forEach(Bus::reset)
        master.reset()
    }

    fun process(song: FloatArray, frames: Int, meterOwner: Boolean = true): FloatArray {
        val size = frames * lanes
        val observed = meterOwner && meter.observed
        master.clear(size)
        for (bus in order) bus.clear(size)
        for (bus in order) {
            if (bus.input) for (i in 0 until size) bus.audio[i] += song[i]
            bus.render(frames, observed)
            for ((id, level) in bus.sends) {
                val target = if (id == MixerChannel.MASTER) master else pool.getOrNull(id) ?: continue
                for (i in 0 until size) target.audio[i] += bus.audio[i] * level
            }
        }
        master.render(frames, observed)
        if (observed) measure(frames)
        return master.audio
    }

    private fun measure(frames: Int) {
        val loud = loudness ?: LoudnessMeter(rate, lanes).also { loudness = it }
        val revision = meter.resetVersion
        if (revision != reset) {
            loud.reset()
            reset = revision
            framesToPublish = 0
        }
        loud.process(master.audio, frames)
        framesToPublish -= frames
        if (framesToPublish > 0) return
        val fps = when (quality) {
            PerformanceTier.FULL -> 30
            PerformanceTier.LIGHT -> 15
            else -> 8
        }
        framesToPublish += rate / fps
        if (!meter.begin()) return
        for (bus in order) bus.publish()
        master.publish()
        if (loud.sequence != publishedHops || publishedSequence == 0L) {
            publishedHops = loud.sequence
            publishedSequence = System.nanoTime()
        }
        meter.publish(loud.reading, publishedSequence, revision)
    }

    private inner class Bus(private val id: Int) {
        val audio = FloatArray(BLOCK * lanes)
        var input = false
            private set
        var sends = emptyList<Map.Entry<Int, Float>>()
            private set
        private var focus = MixerFocus.ALL
        private var surround = IntRange.EMPTY
        private var targetGain = 0f
        private var targetBalance = 0f
        private var gain = 0f
        private var balance = 0f
        private var configured = false
        private var slots = emptyList<MixerSlot>()
        private var effects = emptyList<EffectsEngine>()
        private val level = FloatArray(2)
        private val hold = FloatArray(2)
        private val remaining = IntArray(2)

        fun configure(channel: MixerChannel, audible: Boolean, tier: PerformanceTier) {
            input = channel.input
            sends = channel.sends.entries.filter { it.value > 0f }
            focus = channel.focus
            surround = surroundLanes(focus)
            targetGain = if (audible) 10f.pow(channel.gainDb.coerceIn(MixerChannel.MIN_DB, MixerChannel.MAX_DB) / 20f) else 0f
            targetBalance = channel.balance.coerceIn(-1f, 1f)
            if (!configured) {
                gain = targetGain
                balance = targetBalance
                configured = true
            }
            val next = when (tier) {
                PerformanceTier.FULL -> channel.effects.filterNot { it.bypass }
                PerformanceTier.LIGHT -> channel.effects.filter { !it.bypass && it.effect != MixerEffect.SPATIAL }.take(2)
                PerformanceTier.MINIMAL -> channel.effects.filter { !it.bypass && it.effect == MixerEffect.BASS }.take(1)
            }
            if (slots != next) {
                effects = next.mapIndexed { index, slot ->
                    effects.getOrNull(index)?.takeIf { slots[index].effect == slot.effect }?.also { it.setConfig(slot.config()) }
                        ?: EffectsEngine(limitOutput = false).apply {
                            setConfig(slot.config())
                            configure(rate, lanes)
                        }
                }
                slots = next
            }
        }

        fun clear(size: Int) { audio.fill(0f, 0, size) }
        fun reset() { effects.forEach(EffectsEngine::reset) }

        fun render(frames: Int, observed: Boolean) {
            if (focus != MixerFocus.ALL) for (frame in 0 until frames) focus(frame * lanes)
            for (effect in effects) effect.process(audio, frames)
            if (focus != MixerFocus.ALL) for (frame in 0 until frames) focus(frame * lanes, restore = true)
            val gainStep = (targetGain - gain) / frames
            val balanceStep = (targetBalance - balance) / frames
            var leftPeak = 0f
            var rightPeak = 0f
            for (frame in 0 until frames) {
                gain += gainStep
                balance += balanceStep
                val offset = frame * lanes
                val left = gain * (1f - balance.coerceAtLeast(0f))
                val right = gain * (1f + balance.coerceAtMost(0f))
                for (lane in 0 until lanes) {
                    val side = stereoSide[lane]
                    val factor = when {
                        side < 0 -> left
                        side > 0 -> right
                        else -> gain
                    }
                    val value = audio[offset + lane] * factor
                    audio[offset + lane] = value
                    if (observed) {
                        if (side <= 0) leftPeak = maxOf(leftPeak, abs(value))
                        if (side >= 0) rightPeak = maxOf(rightPeak, abs(value))
                    }
                }
            }
            gain = targetGain
            balance = targetBalance
            if (observed) {
                accumulate(0, leftPeak, frames)
                accumulate(1, rightPeak, frames)
            }
        }

        private fun focus(offset: Int, restore: Boolean = false) {
            if (focus >= MixerFocus.CENTRE) {
                for (lane in 0 until lanes) if (lane !in surround) audio[offset + lane] = 0f
                return
            }
            if (lanes == 1) {
                if (focus == MixerFocus.SIDE) audio[offset] = 0f
                return
            }
            val left = audio[offset]
            val right = audio[offset + 1]
            val value = if (restore) (left + right) * 0.5f else when (focus) {
                MixerFocus.MID -> (left + right) * 0.5f
                MixerFocus.SIDE -> (left - right) * 0.5f
                MixerFocus.LEFT -> left
                else -> right
            }
            audio[offset] = if (restore && focus == MixerFocus.RIGHT) 0f else value
            audio[offset + 1] = when {
                !restore -> value
                focus == MixerFocus.SIDE -> -value
                focus == MixerFocus.LEFT -> 0f
                else -> value
            }
            audio.fill(0f, offset + 2, offset + lanes)
        }

        private fun accumulate(lane: Int, value: Float, frames: Int) {
            level[lane] = maxOf(value, level[lane] * 0.5f.pow(frames * 8f / rate))
            remaining[lane] -= frames
            if (value >= hold[lane] || remaining[lane] <= 0) {
                hold[lane] = value
                remaining[lane] = rate
            }
        }

        fun publish() { meter.publishLevel(id, level[0], level[1], hold[0], hold[1]) }
    }

    private fun surroundLanes(focus: MixerFocus): IntRange = when (focus) {
        MixerFocus.CENTRE -> if (lanes == 3 || lanes >= 5) 2..2 else IntRange.EMPTY
        MixerFocus.LFE -> if (lanes >= 6) 3..3 else IntRange.EMPTY
        MixerFocus.REAR -> rearLanes()
        MixerFocus.SURROUND -> if (lanes == 7) 5..6 else if (lanes >= 8) 6..7 else IntRange.EMPTY
        MixerFocus.TOP_FRONT -> if (lanes >= 10) 8..9 else IntRange.EMPTY
        MixerFocus.TOP_REAR -> if (lanes >= 12) 10..11 else IntRange.EMPTY
        else -> IntRange.EMPTY
    }

    private fun rearLanes(): IntRange = when (lanes) {
        4 -> 2..3
        5 -> 3..4
        7 -> 4..4
        in 6..MAX_LANES -> 4..5
        else -> IntRange.EMPTY
    }

    private fun MixerSlot.config(): EffectsConfig = when (effect) {
        MixerEffect.BASS -> EffectsConfig(enabled = true, bands = EqCurve.toneBands(ToneEffects(true, amount), 1f))
        MixerEffect.CROSSFEED -> EffectsConfig(enabled = true, spatial = SpatialEffects(crossfeed = true, crossfeedAmount = amount))
        MixerEffect.WIDTH -> EffectsConfig(enabled = true, spatial = SpatialEffects(stereoWidth = true, stereoWidthAmount = amount))
        MixerEffect.SPATIAL -> EffectsConfig(enabled = true, spatial = SpatialEffects(ondaraSpatial = true, spatialAmount = amount))
    }

    companion object {
        /** Solo conserva cada bus seleccionado y los que lo alimentan. El silencio explícito prevalece. */
        internal fun audibleChannels(sorted: List<MixerChannel>): BooleanArray {
            val anySolo = sorted.any { it.solo }
            val heard = BooleanArray(MixerChannel.MASTER + 1)
            val feedsSolo = BooleanArray(MixerChannel.MASTER + 1)
            for (channel in sorted.asReversed()) {
                val selected = channel.solo || channel.sends.any { (id, level) -> level > 0f && feedsSolo.getOrElse(id) { false } }
                feedsSolo[channel.id] = selected
                heard[channel.id] = !channel.muted && (!anySolo || selected)
            }
            return heard
        }
    }
}

/** Arranca workers fuera del renderer y únicamente mientras está habilitado el mezclador. */
@androidx.annotation.OptIn(UnstableApi::class)
class SoundMixerFactory @Inject constructor(
    private val settings: SettingsCache,
    private val performance: PerformanceGovernor,
    private val meter: SoundMixerMeter,
    @ApplicationScope scope: CoroutineScope,
) {
    private val stages = CopyOnWriteArrayList<WeakReference<SoundMixerStage>>()
    private var serviceActive = true

    init {
        scope.launch {
            settings.state.map { it.soundMixer.enabled }.distinctUntilChanged().collect {
                refreshWorkers()
            }
        }
    }

    @Synchronized
    internal fun setServiceActive(active: Boolean) {
        serviceActive = active
        refreshWorkers()
    }

    @Synchronized
    private fun refreshWorkers() {
        stages.removeIf { it.get() == null }
        val enabled = serviceActive && settings.value.soundMixer.enabled
        stages.forEach { it.get()?.setWorkerEnabled(enabled) }
    }

    @Synchronized
    @UnstableApi
    internal fun create(cleanOutput: () -> Boolean, ownsOutput: () -> Boolean): SoundMixerStage {
        val stage = SoundMixerStage({ settings.value.soundMixer }, { performance.tier.value }, meter, cleanOutput, ownsOutput)
        stages.removeIf { it.get() == null }
        stages.add(WeakReference(stage))
        stage.setWorkerEnabled(serviceActive && settings.value.soundMixer.enabled)
        return stage
    }
}
