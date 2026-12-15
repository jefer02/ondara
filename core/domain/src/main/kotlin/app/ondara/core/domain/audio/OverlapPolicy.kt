package app.ondara.core.domain.audio

/** Decide y acota un fundido en O(1). Una ventana insuficiente conserva el avance gapless. */
object OverlapPolicy {
    fun allows(cleanOutput: Boolean, repeatOne: Boolean, skipSilence: Boolean, rate: Float, pitch: Float): Boolean =
        !cleanOutput && !repeatOne && !skipSilence && rate == 1f && pitch == 1f

    fun durationUs(requestedSeconds: Int, outgoingUs: Long, incomingUs: Long): Long? =
        minOf(requestedSeconds.coerceIn(0, 12) * 1_000_000L, outgoingUs / 2, (incomingUs - 100_000L).coerceAtLeast(0))
            .takeIf { it >= 500_000L }
}
