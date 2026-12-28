// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/MorphingCover.kt, ui/player/SongCarousel.kt y ui/player/styles/ModuleMiniPlayer.kt
package app.ondara.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.OndaraChromeSurface
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import kotlin.math.abs
import kotlin.math.exp

val OndaraMiniHeight = 64.dp

internal fun miniSubtitle(artist: String, album: String?) =
    listOfNotNull(artist, album).filter(String::isNotBlank).joinToString(" — ")

@Composable
internal fun OndaraMiniPlayer(
    player: PlayerState, onToggle: () -> Unit, onNext: () -> Unit, onExpand: () -> Unit,
    modifier: Modifier, artworkModifier: Modifier, titleModifier: Modifier, playModifier: Modifier,
) {
    val song = player.current ?: return
    val reduced = OndaraTheme.motion.reduced
    var last by remember { mutableStateOf(song to player.currentIndex) }
    // Conserva el origen hasta que acaba el desplazamiento, incluso si llegan metadatos nuevos.
    var outgoing by remember(song.id, reduced) { mutableStateOf(last.first.takeIf { !reduced && it.id != song.id }) }
    val direction = remember(song.id) { if (player.currentIndex < last.second) -1 else 1 }
    SideEffect { last = song to player.currentIndex }
    val remaining = remember(song.id, reduced) { mutableFloatStateOf(if (outgoing == null) 0f else 1f) }
    LaunchedEffect(song.id, reduced) {
        if (outgoing == null) return@LaunchedEffect
        var elapsed = 0f
        var previous = withFrameNanos { it }
        while (remaining.floatValue > 0.0005f) {
            withFrameNanos { now ->
                elapsed += (now - previous).coerceIn(0L, 25_000_000L) / 1e9f
                previous = now
                val t = 18f * elapsed
                remaining.floatValue = (1f + t) * exp(-t)
            }
        }
        remaining.floatValue = 0f
        outgoing = null
    }
    val offset = { remaining.floatValue * direction }
    OndaraChromeSurface(modifier.fillMaxWidth().height(OndaraMiniHeight)
        .pressable(onClickLabel = "Abrir reproductor", onClick = onExpand),
        shape = RoundedCornerShape(20.dp)) {
        Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).then(artworkModifier).clip(RoundedCornerShape(6.dp))) {
                outgoing?.let { CoverSlot(it) { offset() - direction } }
                CoverSlot(song, offset)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).then(titleModifier).clipToBounds(), contentAlignment = Alignment.CenterStart) {
                outgoing?.let { SongLines(it) { offset() - direction } }
                SongLines(song, offset)
            }
            Spacer(Modifier.width(4.dp))
            DevicesButton(size = 19.dp)
            MiniPlayButton(player.isPlayingOrBuffering, onToggle, playModifier)
            OndaraIconButton(OndaraIcons.Next, "Siguiente", onNext, size = 19.dp, enabled = player.canSkipNext, haptic = true)
        }
    }
}

@Composable
private fun MiniPlayButton(playing: Boolean, toggle: () -> Unit, modifier: Modifier) {
    val reduced = OndaraTheme.motion.reduced
    var pause by remember { mutableStateOf(playing) }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(playing, reduced) {
        if (reduced) {
            pause = playing
            scale.snapTo(1f)
        } else if (pause != playing || scale.value != 1f) {
            scale.animateTo(0.5f, tween(110, easing = FastOutLinearInEasing))
            pause = playing
            scale.animateTo(1f, spring(dampingRatio = 0.34f, stiffness = 420f))
        }
    }
    OndaraIconButton(if (pause) OndaraIcons.Pause else OndaraIcons.Play,
        if (playing) "Pausar" else "Reproducir", toggle, modifier, haptic = true,
        size = 32.dp, glyphModifier = Modifier.graphicsLayer { scaleX = scale.value; scaleY = scale.value })
}

@Composable
private fun CoverSlot(song: Song, offset: () -> Float) {
    Artwork(song.thumbnailUrl, Modifier.fillMaxSize().graphicsLayer { translationX = size.width * offset() },
        shape = RectangleShape, playing = true, sizePx = 544)
}

@Composable
private fun SongLines(song: Song, offset: () -> Float) {
    Column(Modifier.fillMaxWidth().graphicsLayer {
        val position = offset()
        translationX = position * size.width * 0.75f
        alpha = (1f - abs(position) * 1.5f).coerceIn(0f, 1f)
    }) {
        Text(song.title, style = OndaraTheme.type.miniTitle, maxLines = 1)
        val device = LocalPlaybackDevice.current
        val subtitle = miniSubtitle(song.artistLine, song.album?.title)
        // Con la música en otro aparato, la segunda línea dice dónde suena (como Spotify).
        if (device != null) {
            PlaybackDeviceLabel(device, compact = true)
        } else if (subtitle.isNotBlank()) {
            Text(subtitle, style = OndaraTheme.type.miniSubtitle, color = OndaraTheme.colors.onMuted, maxLines = 1)
        }
    }
}
