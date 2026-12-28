package app.ondara.feature.player

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PlayerState
import app.ondara.core.model.RepeatMode
import app.ondara.core.model.Song
import app.ondara.core.model.StreamInfo
import app.ondara.core.ui.DevicesButton
import app.ondara.core.ui.LocalOpenDevices
import app.ondara.core.ui.LocalPlaybackDevice
import app.ondara.core.ui.Nav
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.SongMenuSheet
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

/** Metadatos de altura constante; O(n) al medir los n caracteres. */
@Composable
internal fun PlayerMetadata(
    song: Song,
    modifier: Modifier = Modifier,
    foreground: Color = OndaraTheme.colors.onBackground,
    secondary: Color = foreground,
) {
    Column(modifier) {
        PlayerSingleLine(song.title, OndaraTheme.type.title, foreground)
        PlayerSingleLine(song.artistLine, OndaraTheme.type.body, secondary)
    }
}

/** Una línea, desplazamiento lento o elipsis con movimiento reducido. O(n) al medir. */
@Composable
internal fun PlayerSingleLine(text: String, style: TextStyle, color: Color, centered: Boolean = false) {
    MarqueeText(text, style.copy(color = color),
        Modifier.fillMaxWidth().height(with(LocalDensity.current) { style.lineHeight.toDp() }),
        alignment = if (centered) Alignment.Center else Alignment.CenterStart)
}

/** Transporte único para todos los layouts; O(1), los eventos pertenecen al ViewModel. */
@Composable
internal fun PlayerTransport(
    player: PlayerState, onEvent: (PlayerEvent) -> Unit, playModifier: Modifier = Modifier,
    foreground: Color = OndaraTheme.colors.onBackground,
    cupertino: Boolean = false,
) {
    val colors = OndaraTheme.colors
    val tokens = OndaraTheme.cupertinoPlayer
    val accent = if (cupertino) cupertinoPlayerAccent() else colors.accent
    // Con un televisor conectado aleatorio y repetir se ven atenuados: el protocolo no los lleva (decisión 171).
    val remote = LocalPlaybackDevice.current != null
    val notice = rememberRemoteNotice()
    val modeAlpha = if (remote) REMOTE_DISABLED_ALPHA else 1f
    Row(Modifier.fillMaxWidth().padding(vertical = OndaraTheme.spacing.sm),
        horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        OndaraIconButton(OndaraIcons.Shuffle, if (remote) "Aleatorio (no disponible en el televisor)" else "Aleatorio",
            { if (remote) notice(RemoteOnly.SHUFFLE_REPEAT) else onEvent(PlayerEvent.ToggleShuffle) },
            tint = (if (player.shuffle) accent else foreground).copy(alpha = modeAlpha))
        if (cupertino) {
            OndaraIconButton(OndaraIcons.Previous, "Anterior", { onEvent(PlayerEvent.Previous) },
                tint = foreground, size = tokens.skipGlyph)
            OndaraIconButton(
                if (player.isPlayingOrBuffering) OndaraIcons.Pause else OndaraIcons.Play,
                if (player.isPlayingOrBuffering) "Pausar" else "Reproducir",
                { onEvent(PlayerEvent.TogglePlay) },
                playModifier, tint = foreground, size = tokens.playGlyph, haptic = true,
            )
            OndaraIconButton(OndaraIcons.Next, "Siguiente", { onEvent(PlayerEvent.Next) },
                tint = if (player.canSkipNext) foreground else tokens.muted, size = tokens.skipGlyph,
                enabled = player.canSkipNext, disabledAlpha = tokens.foreground.alpha)
        } else {
            OndaraIconButton(OndaraIcons.Previous, "Anterior", { onEvent(PlayerEvent.Previous) }, tint = foreground)
            // Spotify (2026): play blanco de 64 dp con el glifo negro (docs/v9/REFERENCIAS_SPOTIFY.md §4.3).
            val spotify = OndaraTheme.spotifyChrome
            PlayPauseButton(player.isPlayingOrBuffering, { onEvent(PlayerEvent.TogglePlay) }, playModifier,
                size = if (spotify) 64.dp else OndaraTheme.spacing.touch + OndaraTheme.spacing.xxl,
                container = if (spotify) Color.White else colors.accent, content = if (spotify) Color.Black else colors.onAccent)
            OndaraIconButton(OndaraIcons.Next, "Siguiente", { onEvent(PlayerEvent.Next) }, tint = foreground, enabled = player.canSkipNext)
        }
        OndaraIconButton(if (player.repeatMode == RepeatMode.ONE) OndaraIcons.RepeatOne else OndaraIcons.Repeat,
            if (remote) "Repetir (no disponible en el televisor)" else "Repetir",
            { if (remote) notice(RemoteOnly.SHUFFLE_REPEAT) else onEvent(PlayerEvent.CycleRepeat) },
            tint = (if (player.repeatMode == RepeatMode.OFF) foreground else accent).copy(alpha = modeAlpha))
    }
}

@Composable
internal fun cupertinoPlayerAccent(): Color {
    val accent = OndaraTheme.targetColors.accent
    val background = OndaraTheme.cupertinoPlayer.lightestBackground
    return remember(accent, background) { Color(ColorMath.ensureContrast(accent.toArgb(), background.toArgb())) }
}

/** Acciones comunes sobre la canción real; O(1). */
@Composable
internal fun PlayerBottomActions(
    song: Song,
    onPanel: (String) -> Unit,
    foreground: Color = OndaraTheme.colors.onBackground,
    onLyrics: (() -> Unit)? = null,
    onEffects: () -> Unit = {},
) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        // Con Ondara Connect el botón abre el selector propio (este teléfono, Bluetooth o un televisor), resaltado
        // mientras la música suena en un televisor.
        val openDevices = LocalOpenDevices.current
        val remote = LocalPlaybackDevice.current != null
        val notice = rememberRemoteNotice()
        if (openDevices != null) {
            DevicesButton(size = 24.dp, tint = foreground)
        } else {
            OndaraIconButton(OndaraIcons.Cast, "Dispositivos de audio", { openAudioOutput(context) }, tint = foreground)
        }
        OndaraIconButton(OndaraIcons.Timer, "Temporizador", { onPanel("Temporizador") }, tint = foreground)
        if (!song.isLocal) {
            OndaraIconButton(OndaraIcons.Share, "Compartir canción", {
                val chooser = Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, "https://music.youtube.com/watch?v=${song.id}")
                }, "Compartir canción")
                try {
                    context.startActivity(chooser)
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "No hay una aplicación para compartir la canción", Toast.LENGTH_SHORT).show()
                }
            }, tint = foreground)
        }
        if (onLyrics != null) OndaraIconButton(OndaraIcons.Lyrics, "Abrir letra", onLyrics, tint = foreground)
        // Mantener presionado el botón de la cola abre el ecualizador (atajo de v5).
        OndaraIconButton(
            OndaraIcons.Queue, if (remote) "Cola del televisor" else "Cola · mantén presionado para el ecualizador", { onPanel("Cola") },
            tint = foreground, onLongClick = if (remote) ({ notice(RemoteOnly.EFFECTS) }) else onEffects,
        )
    }
}

@Composable
internal fun PlayerSongMenu(
    song: Song,
    streamInfo: StreamInfo?,
    onDismiss: () -> Unit,
    onNavigate: (Nav) -> Unit,
    lyricsShown: Boolean?,
    onNotInterested: (() -> Unit)? = null,
    onToggleLyrics: () -> Unit = {},
) {
    val remote = LocalPlaybackDevice.current != null
    SongMenuSheet(
        song, onDismiss,
        onArtist = { onNavigate(Nav.Artist(it)) },
        onAlbum = { onNavigate(Nav.Album(it)) },
        streamDetails = streamInfo?.label(),
        extra = {
            if (lyricsShown != null && song.canShowLyrics) {
                MenuAction(OndaraIcons.Lyrics, if (lyricsShown) "Ocultar letra en el reproductor" else "Mostrar letra en el reproductor", { onToggleLyrics(); onDismiss() })
            }
            if (remote) {
                // El ecualizador, la velocidad y el DAC son del teléfono: no se aplican a la TV.
                Text(RemoteOnly.EFFECTS, Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                    style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted)
            } else {
                MenuAction(OndaraIcons.Equalizer, "Ecualizador y efectos", { onDismiss(); onNavigate(Nav.AudioEffects) })
                if (onNotInterested != null) MenuAction(OndaraIcons.Close, "No me interesa", { onDismiss(); onNotInterested() })
            }
        },
    )
}

private fun StreamInfo.label(): String = buildList {
    add(codec)
    if (!lossless && bitrate > 0) add("${(bitrate / 1000.0).roundToInt()} kbps")
    sampleRateHz?.let {
        val number = NumberFormat.getNumberInstance(Locale.forLanguageTag("es-CO")).format(it / 1000.0)
        add("$number kHz")
    }
    if (lossless) bitDepth?.let { add("$it bit") }
}.joinToString(" · ")

/** Indica que hay contenido debajo del primer viewport. */
@Composable
internal fun PlayerScrollHint(foreground: Color) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Icon(OndaraIcons.ChevronDown, null, tint = foreground.copy(alpha = .55f), size = OndaraTheme.spacing.lg)
    }
}

/** Atenuado de lo que no se puede usar mientras suena en un televisor (sigue respondiendo con una explicación). */
internal const val REMOTE_DISABLED_ALPHA = 0.38f
