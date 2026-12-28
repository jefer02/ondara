package app.ondara.feature.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.connect.RemoteTv
import app.ondara.connect.TvDevice
import app.ondara.connect.TvNowPlaying
import app.ondara.core.connect.protocol.Track
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSlider
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.designsystem.component.PlayPauseButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.Artwork
import java.util.Locale

/**
 * Reproductor del teléfono mientras la música suena en el televisor: portada, título, progreso en vivo (arrastrar
 * busca en la TV), Anterior · Play · Siguiente, volumen si la TV lo deja, lo que viene en su cola y, como extra,
 * escribir en Buscar de la TV. Lo principal es que buscar o tocar cualquier cosa en el teléfono ya suena allí, así que
 * el antiguo «Pasar lo que suena en este teléfono» solo queda como reintento cuando en la TV no suena nada.
 * Todo lo que se ve sale del estado que manda la TV; nada se inventa mientras no llega.
 */
@Composable
internal fun ConnectRemoteScreen(viewModel: ConnectViewModel, nowPlaying: TvNowPlaying, onClose: () -> Unit, onDevices: () -> Unit) {
    val tv = nowPlaying.tv
    val remote = nowPlaying.remote
    val hasQueue by viewModel.phoneHasQueue.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    Box(Modifier.fillMaxSize().background(colors.background).pressable(role = null, onClick = {})) {
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.screen),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().padding(vertical = spacing.sm), verticalAlignment = Alignment.CenterVertically) {
                OndaraIconButton(OndaraIcons.ChevronDown, "Cerrar el reproductor", onClose)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (nowPlaying.reconnecting) "Reconectando con" else "Sonando en", style = OndaraTheme.type.caption, color = colors.onMuted)
                    Text(tv.name, style = OndaraTheme.type.bodyStrong, color = colors.accent, maxLines = 1)
                }
                OndaraIconButton(OndaraIcons.Cast, "${nowPlaying.label}. Cambiar de dispositivo", onDevices, tint = colors.accent)
            }
            val current = remote
            val state = current?.state
            val track = state?.track
            Spacer(Modifier.height(spacing.lg))
            Artwork(
                track?.artworkUrl,
                Modifier.widthIn(max = 340.dp).fillMaxWidth().aspectRatio(1f),
                shape = RoundedCornerShape(16.dp),
                sizePx = 720,
                contentDescription = track?.title,
            )
            Spacer(Modifier.height(spacing.xl))
            when {
                current == null -> Text(
                    if (nowPlaying.reconnecting) "Reconectando con ${tv.name}…" else "Recibiendo el estado del televisor…",
                    style = OndaraTheme.type.body,
                    color = colors.onMuted,
                )
                track == null -> NothingPlaying(tv, hasQueue, viewModel)
                else -> NowPlaying(current, track, viewModel)
            }
            state?.volume?.takeIf { !it.fixed }?.let { volume ->
                Spacer(Modifier.height(spacing.xl))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    OndaraIconButton(OndaraIcons.Speaker, "Bajar volumen", { viewModel.volume(volume.level - 1) }, enabled = volume.level > 0)
                    OndaraSlider(
                        value = volume.level.toFloat() / volume.max,
                        onSeek = { viewModel.volume((it * volume.max).toInt()) },
                        modifier = Modifier.weight(1f),
                        description = "Volumen del televisor",
                    )
                    OndaraIconButton(OndaraIcons.Add, "Subir volumen", { viewModel.volume(volume.level + 1) }, enabled = volume.level < volume.max)
                }
            }
            state?.upcoming?.takeIf { it.isNotEmpty() }?.let { upcoming ->
                Spacer(Modifier.height(spacing.xl))
                Text("A continuación en ${tv.name}", Modifier.fillMaxWidth(), style = OndaraTheme.type.title)
                Spacer(Modifier.height(spacing.sm))
                upcoming.forEachIndexed { offset, item ->
                    UpNextRow(item) { viewModel.skipTo(state.index + 1 + offset) }
                }
            }
            Spacer(Modifier.height(spacing.xl))
            SearchOnTv(viewModel)
            Spacer(Modifier.height(spacing.xl))
            OndaraButton("Desconectar", viewModel::disconnect, style = ButtonStyle.GHOST)
            Spacer(Modifier.height(spacing.huge))
        }
    }
}

@Composable
private fun NothingPlaying(tv: TvDevice, hasQueue: Boolean, viewModel: ConnectViewModel) {
    Text("Nada sonando en ${tv.name}", style = OndaraTheme.type.title)
    Spacer(Modifier.height(OndaraTheme.spacing.md))
    Text(
        "Busca o toca cualquier canción en este teléfono y sonará en ${tv.name}.",
        style = OndaraTheme.type.body,
        color = OndaraTheme.colors.onMuted,
    )
    if (hasQueue) {
        Spacer(Modifier.height(OndaraTheme.spacing.md))
        OndaraButton("Pasar lo que suena en este teléfono", { viewModel.transferQueue() }, style = ButtonStyle.TONAL, icon = OndaraIcons.Cast)
    }
}

@Composable
private fun NowPlaying(remote: RemoteTv, track: Track, viewModel: ConnectViewModel) {
    val state = remote.state
    val colors = OndaraTheme.colors
    Text(track.title, Modifier.fillMaxWidth(), style = OndaraTheme.type.display, maxLines = 2)
    if (track.artist.isNotBlank()) Text(track.artist, Modifier.fillMaxWidth(), style = OndaraTheme.type.body, color = colors.onMuted, maxLines = 1)
    Spacer(Modifier.height(OndaraTheme.spacing.lg))
    val position = rememberRemotePosition(remote)
    var scrub by remember { mutableStateOf<Float?>(null) }
    val duration = state.durationMs.coerceAtLeast(1)
    OndaraSlider(
        value = scrub ?: (position().toFloat() / duration).coerceIn(0f, 1f),
        onSeek = { viewModel.seek((it * duration).toLong()) },
        onScrub = { scrub = it },
        description = "Posición en el televisor",
        playing = state.playing,
    )
    Row(Modifier.fillMaxWidth()) {
        Text(clock(scrub?.let { (it * duration).toLong() } ?: position()), style = OndaraTheme.type.caption, color = colors.onMuted)
        Spacer(Modifier.weight(1f))
        Text(clock(state.durationMs), style = OndaraTheme.type.caption, color = colors.onMuted)
    }
    Spacer(Modifier.height(OndaraTheme.spacing.md))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        OndaraIconButton(OndaraIcons.Previous, "Anterior", viewModel::previous, size = 32.dp, enabled = state.canPrevious, haptic = true)
        PlayPauseButton(
            state.playing || state.buffering,
            { if (state.playing || state.buffering) viewModel.pause() else viewModel.play() },
            pauseLabel = "Pausar en el televisor",
            playLabel = "Reproducir en el televisor",
        )
        OndaraIconButton(OndaraIcons.Next, "Siguiente", viewModel::next, size = 32.dp, enabled = state.canNext, haptic = true)
    }
    if (state.videoOn || state.lyrics) {
        Spacer(Modifier.height(OndaraTheme.spacing.sm))
        Text(
            listOfNotNull("Video en pantalla".takeIf { state.videoOn }, "Letra disponible".takeIf { state.lyrics }).joinToString(" · "),
            style = OndaraTheme.type.caption,
            color = colors.onMuted,
        )
    }
}

@Composable
private fun SearchOnTv(viewModel: ConnectViewModel) {
    var text by remember { mutableStateOf("") }
    fun send() {
        if (viewModel.searchOnTv(text)) text = ""
    }
    OndaraTextField(
        value = text,
        onValueChange = { text = it.take(SEARCH_MAX) },
        placeholder = "Buscar en el televisor",
        leading = OndaraIcons.Search,
        imeAction = ImeAction.Search,
        onImeAction = ::send,
        trailing = { if (text.isNotBlank()) OndaraIconButton(OndaraIcons.ChevronRight, "Enviar al televisor", ::send) },
    )
}

@Composable
private fun UpNextRow(item: Track, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(onClickLabel = "Reproducir ${item.title} en el televisor", onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Artwork(item.artworkUrl, Modifier.size(44.dp), shape = RoundedCornerShape(6.dp), sizePx = 160)
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Column(Modifier.weight(1f)) {
            Text(item.title, style = OndaraTheme.type.bodyStrong, maxLines = 1)
            if (item.artist.isNotBlank()) Text(item.artist, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
        }
        if (item.video) Icon(OndaraIcons.Video, "Video", tint = OndaraTheme.colors.onMuted, size = 18.dp)
    }
}

internal fun clock(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val hours = total / 3600
    val minutes = total % 3600 / 60
    val seconds = total % 60
    return if (hours > 0) String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds) else String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
}

private const val SEARCH_MAX = 120
