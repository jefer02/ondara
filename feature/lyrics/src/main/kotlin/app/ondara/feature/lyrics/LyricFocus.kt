package app.ondara.feature.lyrics

import app.ondara.core.designsystem.theme.LyricsMotion

internal data class LyricFocus(val active: Boolean, val alpha: Float, val scale: Float, val blur: Float)

/** O(1). El foco decae por distancia, y la última intensidad se mantiene en toda la lista. */
internal fun lyricFocus(index: Int, current: Int): LyricFocus {
    val distance = kotlin.math.abs(index - current)
    return when (distance) {
        0 -> LyricFocus(true, 1f, 1.06f, 0f)
        1 -> LyricFocus(false, .59f, .98f, LyricsMotion.nearBlurPx)
        2 -> LyricFocus(false, .44f, .96f, 8f)
        else -> LyricFocus(false, .35f, .94f, LyricsMotion.farBlurPx)
    }
}

/** O(1). Antes del primer verso se mantiene el comienzo de la lista. */
internal fun lyricScrollTarget(active: Int, lineCount: Int): Int =
    active.coerceIn(0, (lineCount - 1).coerceAtLeast(0))

/** O(1). Acerca los saltos largos para animar solo las últimas filas. */
internal fun lyricStagingRow(first: Int, target: Int, lineCount: Int): Int? {
    val distance = target - first
    if (kotlin.math.abs(distance) <= 8) return null
    return lyricScrollTarget(target + if (distance > 0) -4 else 4, lineCount)
}
