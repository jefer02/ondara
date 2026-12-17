package app.ondara.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.BrandElevation
import app.ondara.core.designsystem.component.GlassSurface
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PlayerState

/** Alto del mini-reproductor, usado para reservar espacio debajo de las listas. */
val MiniPlayerHeight = 56.dp

/** Alto del mini-reproductor en tarjeta del tema Spotify. */
val SpotifyMiniHeight = 62.dp

private val MiniPlayerNextMinWidth = 220.dp
private val MiniPlayerProgressHeight = 2.dp
private val CupertinoMiniShape = RoundedCornerShape(13.dp)
private val CupertinoMiniArtworkShape = RoundedCornerShape(6.dp)

/** Vista del mini-reproductor. El host aporta el progreso y los modificadores de transición. */
@Composable
fun MiniPlayer(
    player: PlayerState,
    progress: () -> Float,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    artworkModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    playModifier: Modifier = Modifier,
) {
    if (OndaraTheme.mochyChrome) {
        OndaraMiniPlayer(player, onToggle, onNext, onExpand, modifier, artworkModifier, titleModifier, playModifier)
        return
    }
    if (OndaraTheme.spotifyChrome) {
        SpotifyMiniPlayer(player, progress, onToggle, onNext, onExpand, modifier, artworkModifier, titleModifier, playModifier)
        return
    }
    val song = player.current ?: return
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val cupertino = OndaraTheme.cupertinoChrome
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val showNext = maxWidth >= MiniPlayerNextMinWidth
        GlassSurface(
            Modifier.fillMaxWidth().height(MiniPlayerHeight)
                .pressable(onClickLabel = "Abrir reproductor", onClick = onExpand)
                .semantics { contentDescription = "Reproduciendo ${song.title} de ${song.artistLine}" },
            shape = if (cupertino) CupertinoMiniShape else CircleShape,
            opaque = OndaraTheme.brandBackground,
            elevation = BrandElevation.RESIZABLE,
        ) {
            Row(Modifier.fillMaxSize().padding(start = spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                Artwork(
                    song.thumbnailUrl, Modifier.size(40.dp).then(artworkModifier),
                    shape = if (cupertino) CupertinoMiniArtworkShape else CircleShape, playing = true, sizePx = 544,
                )
                Spacer(Modifier.width(if (cupertino) spacing.sm else spacing.md))
                Column(Modifier.weight(1f).then(titleModifier)) {
                    Text(song.title, style = OndaraTheme.type.bodyStrong, maxLines = 1)
                    if (!cupertino) Text(song.artistLine, style = OndaraTheme.type.caption, color = colors.onMuted, maxLines = 1)
                }
                OndaraIconButton(
                    if (player.isPlayingOrBuffering) OndaraIcons.Pause else OndaraIcons.Play,
                    if (player.isPlayingOrBuffering) "Pausar" else "Reproducir",
                    onToggle, playModifier, tint = if (cupertino) colors.accent else LocalContentColor.current, haptic = true,
                )
                if (showNext) OndaraIconButton(OndaraIcons.Next, "Siguiente", onNext, enabled = player.canSkipNext, haptic = true)
            }
            // Lee el progreso en la fase de dibujo para evitar recomponer la superficie.
            if (!cupertino) {
                Spacer(Modifier.matchParentSize().drawBehind {
                    val height = MiniPlayerProgressHeight.toPx()
                    drawRect(colors.accent, Offset(0f, size.height - height), Size(size.width * progress().coerceIn(0f, 1f), height))
                })
            }
        }
    }
}

/** Tarjeta del mini-reproductor de Spotify: degradado, portada, título y play. */
@Composable
private fun SpotifyMiniPlayer(
    player: PlayerState,
    progress: () -> Float,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    artworkModifier: Modifier = Modifier,
    titleModifier: Modifier = Modifier,
    playModifier: Modifier = Modifier,
) {
    val song = player.current ?: return
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val showNext = maxWidth >= MiniPlayerNextMinWidth
        Row(
            Modifier.fillMaxWidth().height(SpotifyMiniHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(Brush.verticalGradient(listOf(colors.surfaceHigh, colors.background)))
                .drawBehind {
                    val height = MiniPlayerProgressHeight.toPx()
                    drawRect(colors.accent, Offset(0f, size.height - height), Size(size.width * progress().coerceIn(0f, 1f), height))
                }
                .pressable(onClickLabel = "Abrir reproductor", onClick = onExpand)
                .semantics { contentDescription = "Reproduciendo ${song.title} de ${song.artistLine}" }
                .padding(horizontal = spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(
                song.thumbnailUrl, Modifier.size(46.dp).then(artworkModifier),
                shape = RoundedCornerShape(6.dp), playing = true, sizePx = 544,
            )
            Spacer(Modifier.width(spacing.md))
            Column(Modifier.weight(1f).then(titleModifier)) {
                Text(song.title, style = OndaraTheme.type.bodyStrong, maxLines = 1)
                Text(song.artistLine, style = OndaraTheme.type.caption, color = colors.onMuted, maxLines = 1)
            }
            OndaraIconButton(
                if (player.isPlayingOrBuffering) OndaraIcons.Pause else OndaraIcons.Play,
                if (player.isPlayingOrBuffering) "Pausar" else "Reproducir",
                onToggle, playModifier, tint = colors.onBackground, haptic = true,
            )
            if (showNext) OndaraIconButton(OndaraIcons.Next, "Siguiente", onNext, enabled = player.hasNext, haptic = true)
        }
    }
}
