// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/SongCarousel.kt, BottomSheetPlayer.kt y StreamFormatBadge.kt
package app.ondara.feature.player

import app.ondara.core.model.AudioQualityInfo
import java.util.Locale

internal fun coverSkip(distance: Float, width: Int, hasNext: Boolean): PlayerEvent? = when {
    width <= 0 -> null
    distance <= -width * .5f && hasNext -> PlayerEvent.Next
    distance >= width * .5f -> PlayerEvent.Previous
    else -> null
}

internal fun changeLyricsPage(distanceDp: Float, open: Boolean): Boolean =
    if (open) distanceDp >= 40f else distanceDp <= -40f

internal fun codecLabel(info: AudioQualityInfo?): String? =
    info?.codec?.trim()?.takeIf { it.isNotEmpty() }?.uppercase(Locale.ROOT)
