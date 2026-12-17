package app.ondara.playback

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToLong
import kotlin.math.sin

/** Fundido de igual potencia. El reloj lo marca el audio que ya avanzó en la pista entrante. */
internal object AutomaticFade {
    const val DURATION_MS = 5_000L

    fun triggerAt(durationMs: Long, positionMs: Long): Long? =
        (durationMs - DURATION_MS).takeIf { durationMs > DURATION_MS && it > positionMs }

    fun incoming(elapsedMs: Long, duration: Long = DURATION_MS): Float = sin(angle(elapsedMs, duration)).toFloat()

    fun outgoing(elapsedMs: Long, duration: Long = DURATION_MS): Float =
        if (elapsedMs >= duration) 0f else cos(angle(elapsedMs, duration)).toFloat()

    private fun angle(elapsedMs: Long, duration: Long) = elapsedMs.coerceIn(0L, duration) * (PI / 2 / duration)
}

/** Coordina el segundo reproductor en el hilo principal y mantiene la rampa ligada al audio entrante. */
@UnstableApi
internal class AutomaticTransition(
    private val scope: CoroutineScope,
    private val current: () -> ExoPlayer?,
    private val enabled: () -> Boolean,
    private val seamlessAlbums: () -> Boolean,
    private val prepare: (ExoPlayer, Int) -> Incoming,
    private val promote: (ExoPlayer, Incoming) -> Unit,
    private val incomingGain: (Float) -> Unit,
    private val report: (Boolean) -> Unit,
) {
    class Incoming(val player: ExoPlayer, val takeOutput: () -> Unit)

    private var trigger: Job? = null
    private var ramp: Job? = null
    private var fading: ExoPlayer? = null
    private var outgoingIndex = C.INDEX_UNSET

    fun schedule() {
        trigger?.cancel()
        trigger = null
        val player = current() ?: return
        if (!enabled() || fading != null || !player.playWhenReady) return
        if (player.repeatMode == Player.REPEAT_MODE_ONE || !player.hasNextMediaItem()) return
        val next = player.getMediaItemAt(player.nextMediaItemIndex)
        val outgoing = player.currentMediaItem
        val at = AutomaticFade.triggerAt(player.duration, 0)
        if (at == null || (seamlessAlbums() && sameAlbum(outgoing, next))) return
        if (player.duration - player.currentPosition > MIN_OVERLAP_MS) {
            trigger = scope.launch { prepareAt(player, outgoing, next, at) }
        }
    }

    private suspend fun prepareAt(player: ExoPlayer, outgoing: MediaItem?, next: MediaItem, cueMs: Long) {
        val untilPrepare = (cueMs - PREPARE_LEAD_MS - player.currentPosition) / player.playbackParameters.speed.toDouble()
        delay(untilPrepare.roundToLong().coerceAtLeast(0))
        val index = player.nextMediaItemIndex
        fun eligible() = current() === player && player.isPlaying && enabled() &&
            player.currentMediaItem == outgoing && index != C.INDEX_UNSET &&
            player.nextMediaItemIndex == index && player.getMediaItemAt(index) == next

        if (!eligible()) return
        val candidate = prepare(player, index)
        var promoted = false
        try {
            while (eligible()) {
                val remaining = player.duration - player.currentPosition
                if (remaining <= MIN_OVERLAP_MS || candidate.player.playerError != null) return
                if (player.currentPosition >= cueMs && candidate.player.playbackState == Player.STATE_READY) {
                    val window = minOf(AutomaticFade.DURATION_MS, candidate.player.duration - MIN_OVERLAP_MS)
                    if (window < MIN_OVERLAP_MS) return
                    if (remaining <= window) {
                        promoted = true
                        trigger = null
                        start(player, candidate, remaining)
                        return
                    }
                }
                delay(16)
            }
        } finally {
            if (!promoted) candidate.player.release()
        }
    }

    private fun sameAlbum(outgoing: MediaItem?, next: MediaItem): Boolean {
        val album = outgoing?.mediaMetadata?.albumTitle?.toString() ?: return false
        return album == next.mediaMetadata.albumTitle?.toString()
    }

    fun follow(play: Boolean) {
        val outgoing = fading ?: return
        if (!play) outgoing.pause()
        else if (outgoing.currentMediaItemIndex == outgoingIndex && outgoing.duration > 0 &&
            outgoing.currentPosition < outgoing.duration - 250) outgoing.play()
    }

    fun cancel() {
        trigger?.cancel()
        trigger = null
        finish()
    }

    fun finish() {
        val outgoing = fading ?: return
        fading = null
        ramp?.cancel()
        ramp = null
        incomingGain(1f)
        outgoing.release()
        report(false)
    }

    private fun start(outgoing: ExoPlayer, incoming: Incoming, overlap: Long) {
        val volume = outgoing.volume
        fading = outgoing
        outgoingIndex = outgoing.currentMediaItemIndex
        val incomingStartMs = incoming.player.currentPosition
        promote(outgoing, incoming)
        val next = incoming.player
        ramp = scope.launch {
            if (awaitPlayback(next)) crossfade(outgoing, next, volume, overlap, incomingStartMs)
            ramp = null
            finish()
            schedule()
        }
    }

    /** El tiempo de pausa explícita no agota la espera de salida del reproductor entrante. */
    private suspend fun awaitPlayback(player: ExoPlayer): Boolean {
        var remaining = 12_000L
        while (!player.isPlaying) {
            if (player.playerError != null || player.playbackState == Player.STATE_ENDED || remaining <= 0) return false
            val requested = player.playWhenReady
            delay(16)
            if (requested && player.playWhenReady) remaining -= 16
        }
        return true
    }

    private suspend fun crossfade(outgoing: ExoPlayer, next: ExoPlayer, volume: Float, overlap: Long, startMs: Long) {
        report(true)
        var previous = next.currentPosition
        var heard = (previous - startMs).coerceAtLeast(0)
        val index = next.currentMediaItemIndex
        var clock = SystemClock.elapsedRealtime()
        while (heard < overlap && next.currentMediaItemIndex == index && next.playbackState != Player.STATE_ENDED && next.playerError == null) {
            delay(16)
            val position = next.currentPosition
            val now = SystemClock.elapsedRealtime()
            val moved = position - previous
            val wall = now - clock
            val expected = (wall * next.playbackParameters.speed).toLong()
            heard += when {
                moved in 0..(expected + 250) -> moved
                next.isPlaying -> expected
                else -> 0L
            }
            clock = now
            previous = position
            incomingGain(AutomaticFade.incoming(heard, overlap))
            outgoing.volume = volume * AutomaticFade.outgoing(heard, overlap)
        }
    }

    private companion object {
        const val PREPARE_LEAD_MS = 2_000L
        const val MIN_OVERLAP_MS = 500L
    }
}

@UnstableApi
internal fun copyShuffle(from: ExoPlayer, to: ExoPlayer, size: Int) {
    if (!from.shuffleModeEnabled) return
    val timeline = from.currentTimeline
    val order = IntArray(size)
    var next = timeline.getFirstWindowIndex(true)
    for (position in order.indices) {
        if (next == C.INDEX_UNSET) return
        order[position] = next
        next = timeline.getNextWindowIndex(next, Player.REPEAT_MODE_OFF, true)
    }
    to.setShuffleOrder(DefaultShuffleOrder(order, 0L))
    to.shuffleModeEnabled = true
}
