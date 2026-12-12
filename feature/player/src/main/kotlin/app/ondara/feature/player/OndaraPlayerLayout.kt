// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/player/BottomSheetPlayer.kt, PlayerHandle.kt y PlayerPageTransition.kt
package app.ondara.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.*
import kotlinx.coroutines.flow.Flow

@Composable
internal fun OndaraPlayerLayout(
    state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, position: Flow<Long>,
    onCollapse: () -> Unit, onNavigate: (Nav) -> Unit, lyrics: LyricsSlots, dragModifier: Modifier,
    artworkModifier: Modifier, titleModifier: Modifier, playModifier: Modifier,
    showBlur: Boolean = true, canvasEnabled: Boolean = false,
    /** Panel abierto («Letra», «Menú», «Cola»…; vacío si ninguno). Lo usa el tutorial para comprobar las tareas. */
    onPanel: (String) -> Unit = {},
) {
    val song = state.player.current ?: return
    val tone = rememberPlayerCoverColor(song.thumbnailUrl) ?: OndaraTheme.colors.background
    val base = remember(tone) { Color(ColorMath.darkenedForWhite(tone.toArgb(), .55f)) }
    var panel by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(panel) { onPanel(panel) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val video = state.showMusicVideo
    val showLine = song.canShowLyrics && state.settings.playerLyrics && !video
    val line = if (showLine) lyrics.syncedLine() else ""
    val reduced = OndaraTheme.motion.reduced
    var coverHeightPx by remember { mutableIntStateOf(0) }
    BackHandler(panel.isNotEmpty()) { panel = "" }
    Box(Modifier.fillMaxSize()) {
        OndaraPlayerBackdrop(song.thumbnailUrl, base, state.settings.blurDisabled || !showBlur, { coverHeightPx }, Modifier.matchParentSize())
        PlayerDetails(song, lyrics, { panel = "Letra" }, onNavigate,
            onPullDown = onCollapse.takeIf { panel.isEmpty() && !fullscreen }, actions = {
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
                Box(Modifier.fillMaxWidth().weight(.62f).onSizeChanged { coverHeightPx = it.height }) {
                    if (video) {
                        Box(
                            Modifier.fillMaxSize().statusBarsPadding().padding(top = 96.dp, bottom = 64.dp),
                            contentAlignment = Alignment.Center,
                        ) { VideoModeCard(state, onEvent, fullscreen, { fullscreen = true }) }
                    } else {
                        key(song.id) {
                            OndaraCover(state, base, onEvent, artworkModifier, showBlur, canvasEnabled) { onNavigate(Nav.PlayerSettings) }
                        }
                    }
                    Column(Modifier.align(Alignment.TopCenter).statusBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                        PlayerHandle("Minimizar reproductor", onCollapse, dragModifier)
                        VideoModeToggle(state, onEvent, Color.White)
                    }
                    OndaraSongInfo(state, onEvent, panel == "Menú", { panel = "Menú" }, { onNavigate(Nav.SignalPath) }, Modifier.align(Alignment.BottomCenter), titleModifier)
                }
                Column(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = 32.dp)) {
                    Progress(state.player, position, { onEvent(PlayerEvent.SeekFraction(it)) }, foreground = Color.White,
                        coverTrack = true, ghostLine = line.takeIf { showLine }, quality = state.streamInfo, onSignalPath = { onNavigate(Nav.SignalPath) })
                }
                Box(Modifier.fillMaxWidth().weight(.24f), contentAlignment = Alignment.Center) {
                    OndaraTransport(state.player, onEvent, playModifier)
                }
                if (song.canShowLyrics) OndaraLyricCard(line) { panel = "Letra" }
                OndaraNextSongFooter(state.player, { panel = "Cola" })
            }
        }
        if (panel == "Cola") QueuePanel(state.player, onEvent) { panel = "" }
        AnimatedVisibility(panel == "Letra" && song.canShowLyrics,
            enter = slideInVertically(if (reduced) snap() else spring(.90f, 680f)) { it },
            exit = slideOutVertically(if (reduced) snap() else spring(1f, 740f)) { it }) {
            Box(Modifier.fillMaxSize()) {
                PlayerLyricsOverlay(lyrics) { panel = "" }
                PlayerHandle("Minimizar letra", { panel = "" }, Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    .lyricsSwipe(true) { panel = "" })
            }
        }
        if (fullscreen) VideoFullscreen(state, onEvent) { fullscreen = false }
    }
    if (panel == "Menú") PlayerSongMenu(song, state.streamInfo, { panel = "" }, onNavigate, state.settings.playerLyrics,
        state.settings.autoMix, { onEvent(PlayerEvent.ToggleAutoMix) },
        onNotInterested = { onEvent(PlayerEvent.NotInterested) }) { onEvent(PlayerEvent.TogglePlayerLyrics) }
    if (panel == "Temporizador") PlayerTimer(state.player, onEvent) { panel = "" }
    if (panel == "Playlist") PlayerPlaylistPicker(song, { panel = "" }, onAdded = { panel = "" })
}

@Composable
private fun PlayerHandle(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduced = OndaraTheme.motion.reduced
    var idle by remember { mutableStateOf(false) }
    LaunchedEffect(pressed, reduced) {
        idle = false
        if (!pressed && !reduced) {
            kotlinx.coroutines.delay(4000)
            idle = true
        }
    }
    val bend = animateFloatAsState(if (pressed && !reduced) 1f else 0f, spring(.82f, 420f), label = "Tirador")
    val opacity = animateFloatAsState(if (idle) .15f else .6f, tween(if (idle) 900 else 220), label = "Opacidad")
    val color = animateColorAsState(if (OndaraTheme.artwork.top.luminance() > .5f) Color.Black else Color.White,
        if (reduced) snap() else tween(300), label = "Contraste del tirador")
    Canvas(modifier.size(150.dp, 48.dp).clickable(interactionSource = interaction, indication = null, onClick = onClick)
        .semantics { contentDescription = label }) {
        val progress = bend.value
        val half = (47.5f - 28f * progress).dp.toPx()
        val y = 10.dp.toPx()
        val tip = Offset(center.x, y + 10.dp.toPx() * progress)
        val ink = color.value.copy(alpha = opacity.value)
        drawLine(ink, Offset(center.x - half, y), tip, 5.dp.toPx(), StrokeCap.Round)
        drawLine(ink, tip, Offset(center.x + half, y), 5.dp.toPx(), StrokeCap.Round)
    }
}

internal fun Modifier.lyricsSwipe(open: Boolean, action: () -> Unit): Modifier = pointerInput(open, action) {
    var dy = 0f
    detectVerticalDragGestures(onDragStart = { dy = 0f }, onDragEnd = {
        if (changeLyricsPage(dy.toDp().value, open)) action()
    }) { change, delta -> change.consume(); dy += delta }
}
