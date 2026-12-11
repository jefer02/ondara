package app.ondara.playback

import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import app.ondara.core.model.PerformanceTier
import java.nio.ShortBuffer
import java.security.MessageDigest
import java.nio.ByteBuffer
import kotlinx.coroutines.Job

internal data class MixPair(val from: Any, val to: Any)
internal data class ArmedMix(val pair: MixPair, val audio: PreparedMix)

/** Publicación atómica entre el controlador de la sesión y el hilo del renderer. */
internal class MixTransition {
    data class Selection(val pair: MixPair? = null, val armed: ArmedMix? = null, val arrived: Any? = null)

    @Volatile var selection = Selection()
        private set

    fun select(next: MixPair?, force: Boolean = false, arrived: Any? = null): Boolean {
        if (!force && selection.pair == next && selection.arrived == arrived) return false
        selection = Selection(next, arrived = arrived)
        return true
    }

    fun publish(candidate: MixPair, pcm: PreparedMix) {
        if (candidate === selection.pair) selection = selection.copy(armed = ArmedMix(candidate, pcm))
    }

    fun clear() {
        selection = Selection()
    }
}

@UnstableApi
internal class MixAnalysis {
    // Huella del PCM leído en cada intento. Un archivo/stream sustituido no hereda su rejilla antigua.
    private val cache = LruCache<String, GridResult>(32)
    private data class GridResult(val grid: PulseGrid?)

    private fun grid(window: MixWindow): PulseGrid? {
        val digest = MessageDigest.getInstance("SHA-256")
        val chunk = ByteBuffer.allocate(4096)
        var offset = 0
        while (offset < window.pcm.size) {
            chunk.clear()
            val count = minOf(window.pcm.size - offset, chunk.capacity() / 2)
            val view: ShortBuffer = chunk.asShortBuffer()
            view.put(window.pcm, offset, count)
            digest.update(chunk.array(), 0, count * 2)
            offset += count
        }
        val key = "1/${window.rate}/${window.channels}/${digest.digest().contentToString()}"
        cache.get(key)?.let { return it.grid }
        return detectGrid(window.envelope(), (window.rate / 200) * 1_000_000.0 / window.rate)
            .also { cache.put(key, GridResult(it)) }
    }

    fun prepare(
        sources: DataSource.Factory, from: MediaItem, to: MediaItem, durationUs: Long,
        tier: PerformanceTier, seconds: Int, crossMix: Boolean, job: Job,
    ): PreparedMix? {
        val windowUs = when (tier) {
            PerformanceTier.FULL -> 16_000_000L
            PerformanceTier.LIGHT -> 12_000_000L
            PerformanceTier.MINIMAL -> 8_000_000L
        }
        val head = decodeMixWindow(sources, to, 0, maxOf(windowUs, (seconds + 1) * 1_000_000L), job) ?: return null
        val tail = try {
            decodeMixWindow(sources, from, (durationUs - windowUs).coerceAtLeast(0), windowUs + 30_000, job)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        return chooseMix(tail, head, durationUs, seconds, crossMix, ::grid)
    }
}

@UnstableApi
internal fun chooseMix(
    tail: MixWindow?, head: MixWindow, durationUs: Long, seconds: Int, crossMix: Boolean,
    grid: (MixWindow) -> PulseGrid?,
): PreparedMix? {
    val matched = tail?.let { window ->
        if (kotlin.math.abs(window.startUs + window.durationUs - durationUs) > 60_000) return@let null
        val a = grid(window) ?: return@let null
        val b = grid(head) ?: return@let null
        val plan = planBeats(window, head, a, b)?.copy(endUs = durationUs) ?: return@let null
        renderMix(head, plan, a.beatUs, false)
    }
    return matched ?: fallbackMix(head, durationUs, seconds, crossMix)
}

@UnstableApi
internal fun fallbackMix(head: MixWindow, durationUs: Long, seconds: Int, crossMix: Boolean): PreparedMix? {
    val overlap = seconds * 1_000_000L
    if (overlap <= 0 || durationUs <= overlap * 2 || head.durationUs <= overlap + 100_000 || head.startUs > 20_000) return null
    return renderMix(head, BeatPlan(durationUs - overlap, head.startUs, durationUs, 1.0), 0.0, !crossMix)
}
