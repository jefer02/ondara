// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/SongInfoRow.kt, StreamFormatBadge.kt, PlayerControls.kt, MiniLyricsTicker.kt y PlayerBottomCardStack.kt
package app.ondara.feature.player

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.LocalOndaraMotion
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PlayerState

@Composable
internal fun OndaraSongInfo(
    state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, onMenu: () -> Unit, onSignal: () -> Unit, modifier: Modifier,
) {
    val song = state.player.current ?: return
    val marquee = if (OndaraTheme.motion.reduced) Modifier else Modifier.basicMarquee(iterations = 1, initialDelayMillis = 3000, velocity = 30.dp)
    Row(modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(song.title, Modifier.weight(1f, fill = false).then(marquee), maxLines = 1, color = Color.White,
                    style = OndaraTheme.type.title.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold))
                codecLabel(state.streamInfo)?.let { label ->
                    Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(onClick = onSignal)
                        .semantics { contentDescription = "Ruta de la señal, $label" }, contentAlignment = Alignment.Center) {
                        val height = 20.dp
                        val color = Color.White.copy(alpha = .55f)
                        Box(Modifier.height(height).border(height * .0625f, color, RoundedCornerShape(height * .31f))
                            .padding(horizontal = height * .29f), contentAlignment = Alignment.Center) {
                            val font = with(LocalDensity.current) { (height * .5f).toSp() }
                            Text(label, maxLines = 1, style = OndaraTheme.type.label.copy(fontSize = font, lineHeight = font, letterSpacing = 0.sp), color = color)
                        }
                    }
                }
            }
            Text(song.artistLine, marquee, maxLines = 1, style = OndaraTheme.type.body.copy(fontSize = 16.sp, lineHeight = 24.sp),
                color = Color.White.copy(alpha = .7f))
        }
        if (!song.isLocal) OndaraIconButton(if (state.favorite) OndaraIcons.HeartFilled else OndaraIcons.Heart,
            if (state.favorite) "Quitar de favoritos" else "Añadir a favoritos", { onEvent(PlayerEvent.ToggleFavorite) },
            tint = Color.White.copy(alpha = if (state.favorite) 1f else .85f), size = 18.dp, containerSize = 34.dp, container = Color.White.copy(alpha = if (state.favorite) .3f else .15f))
        OndaraIconButton(OndaraIcons.ChevronDown, "Más opciones", onMenu, tint = Color.White.copy(alpha = .9f),
            size = 18.dp, containerSize = 34.dp, container = Color.White.copy(alpha = .15f))
    }
}

@Composable
internal fun OndaraTransport(player: PlayerState, onEvent: (PlayerEvent) -> Unit) {
    BoxWithConstraints(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 32.dp)) {
        val button = (maxWidth * .21f).coerceIn(64.dp, 96.dp)
        val gap = (maxWidth * .09f).coerceIn(22.dp, 40.dp)
        val motion = OndaraTheme.motion
        CompositionLocalProvider(LocalOndaraMotion provides motion.copy(pressScale = if (motion.reduced) 1f else .86f, pressDamping = .54f, pressStiffness = 720f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                OndaraIconButton(OndaraIcons.Previous, "Anterior", { onEvent(PlayerEvent.Previous) },
                    Modifier.size(button), tint = Color.White, size = button * .73f)
                OndaraIconButton(if (player.isPlaying) OndaraIcons.Pause else OndaraIcons.Play, if (player.isPlaying) "Pausar" else "Reproducir",
                    { onEvent(PlayerEvent.TogglePlay) }, Modifier.size(button), tint = Color.White, size = button * .73f, haptic = true)
                OndaraIconButton(OndaraIcons.Next, "Siguiente", { onEvent(PlayerEvent.Next) }, Modifier.size(button),
                    tint = Color.White, size = button * .73f, enabled = player.hasNext)
            }
        }
    }
}

@Composable
internal fun GhostLyric(line: String) {
    Box(Modifier.fillMaxWidth().height(17.dp).clipToBounds()) {
        Text(line, color = Color.White.copy(alpha = .38f), style = OndaraTheme.type.caption.copy(fontSize = 13.sp, lineHeight = 17.sp), maxLines = 1)
    }
}

@Composable
internal fun OndaraLyricCard(line: String, onOpen: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 26.dp)
        .height(48.dp).lyricsSwipe(false, onOpen).clickable(onClick = onOpen)
        .semantics { contentDescription = "Abrir letra" }, contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxWidth().height(46.dp).background(Color.White.copy(alpha = .025f), shape)
            .border(1.15.dp, Color.White.copy(alpha = .08f), shape).padding(horizontal = 18.dp).clipToBounds(),
            contentAlignment = Alignment.CenterStart) {
            val label = line.ifBlank { "Letra" }
            val style = OndaraTheme.type.bodyStrong.copy(fontSize = 17.sp, lineHeight = 22.sp)
            if (OndaraTheme.motion.reduced) Text(label, style = style, color = Color.White, maxLines = 1)
            else AnimatedContent(label, transitionSpec = {
                (slideInVertically(spring(.86f, Spring.StiffnessLow)) { it } + fadeIn()) togetherWith
                    (slideOutVertically(spring(.86f, Spring.StiffnessLow)) { -it } + fadeOut())
            }, label = "Verso") { Text(it, style = style, color = Color.White, maxLines = 1) }
        }
    }
}
