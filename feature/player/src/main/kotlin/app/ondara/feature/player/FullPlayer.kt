package app.ondara.feature.player

import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.draw.drawWithCache
import app.ondara.core.designsystem.component.LocalPlaybackActive
import app.ondara.core.designsystem.component.motionBudget
import app.ondara.core.designsystem.component.rememberSmoothedAmplitude
import app.ondara.core.designsystem.component.likeBurst
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.LocalPictureInPicture
import app.ondara.core.designsystem.component.ProgressiveBottomScrim
import app.ondara.core.designsystem.component.progressiveBottomBlur
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.MeshGradientBackground
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraSlider
import app.ondara.core.designsystem.component.QualityPill
import app.ondara.core.designsystem.component.SpotifyLikeBubble
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.grain
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.MotionCharacter
import app.ondara.core.designsystem.component.character
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.domain.canResolveVideoClip
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.PlayerState
import app.ondara.core.model.badgeFor
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.Nav
import app.ondara.core.ui.PlaylistPickerSheet
import app.ondara.core.ui.formatPosition
import kotlinx.coroutines.flow.Flow

/**
 * Reproductor completo. Con un televisor conectado es el mismo, en el diseño elegido, con lo que suena allí y la
 * franja «Sonando en …» abajo (decisión 170); sin televisor, exactamente el de siempre.
 */
@Suppress("ModifierParameter") // dragModifier no es el modificador raíz: marca las zonas que aceptan el gesto de colapsar
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun FullPlayer(
    state: PlayerUiState,
    onEvent: (PlayerEvent) -> Unit,
    positionFlow: Flow<Long>,
    onCollapse: () -> Unit,
    onNavigate: (Nav) -> Unit,
    lyrics: LyricsSlots,
    sharedScope: SharedTransitionScope,
    visibilityScope: AnimatedVisibilityScope,
    dragModifier: Modifier,
    active: Boolean,
) {
    val remote = state.remote
    if (remote == null) {
        FullPlayerContent(state, onEvent, positionFlow, onCollapse, onNavigate, lyrics, sharedScope, visibilityScope, dragModifier, active)
        return
    }
    RemoteDeviceFrame(remote) {
        FullPlayerContent(state, onEvent, positionFlow, onCollapse, onNavigate, lyrics, sharedScope, visibilityScope, dragModifier, active)
    }
}

@Suppress("ModifierParameter")
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun FullPlayerContent(
    state: PlayerUiState,
    onEvent: (PlayerEvent) -> Unit,
    positionFlow: Flow<Long>,
    onCollapse: () -> Unit,
    onNavigate: (Nav) -> Unit,
    lyrics: LyricsSlots,
    sharedScope: SharedTransitionScope,
    visibilityScope: AnimatedVisibilityScope,
    dragModifier: Modifier,
    active: Boolean,
) {
    val player = state.player
    val song = player.current ?: return
    if (active && !LocalPictureInPicture.current) VideoModeLifecycle(onEvent)
    val layout = resolvePlayerLayout(state.settings, OndaraTheme.spec)
    val cupertino = OndaraTheme.cupertinoChrome && layout == PlayerLayout.IMMERSIVE
    val supportsClip = layout == PlayerLayout.CINEMATIC || (layout == PlayerLayout.MOCHY && song.canResolveVideoClip())
    val canvasEnabled = active && !LocalPictureInPicture.current && !state.showMusicVideo && supportsClip &&
        state.settings.videoBackground && canvasAllowed()
    DisposableEffect(canvasEnabled) {
        onEvent(PlayerEvent.CanvasActive(canvasEnabled))
        onDispose { onEvent(PlayerEvent.CanvasActive(false)) }
    }
    if (layout == PlayerLayout.CINEMATIC) {
        CinematicPlayerLayout(state, onEvent, positionFlow, onCollapse, onNavigate, lyrics, sharedScope, visibilityScope, dragModifier, canvasEnabled)
        return
    }
    if (layout == PlayerLayout.MOCHY) {
        with(sharedScope) {
            OndaraPlayerLayout(state, onEvent, positionFlow, onCollapse, onNavigate, lyrics, dragModifier,
                artworkModifier = Modifier.sharedElement(rememberSharedContentState(KEY_ARTWORK), visibilityScope, boundsTransform = coverBoundsTransform()),
                titleModifier = Modifier.playerSharedBounds(this, KEY_TITLE, visibilityScope),
                playModifier = Modifier.playerSharedBounds(this, KEY_PLAY, visibilityScope),
                showBlur = active && !isTransitionActive, canvasEnabled = canvasEnabled)
        }
        return
    }
    if (layout == PlayerLayout.BENTO) {
        BentoPlayerLayout(state, onEvent, positionFlow, onCollapse, onNavigate, lyrics, sharedScope, visibilityScope, dragModifier)
        return
    }
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val tokens = OndaraTheme.cupertinoPlayer
    val foreground = if (cupertino) tokens.foreground else colors.onBackground
    val muted = if (cupertino) tokens.muted else colors.onMuted
    val chrome = if (cupertino) foreground else LocalContentColor.current
    val activeTint = if (cupertino) cupertinoPlayerAccent() else colors.accent
    var showLyrics by rememberSaveable(layout) { mutableStateOf(false) }
    var showQueue by rememberSaveable(layout) { mutableStateOf(false) }
    var showTimer by remember(layout) { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember(layout) { mutableStateOf(false) }
    var pickerSong by remember(layout) { mutableStateOf<Song?>(null) }

    BackHandler(showLyrics || showQueue) {
        showLyrics = false
        showQueue = false
    }
    Box(Modifier.fillMaxSize().background(colors.background).grain(OndaraTheme.spec.grain)) {
        if (cupertino) {
            CupertinoPlayerBackdrop(song.thumbnailUrl, active, Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().progressiveBottomBlur()) { PlayerBackdrop(layout, song) }
            ProgressiveBottomScrim()
        }
        PlayerDetails(song, lyrics, { showLyrics = true }, onNavigate,
            onPullDown = onCollapse.takeIf { !showLyrics && !showQueue && !showMenu && !showTimer },
        ) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                // Barra superior (también es la zona de arrastre para colapsar).
                Row(Modifier.fillMaxWidth().then(dragModifier).padding(horizontal = spacing.sm, vertical = spacing.xs),
                    verticalAlignment = Alignment.CenterVertically) {
                    OndaraIconButton(OndaraIcons.ChevronDown, "Minimizar reproductor", onCollapse, tint = chrome)
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Label("Reproduciendo", color = muted)
                        song.album?.let { Text(it.title, style = OndaraTheme.type.caption, color = if (cupertino) foreground else Color.Unspecified, maxLines = 1) }
                    }
                    OndaraIconButton(OndaraIcons.More, "Más opciones", { showMenu = true }, tint = chrome)
                }

                VideoModeToggle(state, onEvent, foreground)
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    if (state.showMusicVideo) {
                        VideoModeCard(state, onEvent, fullscreen, { fullscreen = true })
                    } else with(sharedScope) {
                        val shared = Modifier.sharedElement(rememberSharedContentState(KEY_ARTWORK), visibilityScope, boundsTransform = coverBoundsTransform())
                        when (layout) {
                            PlayerLayout.ARTWORK_HERO -> HeroArtwork(song, player.isPlaying, shared, edgePadding = 28)
                            PlayerLayout.IMMERSIVE -> HeroArtwork(song, player.isPlaying, shared, edgePadding = 20, cupertino = cupertino)
                            PlayerLayout.VINYL -> VinylArtwork(song, player.isPlaying, shared)
                            PlayerLayout.CINEMATIC, PlayerLayout.BENTO, PlayerLayout.MOCHY -> Unit
                            PlayerLayout.MINIMAL -> MinimalArtwork(song, positionFlow, player, shared)
                        }
                    }
                }

                if (state.settings.playerLyrics && song.canShowLyrics) {
                    PlayerLyricLine(lyrics.currentLine, foreground, Modifier.padding(horizontal = spacing.xxl, vertical = spacing.xs))
                }
                // Título + favorito.
                Row(Modifier.fillMaxWidth().padding(horizontal = spacing.xxl), verticalAlignment = Alignment.CenterVertically) {
                    with(sharedScope) {
                        PlayerMetadata(
                            song, Modifier.weight(1f).playerSharedBounds(this, KEY_TITLE, visibilityScope),
                            foreground, secondary = if (cupertino) muted else foreground,
                        )
                    }
                    if (!song.isLocal) {
                        // En el tema Spotify la bolita «+» sustituye al corazón, como en su reproductor.
                        if (OndaraTheme.spotifyChrome) {
                            // Mantener pulsada la bolita abre el selector de playlists para añadir la canción.
                            SpotifyLikeBubble(
                                liked = state.favorite,
                                onClick = { onEvent(PlayerEvent.ToggleFavorite) },
                                onLongClick = { pickerSong = song },
                                longClickLabel = "Añadir a playlist",
                                bubbleSize = 34.dp,
                            )
                        } else {
                            OndaraIconButton(
                                if (state.favorite) OndaraIcons.HeartFilled else OndaraIcons.Heart,
                                if (state.favorite) "Quitar de Tus me gusta" else "Añadir a Tus me gusta",
                                { onEvent(PlayerEvent.ToggleFavorite) },
                                tint = if (state.favorite) activeTint else foreground,
                                haptic = true,
                                glyphModifier = Modifier.likeBurst(state.favorite, activeTint, state.favoriteSongId),
                            )
                        }
                    }
                }

                Progress(
                    player, positionFlow, { onEvent(PlayerEvent.SeekFraction(it)) }, Modifier.padding(horizontal = spacing.xxl),
                    foreground = muted, quality = state.streamInfo, onSignalPath = { onNavigate(Nav.SignalPath) },
                    cupertino = cupertino,
                )

                with(sharedScope) {
                    PlayerTransport(
                        player, onEvent, Modifier.playerSharedBounds(this, KEY_PLAY, visibilityScope),
                        foreground = foreground, cupertino = cupertino,
                    )
                }
                PlayerScrollHint(if (cupertino) foreground else muted)
                PlayerBottomActions(
                    song, foreground = if (cupertino) muted else foreground,
                    onLyrics = if (song.canShowLyrics) ({ showLyrics = true }) else null,
                    onEffects = { onNavigate(Nav.AudioEffects) },
                    onPanel = { panel ->
                        when (panel) {
                            "Cola" -> showQueue = true
                            "Temporizador" -> showTimer = true
                        }
                    },
                )
                Spacer(Modifier.height(spacing.lg))
            }
        }
        PlayerPanelOverlay(showQueue) {
            QueuePanel(player, onEvent) { showQueue = false }
        }
        PlayerLyricsOverlay(showLyrics && song.canShowLyrics, lyrics) { showLyrics = false }
    }

    if (fullscreen) VideoFullscreen(state, onEvent) { fullscreen = false }
    if (showTimer) {
        OndaraSheet({ showTimer = false }, title = "Temporizador de sueño") {
            player.sleepTimerEndsAtMs?.let { end ->
                val left = ((end - System.currentTimeMillis()) / 60_000).coerceAtLeast(0) + 1
                MenuAction(OndaraIcons.Close, "Cancelar (quedan $left min)", { onEvent(PlayerEvent.SleepTimer(null)); showTimer = false }, active = true)
            }
            listOf(5, 15, 30, 45, 60, 90).forEach { minutes ->
                MenuAction(OndaraIcons.Timer, "$minutes minutos", { onEvent(PlayerEvent.SleepTimer(minutes)); showTimer = false })
            }
        }
    }
    if (showMenu) PlayerSongMenu(song, state.streamInfo, { showMenu = false }, onNavigate, state.settings.playerLyrics) { onEvent(PlayerEvent.TogglePlayerLyrics) }
    pickerSong?.let { target -> PlaylistPickerSheet(listOf(target), onDismiss = { pickerSong = null }) }
}

/** Fondo del reproductor: mesh gradient de la portada, portada desenfocada al máximo, o liso. */
@Composable
private fun PlayerBackdrop(layout: PlayerLayout, song: Song) {
    val colors = OndaraTheme.colors
    when (layout) {
        PlayerLayout.ARTWORK_HERO -> if (!OndaraTheme.spec.accentPulse || OndaraTheme.lite || OndaraTheme.motion.reduced) MeshGradientBackground(OndaraTheme.artwork, Modifier.fillMaxSize()) else NeonGlow()
        PlayerLayout.IMMERSIVE -> {
            if (OndaraTheme.blurEffects && !OndaraTheme.motion.reduced && song.thumbnailUrl != null) {
                SoftBlurArtwork(song.thumbnailUrl, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(colors.background.copy(alpha = if (colors.isDark) 0.55f else 0.7f)))
            } else {
                MeshGradientBackground(OndaraTheme.artwork, Modifier.fillMaxSize(), dim = 0.35f)
            }
        }
        PlayerLayout.VINYL -> Box(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.surfaceHigh, colors.background))),
        )
        PlayerLayout.MINIMAL, PlayerLayout.CINEMATIC, PlayerLayout.BENTO, PlayerLayout.MOCHY -> Unit
    }
}

/**
 * Halo que late con la amplitud del audio (tema Neón). Usa la amplitud suavizada (τ = 220 ms) y solo mientras suena:
 * en pausa queda el brillo base, quieto. El degradado se crea una vez por tamaño y por fotograma solo se escala
 * (fase de dibujo, sin asignaciones).
 */
@Composable
private fun NeonGlow() {
    val level = rememberSmoothedAmplitude(LocalPlaybackActive.current && OndaraTheme.motionBudget.audioReactive)
    val accent = OndaraTheme.colors.accent
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val focus = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height * 0.36f)
            val base = size.minDimension * 0.55f
            val brush = Brush.radialGradient(listOf(accent, Color.Transparent), focus, base)
            onDrawBehind {
                val a = level.floatValue
                scale(1f + a * 0.35f / 0.55f, pivot = focus) { drawCircle(brush, base, focus, alpha = 0.10f + a * 0.3f) }
            }
        },
    )
}

/** Portada "que respira": escala 1.0 al reproducir y 0.82 al pausar, con spring (dampingRatio 0.7). */
@Composable
private fun HeroArtwork(song: Song, playing: Boolean, modifier: Modifier, edgePadding: Int, cupertino: Boolean = false) {
    val motion = OndaraTheme.motion
    val tokens = OndaraTheme.cupertinoPlayer
    val scale by animateFloatAsState(
        if (playing || motion.reduced) 1f else if (cupertino) tokens.pausedScale else 0.82f,
        if (cupertino) motion.spring() else motion.bouncy(0.7f, 260f),
        label = "breathe",
    )
    val pulse = OndaraTheme.spec.accentPulse && !OndaraTheme.lite && !motion.reduced
    val level = rememberSmoothedAmplitude(pulse && playing && OndaraTheme.motionBudget.audioReactive)
    val accent = OndaraTheme.colors.accent
    val shape = if (cupertino) tokens.artworkShape else OndaraTheme.shapes.artwork
    val shadow = if (cupertino) Modifier.shadow(tokens.artworkElevation, shape) else Modifier
    Artwork(
        song.thumbnailUrl,
        Modifier
            .padding(
                horizontal = if (cupertino) 28.dp else edgePadding.dp,
                vertical = if (cupertino) OndaraTheme.spacing.md else 12.dp,
            )
            .graphicsLayer {
                val s = scale * if (pulse) 1f + level.floatValue * 0.03f else 1f
                scaleX = s
                scaleY = s
            }
            .then(modifier)
            .aspectRatio(1f)
            .then(shadow)
            .then(if (pulse) Modifier.border(2.dp, accent, shape) else Modifier),
        shape = shape,
        sizePx = 544,
        contentDescription = "Portada de ${song.album?.title ?: song.title}",
    )
}

/** Disco de vinilo que gira mientras suena; al pausar frena con inercia. */
@Composable
private fun VinylArtwork(song: Song, playing: Boolean, modifier: Modifier) {
    val reduced = OndaraTheme.motion.reduced
    var rotation by remember { mutableFloatStateOf(0f) }
    val speed by animateFloatAsState(if (playing && !reduced) 1f else 0f, OndaraTheme.motion.gentle(), label = "vinylSpeed")
    // Solo gira (y pide fotogramas) mientras tiene velocidad: parado no despierta el reloj de fotogramas.
    val spinning by remember { derivedStateOf { speed > 0f } }
    LaunchedEffect(spinning) {
        if (!spinning) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                // 33⅓ rpm ≈ 200°/s.
                rotation = (rotation + (now - last) / 1e9f * 200f * speed) % 360f
                last = now
            }
        }
    }
    val colors = OndaraTheme.colors
    BoxWithConstraints(Modifier.padding(28.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
        val label = maxWidth * 0.42f
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = rotation }
                .clip(CircleShape)
                .background(Color(0xFF0B0B0B))
                .drawBehind {
                    // Surcos y brillo del vinilo.
                    val r = size.minDimension / 2
                    for (i in 0..14) drawCircle(Color.White.copy(alpha = 0.045f), r * (0.46f + i * 0.036f), style = Stroke(1.2f))
                    drawCircle(Brush.sweepGradient(listOf(
                        Color.Transparent, Color.White.copy(alpha = 0.10f), Color.Transparent,
                        Color.White.copy(alpha = 0.07f), Color.Transparent,
                    )), r)
                },
            contentAlignment = Alignment.Center,
        ) {
            Artwork(song.thumbnailUrl, modifier.size(label), shape = CircleShape, sizePx = 544, contentDescription = "Portada de ${song.title}")
            Box(Modifier.size(10.dp).clip(CircleShape).background(colors.background))
        }
    }
}

/** Layout minimalista (Mono): portada pequeña y el tiempo en tipografía de matriz de puntos gigante. */
@Composable
private fun MinimalArtwork(song: Song, positionFlow: Flow<Long>, player: PlayerState, modifier: Modifier) {
    val position by positionFlow.collectAsStateWithLifecycle(0L)
    val colors = OndaraTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.xxl), verticalArrangement = Arrangement.Center) {
        Artwork(song.thumbnailUrl, modifier.size(112.dp), shape = OndaraTheme.shapes.artwork, sizePx = 544)
        Spacer(Modifier.height(OndaraTheme.spacing.xxl))
        Text(formatPosition(position), style = OndaraTheme.type.monoLarge.copy(
            fontSize = OndaraTheme.type.monoLarge.fontSize * 2.4f,
            lineHeight = OndaraTheme.type.monoLarge.lineHeight * 2.4f,
        ), maxLines = 1)
        Text("/ " + formatPosition(player.durationMs), style = OndaraTheme.type.monoLarge, color = colors.onMuted, maxLines = 1)
        Spacer(Modifier.height(OndaraTheme.spacing.lg))
        Box(Modifier.width(40.dp).height(3.dp).background(colors.accent))
        Spacer(Modifier.height(OndaraTheme.spacing.sm))
        Label("${player.currentIndex + 1} / ${player.queue.size} EN COLA")
    }
}

@Composable
internal fun Progress(
    player: PlayerState, positionFlow: Flow<Long>, onSeek: (Float) -> Unit, modifier: Modifier = Modifier,
    foreground: Color = OndaraTheme.colors.onMuted,
    quality: AudioQualityInfo? = null,
    onSignalPath: (() -> Unit)? = null,
    cupertino: Boolean = false,
    coverTrack: Boolean = false,
    ghostLine: String? = null,
) {
    val position by positionFlow.collectAsStateWithLifecycle(0L)
    var scrub by remember { mutableStateOf<Float?>(null) }
    var showInfo by remember { mutableStateOf(false) }
    val badge = remember(quality) { badgeFor(quality) }
    val duration = player.durationMs
    val fraction = if (duration > 0) position.toFloat() / duration else 0f
    Column(modifier.fillMaxWidth()) {
        val tokens = OndaraTheme.cupertinoPlayer
        val animateTrack = coverTrack && !OndaraTheme.motion.reduced
        val stretch = remember { mutableFloatStateOf(0f) }
        val open = animateFloatAsState(if (animateTrack && scrub != null) 1f else 0f,
            OndaraTheme.motion.bouncy(.72f, 520f), label = "Tiempos de reproducción")
        Box {
            if (ghostLine != null) GhostLyric(ghostLine)
            OndaraSlider(
                fraction, onSeek, modifier = if (animateTrack) Modifier.seekStretch(stretch) else Modifier,
                activeColor = if (cupertino) tokens.progress else foreground,
                trackColor = if (cupertino) tokens.track else foreground.copy(alpha = if (coverTrack) .24f else .18f),
                onScrub = { scrub = it }, description = "Posición de reproducción", cupertino = cupertino, coverTrack = coverTrack,
                wave = OndaraTheme.character == MotionCharacter.ONDARA, playing = player.isPlaying && !player.isBuffering,
            )
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(formatPosition(scrub?.let { (it * duration).toLong() } ?: position),
                modifier = if (animateTrack) Modifier.seekTimeMotion(open, stretch, false) else Modifier,
                style = OndaraTheme.type.mono, color = foreground)
            Spacer(Modifier.weight(1f))
            when {
                player.isBuffering -> Label("Cargando…", color = if (cupertino) foreground else OndaraTheme.colors.accent)
                player.error != null -> Label(player.error.orEmpty(), color = if (cupertino) foreground else OndaraTheme.colors.error)
                // REF 9‑C: insignia propia centrada entre los tiempos; solo para fuentes sin pérdida.
                badge != null -> QualityPill(badge.label, { showInfo = true }, color = foreground)
            }
            Spacer(Modifier.weight(1f))
            Text(formatPosition(duration), if (animateTrack) Modifier.seekTimeMotion(open, stretch, true) else Modifier, style = OndaraTheme.type.mono, color = foreground)
        }
    }
    val song = player.current
    if (showInfo && song != null) {
        AudioInfoSheet(song, quality, onSignalPath?.let { open ->
            {
                showInfo = false
                open()
            }
        }) { showInfo = false }
    }
}
