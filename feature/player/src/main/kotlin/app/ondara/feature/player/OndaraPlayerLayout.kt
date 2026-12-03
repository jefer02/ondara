// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/BottomSheetPlayer.kt, PlayerHandle.kt y PlayerPageTransition.kt
package app.ondara.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.VideoModeState
import app.ondara.core.ui.*
import kotlinx.coroutines.flow.Flow

@Composable
internal fun OndaraPlayerLayout(
    state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, position: Flow<Long>,
    onCollapse: () -> Unit, onNavigate: (Nav) -> Unit, lyrics: LyricsSlots, dragModifier: Modifier,
) {
    val song = state.player.current ?: return
    val tone = rememberPlayerCoverColor(song.thumbnailUrl) ?: OndaraTheme.colors.background
    val base = remember(tone) { Color(ColorMath.darkenedForWhite(tone.toArgb(), .55f)) }
    var panel by rememberSaveable { mutableStateOf("") }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val video = state.videoMode.requested && state.videoMode !is VideoModeState.Unavailable
    val showLine = song.canShowLyrics && state.settings.playerLyrics && !video
    val line = if (showLine) lyrics.syncedLine() else ""
    val reduced = OndaraTheme.motion.reduced
    VideoModeLifecycle(onEvent)
    BackHandler(panel.isNotEmpty()) { panel = "" }
    Box(Modifier.fillMaxSize().background(base)) {
        PlayerDetails(song, lyrics, { panel = "Letra" }, onNavigate, actions = {
            PlayerBottomActions(song, { panel = it }, Color.White) { onNavigate(Nav.AudioEffects) }
            Row {
                OndaraIconButton(OndaraIcons.Shuffle, "Aleatorio", { onEvent(PlayerEvent.ToggleShuffle) },
                    tint = if (state.player.shuffle) OndaraTheme.colors.accent else Color.White)
                OndaraIconButton(OndaraIcons.Repeat, "Repetir", { onEvent(PlayerEvent.CycleRepeat) },
                    tint = if (state.player.repeatMode == app.ondara.core.model.RepeatMode.OFF) Color.White else OndaraTheme.colors.accent)
                OndaraIconButton(OndaraIcons.Add, "Agregar a playlist", { panel = "Playlist" }, tint = Color.White)
            }
        }) {
            Column(Modifier.fillMaxSize().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().weight(.62f)) {
                    val blur = OndaraTheme.blurEffects && !state.settings.blurDisabled
                    if (video) {
                        VideoModeCard(state, onEvent, fullscreen, { fullscreen = true }, Modifier.align(Alignment.Center))
                    } else {
                        val edit = { onNavigate(Nav.PlayerSettings) }
                        val events by rememberUpdatedState(onEvent)
                        Box(Modifier.fillMaxSize().semantics {
                            onLongClick("Ajustes del reproductor") { edit(); true }
                        }.pointerInput(edit) { detectTapGestures(onLongPress = { edit() }) }
                            .pointerInput(song.id, state.player.hasNext) {
                                var dx = 0f
                                detectHorizontalDragGestures(onDragStart = { dx = 0f }, onDragEnd = {
                                    coverSkip(dx, size.width, state.player.hasNext)?.let(events)
                                }) { change, delta -> change.consume(); dx += delta }
                            }) {
                            Artwork(song.thumbnailUrl, Modifier.fillMaxSize().then(if (blur) Modifier.progressiveBottomBlur() else Modifier),
                                RectangleShape, sizePx = 1080, contentDescription = "Portada de ${song.title}", playing = true)
                            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
                                0f to Color.Transparent, .55f to Color.Transparent, .84f to base.copy(alpha = .72f), 1f to base,
                            )))
                        }
                    }
                    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                        PlayerHandle("Minimizar reproductor", onCollapse, dragModifier)
                        VideoModeToggle(state, onEvent, Color.White)
                    }
                    OndaraSongInfo(state, onEvent, { panel = "Menú" }, { onNavigate(Nav.SignalPath) }, Modifier.align(Alignment.BottomCenter))
                }
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 32.dp)) {
                    if (showLine) GhostLyric(line)
                    Progress(state.player, position, { onEvent(PlayerEvent.SeekFraction(it)) }, foreground = Color.White,
                        quality = state.streamInfo, onSignalPath = { onNavigate(Nav.SignalPath) })
                }
                Box(Modifier.fillMaxWidth().weight(.24f), contentAlignment = Alignment.Center) {
                    OndaraTransport(state.player, onEvent)
                }
                if (song.canShowLyrics) OndaraLyricCard(line) { panel = "Letra" }
            }
        }
        if (panel == "Cola") QueuePanel(state.player, onEvent) { panel = "" }
        AnimatedVisibility(panel == "Letra" && song.canShowLyrics,
            enter = slideInVertically(if (reduced) snap() else spring(.82f, 230f)) { it },
            exit = slideOutVertically(if (reduced) snap() else spring(1f, 280f)) { it }) {
            Box(Modifier.fillMaxSize()) {
                PlayerLyricsOverlay(lyrics) { panel = "" }
                PlayerHandle("Minimizar letra", { panel = "" }, Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .lyricsSwipe(true) { panel = "" })
            }
        }
        if (fullscreen) VideoFullscreen(state, onEvent) { fullscreen = false }
    }
    if (panel == "Menú") PlayerSongMenu(song, state.streamInfo, { panel = "" }, onNavigate, state.settings.playerLyrics,
        onNotInterested = { onEvent(PlayerEvent.NotInterested) }) { onEvent(PlayerEvent.TogglePlayerLyrics) }
    if (panel == "Temporizador") PlayerTimer(state.player, onEvent) { panel = "" }
    if (panel == "Playlist") PlayerPlaylistPicker(song, { panel = "" }, onAdded = { panel = "" })
}

@Composable
private fun PlayerHandle(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier.size(150.dp, 48.dp).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.TopCenter) {
        Spacer(Modifier.padding(top = 7.5.dp).size(100.dp, 5.dp).background(Color.White.copy(alpha = .72f), CircleShape))
    }
}

internal fun Modifier.lyricsSwipe(open: Boolean, action: () -> Unit): Modifier = pointerInput(open, action) {
    var dy = 0f
    detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = {
        if (changeLyricsPage(dy.toDp().value, open)) action()
    }) { change, delta -> change.consume(); dy += delta }
}
