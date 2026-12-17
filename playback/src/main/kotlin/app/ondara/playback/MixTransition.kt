package app.ondara.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import app.ondara.core.domain.audio.OverlapPolicy
import kotlinx.coroutines.Job

internal data class MixPair(val from: Any, val to: Any, val durationUs: Long = 0L)
internal data class ArmedMix(val pair: MixPair, val audio: PreparedMix)

/** Publicación atómica entre el controlador de la sesión y el hilo del renderer. */
internal class MixTransition {
    data class Selection(val pair: MixPair? = null, val armed: ArmedMix? = null)

    @Volatile var selection = Selection()
        private set

    fun select(next: MixPair?, force: Boolean = false): Boolean {
        if (!force && selection.pair == next) return false
        selection = Selection(next)
        return true
    }

    fun publish(candidate: MixPair, pcm: PreparedMix) {
        if (candidate === selection.pair) selection = selection.copy(armed = ArmedMix(candidate, pcm))
    }

    fun clear() {
        selection = Selection()
    }
}

/** Prepara solo el inicio de la pista entrante, sin inspeccionar género, tempo ni energía. */
@UnstableApi
internal fun prepareOverlap(
    sources: DataSource.Factory, next: MediaItem, durationUs: Long, seconds: Int,
    equalPower: Boolean, job: Job,
): PreparedMix? {
    val windowUs = (seconds.coerceIn(1, 12) + 1) * 1_000_000L
    val head = decodeMixWindow(sources, next, windowUs, job) ?: return null
    return prepareFade(head, durationUs, seconds, equalPower)
}

internal fun prepareFade(
    head: MixWindow, durationUs: Long, seconds: Int, equalPower: Boolean,
): PreparedMix? {
    if (head.startUs > 20_000) return null
    val overlap = OverlapPolicy.durationUs(seconds, durationUs, head.durationUs)
    return overlap?.let {
        PreparedMix(durationUs - it, durationUs, head, equalPower)
    }
}

@UnstableApi
internal fun findMixPair(player: ExoPlayer, nextIndex: Int): MixPair? {
    val timeline = player.currentTimeline
    val window = Timeline.Window()
    fun uid(index: Int): Any? {
        val item = timeline.getWindow(index, window)
        if (item.firstPeriodIndex != item.lastPeriodIndex || item.positionInFirstPeriodUs != 0L) return null
        return timeline.getUidOfPeriod(item.firstPeriodIndex)
    }
    val from = uid(player.currentMediaItemIndex) ?: return null
    val durationUs = window.durationUs
    val to = uid(nextIndex) ?: return null
    return if (from == to || durationUs <= 0L) null else MixPair(from, to, durationUs)
}
