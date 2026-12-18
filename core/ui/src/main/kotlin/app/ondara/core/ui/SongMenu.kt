package app.ondara.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.DownloadRepository
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.model.likesPlaylist
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Acciones comunes sobre una canción, compartidas por todas las pantallas. */
@HiltViewModel
class SongActionsViewModel @Inject constructor(
    private val library: LibraryRepository,
    private val downloads: DownloadRepository,
    private val player: PlayerController,
    private val settings: SettingsRepository,
    private val taste: app.ondara.core.domain.taste.TasteRepository? = null,
) : ViewModel() {
    val playlists = library.playlists().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val favorites = library.favorites().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun isFavorite(songId: String): Flow<Boolean> = library.isFavorite(songId)

    fun download(songId: String): Flow<DownloadInfo?> = downloads.download(songId)

    fun toggleFavorite(song: Song) = viewModelScope.launch { library.toggleFavorite(song) }

    fun playNext(song: Song) = player.playNext(song)

    fun addToQueue(songs: List<Song>) = player.addToQueue(songs)

    fun startRadio(song: Song) = player.startRadio(song)

    fun toggleDownload(song: Song, current: DownloadInfo?) = viewModelScope.launch {
        when (current?.status) {
            null -> downloads.enqueue(listOf(song), settings.settings.first().downloadQuality)
            DownloadStatus.FAILED, DownloadStatus.NO_SPACE, DownloadStatus.AT_LIMIT, DownloadStatus.PAUSED -> downloads.enqueue(listOf(song), current.quality)
            DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> downloads.pause(song.id)
            DownloadStatus.COMPLETED -> downloads.remove(song.id)
        }
    }

    fun downloadAll(songs: List<Song>) = viewModelScope.launch { downloads.enqueue(songs, settings.settings.first().downloadQuality) }

    fun addToPlaylist(playlistId: String, song: Song) = viewModelScope.launch { library.addToPlaylist(playlistId, listOf(song)) }

    /** «Tus me gusta» no alterna: si una canción ya estaba marcada, se queda marcada. */
    fun addToLikes(songs: List<Song>) = viewModelScope.launch { songs.filterNot { it.isLocal }.forEach { library.addFavorite(it) } }

    fun createPlaylist(name: String, songs: List<Song>) = viewModelScope.launch { library.createPlaylist(name, songs) }

    /** «No me interesa»: deja de recomendarse esta canción y sus otras versiones (v9). */
    fun dislike(song: Song) = viewModelScope.launch { taste?.dislike(song) }

    fun lessOfArtist(name: String) = viewModelScope.launch { taste?.lessOfArtist(name) }

    fun moreLike(song: Song) = viewModelScope.launch { taste?.moreLike(song) }

    val canTuneTaste: Boolean get() = taste != null

    /** Canciones de una playlist, para dibujar su mosaico de portadas en el selector. */
    fun playlistSongs(playlistId: String): Flow<List<Song>> = library.playlistSongs(playlistId)
}

@Composable
fun MenuAction(
    icon: ImageVector,
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    emoji: String? = null,
) {
    Row(
        modifier.fillMaxWidth().pressable(haptic = true, onClick = onClick)
            .heightIn(min = OndaraTheme.spacing.touch + 4.dp).padding(horizontal = OndaraTheme.spacing.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (emoji != null) {
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                Text(emoji, style = OndaraTheme.type.headline.copy(fontSize = 18.sp))
            }
        } else {
            Icon(icon, null, tint = if (active) OndaraTheme.colors.accent else OndaraTheme.colors.onBackground, size = 22.dp)
        }
        Spacer(Modifier.width(OndaraTheme.spacing.lg))
        Text(text, style = OndaraTheme.type.headline, maxLines = 1)
    }
}

/**
 * Hoja de acciones de una canción: favorito, cola, radio, descarga, playlists y navegación.
 * Uso: `var menu by remember { mutableStateOf<Song?>(null) }` y `menu?.let { SongMenuSheet(it, { menu = null }, …) }`.
 */
@Composable
fun SongMenuSheet(
    song: Song,
    onDismiss: () -> Unit,
    onArtist: (String) -> Unit = {},
    onAlbum: (String) -> Unit = {},
    extra: @Composable () -> Unit = {},
    viewModel: SongActionsViewModel = hiltViewModel(),
    streamDetails: String? = null,
) {
    val favorite by remember(song.id) { if (song.isLocal) flowOf(false) else viewModel.isFavorite(song.id) }.collectAsStateWithLifecycle(false)
    val download by remember(song.id) { if (song.isLocal) flowOf(null) else viewModel.download(song.id) }.collectAsStateWithLifecycle(null)
    var choosingPlaylist by remember { mutableStateOf(false) }
    if (choosingPlaylist) {
        PlaylistPickerSheet(listOf(song), onDismiss = onDismiss, viewModel = viewModel)
        return
    }
    OndaraSheet(onDismiss) {
        Row(Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Artwork(song.thumbnailUrl, Modifier.size(56.dp))
            Spacer(Modifier.width(OndaraTheme.spacing.md))
            Column {
                Text(song.title, style = OndaraTheme.type.title, maxLines = 1)
                Text(song.artistLine, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
                streamDetails?.let { Text(it, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1) }
            }
        }
        if (!song.isLocal) {
            MenuAction(if (favorite) OndaraIcons.HeartFilled else OndaraIcons.Heart, if (favorite) "Quitar de Tus me gusta" else "Añadir a Tus me gusta", { viewModel.toggleFavorite(song) }, active = favorite)
        }
        MenuAction(OndaraIcons.Queue, "Reproducir a continuación", { viewModel.playNext(song); onDismiss() })
        MenuAction(OndaraIcons.Add, "Añadir a la cola", { viewModel.addToQueue(listOf(song)); onDismiss() })
        if (!song.isLocal) MenuAction(OndaraIcons.Radio, "Iniciar radio", { viewModel.startRadio(song); onDismiss() })
        MenuAction(OndaraIcons.Playlist, "Añadir a playlist", { choosingPlaylist = true })
        if (!song.isLocal) DownloadAction(download) { viewModel.toggleDownload(song, download) }
        song.artists.firstOrNull { it.id != null }?.let { artist ->
            MenuAction(OndaraIcons.Person, "Ir a ${artist.name}", { onDismiss(); onArtist(artist.id!!) })
        }
        song.album?.let { album -> MenuAction(OndaraIcons.Album, "Ir al álbum", { onDismiss(); onAlbum(album.id) }) }
        extra()
        // Ajuste fino de recomendaciones (v9). Se guarda en el dispositivo; se deshace desde Ajustes › Personalización.
        if (!song.isLocal && viewModel.canTuneTaste) {
            MenuAction(OndaraIcons.Wave, "Recomendar más contenido similar", { viewModel.moreLike(song); onDismiss() })
            MenuAction(OndaraIcons.Close, "No me interesa", { viewModel.dislike(song); onDismiss() })
            song.artists.firstOrNull()?.let { artist ->
                MenuAction(OndaraIcons.Close, "Recomendar menos a ${artist.name}", { viewModel.lessOfArtist(artist.name); onDismiss() })
            }
        }
    }
}

@Composable
private fun DownloadAction(download: DownloadInfo?, onClick: () -> Unit) {
    val status = download?.status
    MenuAction(
        if (status == DownloadStatus.COMPLETED) OndaraIcons.Downloaded else OndaraIcons.Download,
        when (status) {
            null -> "Descargar"
            DownloadStatus.COMPLETED -> "Eliminar descarga"
            DownloadStatus.FAILED -> "Descarga fallida · Reintentar"
            DownloadStatus.NO_SPACE -> "Espacio insuficiente · Reintentar"
            DownloadStatus.AT_LIMIT -> "Tope de descargas alcanzado · Reintentar"
            DownloadStatus.PAUSED -> "En pausa · Reanudar"
            DownloadStatus.QUEUED -> "En cola · Pausar"
            else -> "Descargando ${(download.progress * 100).toInt()} % · Pausar"
        },
        onClick,
        active = status == DownloadStatus.COMPLETED,
    )
}

/** Elige una playlist local (o crea una) para añadir [songs]. */
@Composable
fun PlaylistPickerSheet(songs: List<Song>, onDismiss: () -> Unit, viewModel: SongActionsViewModel = hiltViewModel()) {
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        NameDialog("Nueva playlist", "Crear", onDismiss = onDismiss) { name ->
            viewModel.createPlaylist(name, songs)
            onDismiss()
        }
        return
    }
    OndaraSheet(onDismiss, title = "Añadir a playlist", scrollContent = false) {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            val spotify = OndaraTheme.spotifyChrome
            if (songs.any { !it.isLocal }) {
                if (spotify) {
                    val likes = likesPlaylist(favorites)
                    SpotifyPlaylistOption(
                        playlist = likes,
                        artworkUrls = likes.artworkUrls,
                        title = "Tus me gusta",
                        subtitle = playlistPickerSubtitle(favorites.size),
                        onClick = {
                            viewModel.addToLikes(songs)
                            onDismiss()
                        },
                    )
                } else {
                    MenuAction(
                        OndaraIcons.HeartFilled,
                        if (favorites.isEmpty()) "Tus me gusta" else "Tus me gusta · ${favorites.size}",
                        {
                            viewModel.addToLikes(songs)
                            onDismiss()
                        },
                    )
                }
            }
            if (spotify) {
                SpotifyNewPlaylistOption { creating = true }
            } else {
                MenuAction(OndaraIcons.Add, "Nueva playlist", { creating = true }, active = true)
            }
            playlists.forEach { playlist: Playlist ->
                val onAdd = {
                    songs.forEach { viewModel.addToPlaylist(playlist.id, it) }
                    onDismiss()
                }
                if (spotify) {
                    val covers by viewModel.playlistSongs(playlist.id).collectAsStateWithLifecycle(emptyList())
                    SpotifyPlaylistOption(
                        playlist = playlist,
                        artworkUrls = playlistCoverUrls(playlist, covers),
                        title = playlist.title,
                        subtitle = playlistPickerSubtitle(playlist.songCount),
                        onClick = onAdd,
                    )
                } else {
                    MenuAction(OndaraIcons.Playlist, "${playlist.title} · ${playlist.songCount ?: 0}", onAdd)
                }
            }
        }
    }
}

/** Subtítulo del selector: «Playlist · 3 canciones», en singular cuando solo hay una. */
internal fun playlistPickerSubtitle(count: Int?): String {
    val songs = count ?: 0
    return if (songs == 1) "Playlist · 1 canción" else "Playlist · $songs canciones"
}

/** Hasta cuatro portadas de las canciones, para el mosaico de la fila. */
private fun playlistCoverUrls(playlist: Playlist, songs: List<Song>): List<String> =
    songs.asSequence().mapNotNull { it.thumbnailUrl }.filter { it.isNotBlank() }.distinct().take(4).toList()
        .ifEmpty { playlist.artworkUrls }

/** Fila de playlist del selector con su carátula, como en Spotify. */
@Composable
private fun SpotifyPlaylistOption(
    playlist: Playlist,
    artworkUrls: List<String>,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    PickerRow(title, subtitle, onClick) {
        val cover = Modifier.size(48.dp)
        if (artworkUrls.isEmpty()) {
            Artwork(null, cover, shape = OndaraTheme.shapes.small, sizePx = 160)
        } else {
            MixCover(playlist.id, playlist.title, cover, OndaraTheme.shapes.small, artworkUrls, showTitle = false)
        }
    }
}

/** Fila «Nueva playlist» con el cuadro «+», para no romper el ritmo de las carátulas. */
@Composable
private fun SpotifyNewPlaylistOption(onClick: () -> Unit) {
    PickerRow("Nueva playlist", "Crear una lista con esta canción", onClick) {
        Box(
            Modifier.size(48.dp).clip(OndaraTheme.shapes.small).background(OndaraTheme.colors.surfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OndaraIcons.Add, null, tint = OndaraTheme.colors.onBackground, size = 22.dp)
        }
    }
}

@Composable
private fun PickerRow(title: String, subtitle: String, onClick: () -> Unit, cover: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(haptic = true, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = OndaraTheme.spacing.screen, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        cover()
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Column(Modifier.weight(1f)) {
            Text(title, style = OndaraTheme.type.bodyStrong.copy(fontSize = 16.sp), maxLines = 1)
            Text(subtitle, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 1)
        }
    }
}

/** Diálogo con un campo de texto (crear/renombrar playlist, contraseñas…). */
@Composable
fun NameDialog(
    title: String,
    confirm: String,
    onDismiss: () -> Unit,
    initial: String = "",
    placeholder: String = "Nombre",
    password: Boolean = false,
    allowEmpty: Boolean = false,
    text: String? = null,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    OndaraDialog(title, onDismiss, confirm, { onConfirm(value.trim()) }, text = text, confirmEnabled = allowEmpty || value.isNotBlank()) {
        OndaraTextField(value, { value = it }, Modifier.fillMaxWidth(), placeholder = placeholder, password = password)
    }
}
