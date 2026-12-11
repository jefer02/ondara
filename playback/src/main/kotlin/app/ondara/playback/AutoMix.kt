package app.ondara.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * El auxiliar reproduce en silencio una copia sincronizada del final. Solo entonces toma el relevo
 * del audio saliente y el reproductor de la sesión abre la siguiente pista. Su precarga de playlist
 * es independiente del búfer que Player.totalBufferedDuration comunica para la pista actual.
 */
internal suspend fun runAutoMix(
    main: Player,
    tail: Player,
    current: MediaItem,
    duration: Long,
    cue: Long,
    outgoingGain: Float,
    sameTransition: () -> Boolean,
    allowMix: () -> Boolean,
    revision: () -> Long,
    setIncomingGain: (Float) -> Unit,
) {
    var start = maxOf(cue - 1200, main.currentPosition + 350)
    if (duration - start < 1000) return
    try {
        tail.pause()
        tail.volume = 0f
        tail.playbackParameters = main.playbackParameters
        tail.setMediaItem(current, start)
        tail.prepare()
        while (sameTransition() && tail.playerError == null) {
            val now = main.currentPosition
            if (now > cue + 200 || duration - now < 1000) return
            if (tail.playbackState == Player.STATE_READY && now >= start) {
                if (abs(tail.currentPosition - now) > 60) {
                    // El decodificador llegó tarde. Se alinea dentro del tramo ya cargado.
                    tail.pause()
                    start = now + 350
                    tail.seekTo(start)
                } else if (!tail.playWhenReady) {
                    tail.play()
                } else if (now >= cue && tail.isPlaying && tail.currentPosition > start &&
                    tail.bufferedPosition >= duration) {
                    break
                }
            }
            delay(16)
        }
        if (!sameTransition() || !tail.isPlaying || tail.playerError != null) return

        tail.volume = outgoingGain
        setIncomingGain(0f)
        main.seekToNextMediaItem()
        val afterSeek = revision()
        while (allowMix() && main.playWhenReady && revision() == afterSeek &&
            main.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE && tail.isPlaying) {
            val left = (duration - tail.currentPosition).coerceAtLeast(0)
            val played = main.currentPosition.coerceAtLeast(0)
            val t = played.toFloat() / (played + left).coerceAtLeast(1)
            val blend = t * t * (3f - 2f * t)
            setIncomingGain(Gain.fadeIn(blend))
            tail.volume = outgoingGain * Gain.fadeOut(blend)
            delay(16)
        }
    } finally {
        tail.stop()
        tail.clearMediaItems()
        setIncomingGain(1f)
    }
}
