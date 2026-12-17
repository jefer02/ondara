// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/flagship/TransportIcons.kt, SongInfoRow.kt, StreamFormatBadge.kt, PlayerControls.kt, MiniLyricsTicker.kt y PlayerBottomCardStack.kt
package app.ondara.feature.player

import app.ondara.core.designsystem.component.likeBurst
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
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
    state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, menuOpen: Boolean, onMenu: () -> Unit, onSignal: () -> Unit, modifier: Modifier, titleModifier: Modifier,
) {
    val song = state.player.current ?: return
    val marquee = if (OndaraTheme.motion.reduced) Modifier else Modifier.basicMarquee(iterations = 1, initialDelayMillis = 3000, velocity = 30.dp)
    Row(modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 22.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(song.title, Modifier.weight(1f, fill = false).then(titleModifier).then(marquee), maxLines = 1, color = Color.White,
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
            if (state.favorite) "Quitar de Tus me gusta" else "Añadir a Tus me gusta", { onEvent(PlayerEvent.ToggleFavorite) },
            tint = Color.White.copy(alpha = if (state.favorite) 1f else .85f), size = 18.dp, containerSize = 34.dp, container = Color.White.copy(alpha = if (state.favorite) .3f else .15f),
            glyphModifier = Modifier.likeBurst(state.favorite, Color.White, state.favoriteSongId))
        val reduced = OndaraTheme.motion.reduced
        val turn = animateFloatAsState(if (menuOpen) 1f else 0f, if (reduced) snap() else spring(.55f, 380f), label = "Opciones")
        val background = animateColorAsState(Color.White.copy(alpha = if (menuOpen) .32f else .15f),
            if (reduced) snap() else androidx.compose.animation.core.tween(280), label = "Fondo de opciones")
        val tint = animateColorAsState(Color.White.copy(alpha = if (menuOpen) 1f else .9f),
            if (reduced) snap() else androidx.compose.animation.core.tween(280), label = "Chevron")
        OndaraIconButton(OndaraIcons.ChevronDown, "Más opciones", onMenu, Modifier.graphicsLayer {
            rotationZ = turn.value * 180f
            scaleX = 1f - turn.value * .14f
            scaleY = scaleX
        }, tint = tint.value, size = 18.dp, containerSize = 34.dp, container = background.value)
    }
}

@Composable
internal fun OndaraTransport(player: PlayerState, onEvent: (PlayerEvent) -> Unit, playModifier: Modifier) {
    BoxWithConstraints(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
        val side = (maxWidth * .08f).coerceIn(8.dp, 32.dp)
        val available = maxWidth - side * 2
        val gap = (available * .08f).coerceIn(8.dp, 40.dp)
        val button = minOf((available * .24f).coerceIn(48.dp, 96.dp), (available - gap * 2) / 3)
            .coerceAtLeast(48.dp)
        val motion = OndaraTheme.motion
        val squash = remember { androidx.compose.animation.core.Animatable(1f) }
        val playing = player.isPlayingOrBuffering
        var showsPause by remember { mutableStateOf(playing) }
        LaunchedEffect(playing, motion.reduced) {
            if (motion.reduced) {
                showsPause = playing
                squash.snapTo(1f)
            } else if (showsPause != playing || squash.value != 1f) {
                squash.animateTo(.5f, androidx.compose.animation.core.tween(110, easing = androidx.compose.animation.core.FastOutLinearInEasing))
                showsPause = playing
                squash.animateTo(1f, spring(.34f, 420f))
            }
        }
        CompositionLocalProvider(LocalOndaraMotion provides motion.transportPress()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = side), horizontalArrangement = Arrangement.spacedBy(gap, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                OndaraIconButton(OndaraIcons.Previous, "Anterior", { onEvent(PlayerEvent.Previous) },
                    Modifier.size(button), tint = Color.White, size = button * .73f)
                OndaraIconButton(if (showsPause) OndaraIcons.Pause else OndaraIcons.Play, if (playing) "Pausar" else "Reproducir",
                    { onEvent(PlayerEvent.TogglePlay) }, playModifier.size(button), tint = Color.White, size = button * .73f, haptic = true,
                    glyphModifier = Modifier.graphicsLayer { scaleX = squash.value; scaleY = squash.value })
                OndaraIconButton(OndaraIcons.Next, "Siguiente", { onEvent(PlayerEvent.Next) }, Modifier.size(button),
                    tint = Color.White, size = button * .73f, enabled = player.canSkipNext)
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
