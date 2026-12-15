package app.ondara.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.ExperimentalTransitionApi
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.LyricsMotion
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.Song
import app.ondara.core.ui.Nav
import app.ondara.core.ui.dismissOnPullDown
import app.ondara.core.ui.formatPosition
import app.ondara.core.ui.rememberArtworkPalette

/** El contenido conserva altura para los controles; en ventanas cortas se desplaza con los detalles. */
@Composable
internal fun PlayerDetails(
    song: Song,
    lyrics: LyricsSlots,
    onLyrics: () -> Unit,
    onNavigate: (Nav) -> Unit,
    onPullDown: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    firstPage: @Composable () -> Unit,
) {
    val spacing = OndaraTheme.spacing
    val colors = OndaraTheme.colors
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().dismissOnPullDown(onPullDown)) {
        val viewport = maxOf(maxHeight, 560.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Box(Modifier.widthIn(max = 800.dp).fillMaxWidth().height(viewport).align(Alignment.CenterHorizontally).clipToBounds()) { firstPage() }
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(spacing.screen),
                verticalArrangement = Arrangement.spacedBy(spacing.xl),
            ) {
                actions()
                if (song.canShowLyrics) LyricPreview(song, lyrics, onLyrics)
                Surface(color = colors.surface, shape = OndaraTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.xs)) {
                        Text("Créditos", style = OndaraTheme.type.title)
                        Text(song.title)
                        Text(song.artistLine)
                        song.album?.let { Text(it.title) }
                        if (song.durationSec > 0) Text(formatPosition(song.durationSec * 1000L))
                        Text(if (song.isLocal) "Archivo local" else "YouTube Music", color = colors.onMuted)
                    }
                }
                song.artists.firstOrNull()?.let { artist ->
                    Surface(color = colors.surface, shape = OndaraTheme.shapes.large) {
                        Column(Modifier.fillMaxWidth().padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.sm)) {
                            Text("Acerca del artista", style = OndaraTheme.type.title)
                            Text(artist.name)
                            artist.id?.let { id -> OndaraButton("Ver artista", { onNavigate(Nav.Artist(id)) }) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricPreview(song: Song, lyrics: LyricsSlots, onLyrics: () -> Unit) {
    val spacing = OndaraTheme.spacing
    val dominant = rememberArtworkPalette(song.thumbnailUrl)?.dominant ?: OndaraTheme.colors.surface
    // El fondo se ajusta también para el blanco compuesto al 55 %.
    val tint = Color(ColorMath.darkenedForWhite(dominant.toArgb(), .55f))
    Surface(color = tint, contentColor = Color.White, shape = OndaraTheme.shapes.large, hairline = false) {
        Column(Modifier.fillMaxWidth().padding(spacing.lg), verticalArrangement = Arrangement.spacedBy(spacing.md)) {
            Text("Vista previa de la letra", style = OndaraTheme.type.title)
            lyrics.preview(Modifier.fillMaxWidth())
            Box(Modifier.heightIn(min = spacing.touch).pressable(onClick = onLyrics), contentAlignment = Alignment.CenterStart) {
                Text("Ver letra completa", style = OndaraTheme.type.bodyStrong)
            }
        }
    }
}

@Composable
internal fun PlayerLyricsOverlay(visible: Boolean, lyrics: LyricsSlots, onClose: () -> Unit) {
    PlayerPanelOverlay(visible) { lyrics.full(Modifier.fillMaxSize(), onClose) }
}

@OptIn(ExperimentalTransitionApi::class)
@Composable
internal fun PlayerPanelOverlay(visible: Boolean, content: @Composable () -> Unit) {
    val motion = OndaraTheme.motion
    val travel = if (OndaraTheme.lite) 0.dp else LyricsMotion.pageTravel
    AnimatedVisibility(visible, enter = EnterTransition.None, exit = ExitTransition.None) {
        val reveal = transition.animateFloat(
            transitionSpec = { motion.lyricsPage(targetState == EnterExitState.Visible) },
            label = "Panel del reproductor",
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = reveal.value.coerceIn(0f, 1f)
                translationY = travel.toPx() * (1f - reveal.value)
            }.pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            },
        ) { content() }
    }
}
