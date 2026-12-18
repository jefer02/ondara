package app.ondara.feature.player

import app.ondara.core.designsystem.component.likeBurst
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.progressiveBottomBlur
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.*
import kotlinx.coroutines.flow.Flow

@OptIn(ExperimentalSharedTransitionApi::class)
@Suppress("ModifierParameter")
@Composable
internal fun CinematicPlayerLayout(
    state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, positionFlow: Flow<Long>,
    onCollapse: () -> Unit, onNavigate: (Nav) -> Unit, lyrics: LyricsSlots,
    sharedScope: SharedTransitionScope, visibilityScope: AnimatedVisibilityScope, dragModifier: Modifier,
    canvasEnabled: Boolean,
) {
    val song = state.player.current ?: return
    val colors = OndaraTheme.colors
    val foreground = if (colors.isDark) Color.White else Color.Black
    val spacing = OndaraTheme.spacing
    var panel by remember { mutableStateOf("") }
    var videoFullscreen by rememberSaveable { mutableStateOf(false) }
    var added by remember(song.id) { mutableStateOf(false) }
    var wave by remember { mutableStateOf(0L to 0L) }
    val haptics = rememberHaptics()
    val gestures = rememberUpdatedState(onEvent)
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() } < spacing.touch * 10
    BackHandler(panel.isNotEmpty()) { panel = "" }
    val covered = panel == "Cola" || panel == "Letra"
    LaunchedEffect(covered) { onEvent(PlayerEvent.CanvasCovered(covered)) }
    Box(Modifier.fillMaxSize().background(colors.background).pointerInput(Unit) {
        detectTapGestures(onDoubleTap = {
            val delta = doubleTapDelta(it.x, size.width.toFloat())
            gestures.value(PlayerEvent.SeekBy(delta)); wave = System.nanoTime() to delta
        })
    }) {
        val videoMode = state.showMusicVideo
        Box(Modifier.fillMaxSize().progressiveBottomBlur()) {
            // En modo vídeo el clip de fondo se retira: el vídeo vive en su cuadro y detrás solo queda la
            // portada desenfocada y oscurecida (dos vídeos a la vez distraían).
            if (videoMode) VideoModeBackdrop(song.thumbnailUrl) else CanvasBackground(
                state.canvas, state.canvasSurfaces, song.thumbnailUrl,
                { slot, surface -> onEvent(PlayerEvent.CanvasSurface(slot, surface)) },
                canvasEnabled,
                Modifier.fillMaxSize(),
                dither = OndaraTheme.spec.ditherArtwork && state.settings.ditherVideo,
            )
        }
        Box(Modifier.fillMaxSize()) {
            CinematicScrim(compact)
            SeekWaves(wave, foreground)
        }
        PlayerDetails(song, lyrics, { panel = "Letra" }, onNavigate,
            onPullDown = onCollapse.takeIf { panel.isEmpty() && !videoFullscreen },
        ) {
            Column(Modifier.fillMaxSize()
                .statusBarsPadding().navigationBarsPadding().padding(horizontal = spacing.screen)) {
                Row(Modifier.fillMaxWidth().then(dragModifier), verticalAlignment = Alignment.CenterVertically) {
                    OndaraIconButton(OndaraIcons.ChevronDown, "Minimizar reproductor", onCollapse, tint = foreground)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(state.player.context?.let { "Reproduciendo desde ${it.type}" } ?: "Reproduciendo",
                            style = headerStyle(OndaraTheme.type.caption), color = foreground, maxLines = 1)
                        PlayerSingleLine(state.player.context?.title ?: song.album?.title.orEmpty(),
                            headerStyle(OndaraTheme.type.bodyStrong), foreground, centered = true)
                        VideoModeToggle(state, onEvent, foreground)
                    }
                    OndaraIconButton(OndaraIcons.More, "Más opciones", { panel = "Menú" }, tint = foreground)
                }
                // Modo vídeo: el clip va en un cuadro 16:9 centrado en el hueco libre entre el encabezado y los
                // controles (ampliable a pantalla completa).
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (videoMode) VideoModeCard(state, onEvent, videoFullscreen, { videoFullscreen = true })
                }
                if (!compact && song.canShowLyrics && !videoMode && state.settings.playerLyrics) {
                    CinematicLyricBox(lyrics.currentLine, foreground)
                }
                Row(Modifier.fillMaxWidth().padding(top = spacing.md), verticalAlignment = Alignment.CenterVertically) {
                    with(sharedScope) {
                        PlayerMetadata(song, Modifier.weight(1f).padding(end = spacing.md)
                            .playerSharedBounds(this, KEY_TITLE, visibilityScope), foreground)
                    }
                    if (!song.isLocal) OndaraIconButton(
                        if (state.favorite) OndaraIcons.HeartFilled else OndaraIcons.Heart,
                        if (state.favorite) "Quitar de Tus me gusta" else "Añadir a Tus me gusta",
                        { onEvent(PlayerEvent.ToggleFavorite) },
                        tint = if (state.favorite) colors.accent else foreground,
                        haptic = true,
                        glyphModifier = Modifier.likeBurst(state.favorite, colors.accent, state.favoriteSongId),
                    )
                    OndaraIconButton(if (added) OndaraIcons.Check else OndaraIcons.Add,
                        "Agregar a playlist", { panel = "Playlist" }, tint = foreground)
                }
                Progress(state.player, positionFlow, { onEvent(PlayerEvent.SeekFraction(it)) }, foreground = foreground, quality = state.streamInfo, onSignalPath = { onNavigate(Nav.SignalPath) })
                with(sharedScope) {
                    PlayerTransport(state.player, onEvent,
                        Modifier.playerSharedBounds(this, KEY_PLAY, visibilityScope), foreground)
                }
                if (!compact) PlayerScrollHint(foreground)
                PlayerBottomActions(
                    song, { panel = it }, foreground,
                    onLyrics = if (song.canShowLyrics) ({ panel = "Letra" }) else null,
                ) { onNavigate(Nav.AudioEffects) }
                Spacer(Modifier.height(spacing.lg))
            }
        }
        if (videoFullscreen) VideoFullscreen(state, onEvent) { videoFullscreen = false }
        PlayerPanelOverlay(panel == "Cola") { QueuePanel(state.player, onEvent) { panel = "" } }
        PlayerLyricsOverlay(panel == "Letra" && song.canShowLyrics, lyrics) { panel = "" }
    }
    if (panel == "Temporizador") PlayerTimer(state.player, onEvent) { panel = "" }
    if (panel == "Menú") PlayerSongMenu(song, state.streamInfo, { panel = "" }, onNavigate, state.settings.playerLyrics,
        onNotInterested = { onEvent(PlayerEvent.NotInterested) }) { onEvent(PlayerEvent.TogglePlayerLyrics) }
    if (panel == "Playlist") PlayerPlaylistPicker(song, { panel = "" }, onAdded = { added = true; haptics.confirm(); panel = "" })
}

/**
 * En los temas claros el encabezado (texto negro) va casi sin velo sobre el clip: un halo blanco difuso lo
 * separa de los fotogramas oscuros sin blanquear la imagen. En oscuro el velo negro ya da el contraste.
 */
@Composable
private fun headerStyle(style: TextStyle): TextStyle =
    if (OndaraTheme.colors.isDark) style else style.copy(shadow = Shadow(Color.White.copy(alpha = 0.85f), blurRadius = 10f))

@Composable
private fun CinematicScrim(compact: Boolean) {
    val colors = OndaraTheme.colors
    val neutral = if (colors.isDark) Color.Black else Color.White
    val tint = lerp(neutral, colors.background, 0.18f)
    // El velo da contraste a los controles y a las barras del sistema sobre cualquier fotograma.
    // En pantallas bajas los controles ocupan más altura y queda menos espacio para mostrar la imagen.
    val scrim = if (colors.isDark) {
        Brush.verticalGradient(
            0f to tint.copy(alpha = 0.92f),
            0.16f to tint.copy(alpha = 0.8f),
            0.34f to tint.copy(alpha = if (compact) 0.68f else 0.08f),
            (if (compact) 0.48f else 0.58f) to tint.copy(alpha = 0.74f),
            1f to tint.copy(alpha = 0.96f),
        )
    } else {
        // En los temas claros el velo es blanco: a media opacidad deja el clip y la portada como tras una niebla.
        // Solo una franja fina bajo la barra de estado y el fondo justo detrás de los controles; el texto del
        // encabezado se lee gracias a su halo (headerStyle), no a blanquear la imagen.
        val clearUntil = if (compact) 0.36f else 0.56f
        Brush.verticalGradient(
            0f to tint.copy(alpha = 0.55f),
            0.09f to tint.copy(alpha = 0.3f),
            0.17f to tint.copy(alpha = 0f),
            clearUntil to tint.copy(alpha = 0f),
            clearUntil + 0.1f to tint.copy(alpha = 0.62f),
            clearUntil + 0.2f to tint.copy(alpha = 0.82f),
            1f to tint.copy(alpha = 0.92f),
        )
    }
    Box(Modifier.fillMaxSize().background(scrim))
}

@Composable
private fun SeekWaves(wave: Pair<Long, Long>, foreground: Color) {
    val progress = remember { Animatable(1f) }
    val motion = OndaraTheme.motion
    LaunchedEffect(wave) { if (wave.first != 0L) { progress.snapTo(0f); progress.animateTo(1f, motion.spring()) } }
    Box(Modifier.fillMaxSize(), contentAlignment = if (wave.second < 0) Alignment.CenterStart else Alignment.CenterEnd) {
        Canvas(Modifier.fillMaxSize()) {
            if (progress.value < 1f) {
                val origin = center.copy(x = if (wave.second < 0) 0f else size.width)
                repeat(3) {
                    drawCircle(foreground.copy(alpha = (1f - progress.value) * .45f),
                        (progress.value + it * .15f) * size.width * .6f, origin, style = Stroke(3.dp.toPx()))
                }
            }
        }
        if (wave.first != 0L) Text("10 s", Modifier.padding(OndaraTheme.spacing.touch)
            .graphicsLayer { alpha = (1f - progress.value).coerceIn(0f, 1f) }, color = foreground, style = OndaraTheme.type.title)
    }
}

internal fun openAudioOutput(context: Context) {
    val actions = buildList {
        if (Build.VERSION.SDK_INT >= 34) add("android.settings.MEDIA_ROUTE")
        add("android.settings.panel.action.MEDIA_OUTPUT")
        add("com.android.settings.panel.action.MEDIA_OUTPUT")
    }
    for (action in actions) {
        try {
            context.startActivity(Intent(action).putExtra("package_name", context.packageName))
            return
        } catch (_: Exception) { /* Prueba el siguiente panel del sistema. */ }
    }
    Toast.makeText(context, "No hay selector de salida de audio disponible", Toast.LENGTH_SHORT).show()
}

/** Fondo del modo vídeo: la misma composición que el fondo normal (portada nítida arriba y desenfocada abajo), atenuada. */
@Composable
private fun VideoModeBackdrop(url: String?) {
    Box(Modifier.fillMaxSize()) {
        ArtworkBackdrop(url, Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
    }
}

/** Línea actual de la letra en los diseños con portada; reserva dos líneas para que nada salte entre versos. */
@Composable
internal fun PlayerLyricLine(currentLine: @Composable (Modifier) -> Unit, color: Color, modifier: Modifier = Modifier) {
    val height = with(androidx.compose.ui.platform.LocalDensity.current) { OndaraTheme.type.lyric.lineHeight.toDp() * 2 }
    Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomStart) {
        CompositionLocalProvider(LocalContentColor provides color) { currentLine(Modifier.fillMaxSize()) }
    }
}

/** Reserva tres líneas transparentes aunque la canción esté entre versos. */
@Composable
private fun CinematicLyricBox(currentLine: @Composable (Modifier) -> Unit, foreground: Color) {
    val height = with(androidx.compose.ui.platform.LocalDensity.current) { OndaraTheme.type.lyric.lineHeight.toDp() * 3 }
    Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomStart) {
        CompositionLocalProvider(LocalContentColor provides foreground) {
            currentLine(Modifier.fillMaxSize())
        }
    }
}
