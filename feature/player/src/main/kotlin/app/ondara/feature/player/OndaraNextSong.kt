package app.ondara.feature.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PlayerState
import app.ondara.core.model.RepeatMode
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork

/** Lo que sonará al terminar la canción actual, con la etiqueta que lo explica. */
internal data class UpNext(val song: Song, val label: String)

/**
 * Canción que sigue según la cola real. El aleatorio ya reordena `queue` (QueueShuffler), así que
 * basta mirar la posición siguiente; «Repetir una» vuelve a la actual y «Repetir todo» da la vuelta.
 * `null` si la cola termina aquí. O(1).
 */
internal fun upNext(player: PlayerState): UpNext? {
    val current = player.current ?: return null
    return when {
        player.repeatMode == RepeatMode.ONE -> UpNext(current, "Se repite")
        player.hasNext -> UpNext(player.queue[player.currentIndex + 1], "Siguiente canción")
        player.repeatMode == RepeatMode.ALL -> UpNext(player.queue.first(), "Vuelve al inicio")
        else -> null
    }
}

/** Franja inferior «Siguiente canción»: portada, título y artista reales; tocarla abre la cola. */
@Composable
internal fun OndaraNextSongFooter(player: PlayerState, onOpenQueue: () -> Unit, modifier: Modifier = Modifier) {
    val next = upNext(player) ?: return
    val shape = RoundedCornerShape(20.dp)
    val reduced = OndaraTheme.motion.reduced
    val description = "${next.label}: ${next.song.title}, ${next.song.artistLine}. Abrir cola"
    Row(
        modifier.widthIn(max = 600.dp).fillMaxWidth().padding(start = 26.dp, end = 26.dp, top = 8.dp, bottom = 12.dp)
            .height(60.dp).background(Color.White.copy(alpha = .05f), shape)
            .border(1.dp, Color.White.copy(alpha = .08f), shape)
            .clickable(onClick = onOpenQueue)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick("Abrir cola") { onOpenQueue(); true }
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedContent(next, transitionSpec = {
            if (reduced) fadeIn(snap()) togetherWith fadeOut(snap()) else fadeIn() togetherWith fadeOut()
        }, label = "Siguiente canción",
            contentKey = { it.song.id + it.label }, modifier = Modifier.weight(1f)) { item ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Artwork(item.song.thumbnailUrl, Modifier.size(42.dp), RoundedCornerShape(10.dp), sizePx = 120)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(item.label, color = Color.White.copy(alpha = .75f), maxLines = 1,
                        style = OndaraTheme.type.caption.copy(fontSize = 10.sp, lineHeight = 13.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold))
                    Text(item.song.title, color = Color.White, maxLines = 1,
                        style = OndaraTheme.type.bodyStrong.copy(fontSize = 15.sp, lineHeight = 19.sp))
                    Text(item.song.artistLine, color = Color.White.copy(alpha = .62f), maxLines = 1,
                        style = OndaraTheme.type.caption.copy(fontSize = 12.sp, lineHeight = 15.sp))
                }
            }
        }
        Icon(OndaraIcons.Queue, null, tint = Color.White.copy(alpha = .7f), size = 20.dp, modifier = Modifier.padding(horizontal = 6.dp))
    }
}
