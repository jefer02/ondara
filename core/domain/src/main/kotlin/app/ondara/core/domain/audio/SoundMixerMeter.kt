package app.ondara.core.domain.audio

import app.ondara.core.model.MixerChannel
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class MixerRoute {
    WAITING, PCM, BIT_PERFECT, DIRECT, USB, DSD, OFFLOAD, TUNNELING, UNSUPPORTED,
}

data class StereoLevel(val left: Float = 0f, val right: Float = 0f, val holdLeft: Float = 0f, val holdRight: Float = 0f)

data class LoudnessReading(
    val momentary: Float = Float.NEGATIVE_INFINITY,
    val shortTerm: Float = Float.NEGATIVE_INFINITY,
    val integrated: Float = Float.NEGATIVE_INFINITY,
    val range: Float = Float.NaN,
    val truePeak: Float = Float.NEGATIVE_INFINITY,
)

data class MixerReading(
    val levels: List<StereoLevel> = emptyList(),
    val loudness: LoudnessReading = LoudnessReading(),
    val sequence: Long = 0,
)

/** Un escritor (sink principal de Android), con lecturas atómicas desde la pantalla. */
@Singleton
class SoundMixerMeter @Inject constructor() {
    private val playbackRoute = MutableStateFlow(MixerRoute.WAITING)
    val route = playbackRoute.asStateFlow()

    fun publishRoute(value: MixerRoute) {
        playbackRoute.value = value
    }
    private val clients = AtomicInteger()
    private val reset = AtomicInteger()
    private val frames = AtomicLongArray((MixerChannel.MASTER + 1) * 2)
    private val readings = AtomicLongArray(3)
    private val updated = AtomicLong()
    private val generation = AtomicLong()
    private val serial = AtomicLong()
    private val readingReset = AtomicInteger()

    val observed: Boolean get() = clients.get() > 0
    val resetVersion: Int get() = reset.get()
    fun observe() { clients.incrementAndGet() }
    fun stop() { clients.decrementAndGet() }
    fun resetLoudness() { reset.incrementAndGet() }

    fun publishLevel(id: Int, left: Float, right: Float, holdLeft: Float, holdRight: Float) {
        frames[id * 2] = pack(left, right)
        frames[id * 2 + 1] = pack(holdLeft, holdRight)
    }

    fun begin(): Boolean {
        val current = generation.get()
        return current % 2L == 0L && generation.compareAndSet(current, current + 1L)
    }

    fun publish(reading: LoudnessReading, sequence: Long, resetVersion: Int) {
        readings[0] = pack(reading.momentary, reading.shortTerm)
        readings[1] = pack(reading.integrated, reading.range)
        readings[2] = pack(reading.truePeak, 0f)
        readingReset.set(resetVersion)
        serial.set(sequence)
        updated.set(System.nanoTime())
        generation.incrementAndGet()
    }

    fun read(): MixerReading? {
        val stamp = generation.get()
        if (stamp % 2L != 0L) return null
        if (System.nanoTime() - updated.get() > 350_000_000L || readingReset.get() != reset.get()) return MixerReading()
        val levels = List(MixerChannel.MASTER + 1) { id ->
            val level = frames[id * 2]
            val hold = frames[id * 2 + 1]
            StereoLevel(upper(level), lower(level), upper(hold), lower(hold))
        }
        val live = readings[0]
        val summary = readings[1]
        val reading = LoudnessReading(upper(live), lower(live), upper(summary), lower(summary), upper(readings[2]))
        val sequence = serial.get()
        return if (generation.get() == stamp) MixerReading(levels, reading, sequence) else null
    }

    private fun pack(a: Float, b: Float) = (a.toRawBits().toLong() shl 32) or (b.toRawBits().toLong() and 0xffffffffL)
    private fun upper(pair: Long) = Float.fromBits((pair ushr 32).toInt())
    private fun lower(pair: Long) = Float.fromBits(pair.toInt())
}
