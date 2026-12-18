package app.ondara.feature.playlist

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.*
import app.ondara.core.model.*
import app.ondara.core.ui.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class PlaylistUiState(
    val loading: Boolean = true,
    val playlist: Playlist? = null,
    val songs: List<Song> = emptyList(),
    val error: String? = null,
    val saved: Boolean = false,
    val pinned: Boolean = false,
    val unmatched: Int = 0,
    val continuation: String? = null,
    /** Interruptor de descarga automática de «Tus me gusta». */
    val autoDownloadLikes: Boolean = true,
    /** Estado de descarga por canción, para el check de las filas de Spotify. */
    val downloadInfo: Map<String, DownloadInfo> = emptyMap(),
)

sealed interface PlaylistEvent {
    data class Load(val id: String, val retry: Boolean = false) : PlaylistEvent
    data class Play(val index: Int, val shuffle: Boolean = false) : PlaylistEvent
    data object PlayAll : PlaylistEvent

    /** El botón verde de la cabecera alterna pausa/reanudar la lista o empieza a reproducirla. */
    data object TogglePlay : PlaylistEvent

    /** Enciende o apaga el aleatorio sin reiniciar la lista. */
    data object ToggleShuffle : PlaylistEvent
    data object Share : PlaylistEvent
    data object Download : PlaylistEvent
    data object ToggleDownload : PlaylistEvent
    data object SaveCopy : PlaylistEvent
    data object Save : PlaylistEvent
    data object Pin : PlaylistEvent
    data object Radio : PlaylistEvent
    data class Rename(val name: String) : PlaylistEvent
    data object Delete : PlaylistEvent
    data class Remove(val songId: String) : PlaylistEvent
    data class Move(val from: Int, val to: Int) : PlaylistEvent
    data class SetAutoDownloadLikes(val enabled: Boolean) : PlaylistEvent
    data class AddSongs(val songs: List<Song>) : PlaylistEvent
}

sealed interface PlaylistEffect {
    data class Share(val text: String) : PlaylistEffect
    data object Closed : PlaylistEffect
    data class Saved(val id: String) : PlaylistEffect
    data class Message(val text: String) : PlaylistEffect
}

/** Carga listas locales, remotas y virtuales sin permitir editar estas últimas. */
@HiltViewModel
class PlaylistViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val player: PlayerController,
    private val downloads: DownloadRepository,
    private val settings: SettingsRepository,
    private val personal: PersonalRepository,
    private val sync: SyncRepository,
) : MviViewModel<PlaylistUiState, PlaylistEvent, PlaylistEffect>(PlaylistUiState()) {
    private var id: String? = null
    private var loadJob: Job? = null
    private var pagesJob: Job? = null
    private val editable: Boolean get() = state.value.playlist?.isLocal == true && id?.let { !MixIds.isVirtual(it) } == true
    private val likes: Boolean get() = id == MixIds.FAVORITES
    private fun PlayerState.belongsToPlaylist(): Boolean = id != null && queue.isNotEmpty() && context?.id == id

    /**
     * El botón de aleatorio se ilumina solo cuando la cola que suena es esta lista y está barajada,
     * así refleja el estado real del reproductor y no reinicia la reproducción.
     */
    val shuffleOn: StateFlow<Boolean> = combine(player.state, state) { playing, ui ->
        ui.songs.isNotEmpty() && playing.shuffle && playing.belongsToPlaylist()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** Esta lista es la cola que tiene cargada el reproductor, aunque esté en pausa. */
    val isCurrentQueue: StateFlow<Boolean> = combine(player.state, state) { playing, ui ->
        ui.songs.isNotEmpty() && playing.belongsToPlaylist()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** El botón verde muestra pausa en cuanto la lista está sonando (o cargando para sonar). */
    val playing: StateFlow<Boolean> = combine(player.state, isCurrentQueue) { current, same ->
        same && current.isPlayingOrBuffering
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    @Suppress("CyclomaticComplexMethod")
    override fun onEvent(event: PlaylistEvent) {
        when (event) {
            is PlaylistEvent.Load -> load(event.id, event.retry)
            is PlaylistEvent.Play -> play(event)
            PlaylistEvent.PlayAll -> playAll()
            PlaylistEvent.TogglePlay -> togglePlay()
            PlaylistEvent.ToggleShuffle -> toggleShuffle()
            PlaylistEvent.Share -> share()
            PlaylistEvent.Download -> downloadAll(state.value)
            PlaylistEvent.ToggleDownload -> toggleDownload(state.value)
            PlaylistEvent.SaveCopy -> saveCopy()
            PlaylistEvent.Save -> toggleSave()
            PlaylistEvent.Pin -> togglePin()
            PlaylistEvent.Radio -> state.value.songs.firstOrNull { !it.isLocal }?.let { player.startRadio(it) }
            is PlaylistEvent.SetAutoDownloadLikes -> setAutoDownloadLikes(event.enabled)
            is PlaylistEvent.AddSongs -> addSongs(event.songs)
            is PlaylistEvent.Remove -> if (likes) removeLike(event.songId) else edit(event)
            is PlaylistEvent.Rename, PlaylistEvent.Delete, is PlaylistEvent.Move -> edit(event)
        }
    }

    private fun context() = PlaybackContext("Playlist", state.value.playlist?.title.orEmpty(), id)

    /** El botón Aleatorio sortea el arranque. Al pulsar una fila, incluso la primera, manda la selección. */
    private fun play(event: PlaylistEvent.Play) {
        val songs = state.value.songs
        val playing = player.state.value
        when {
            event.shuffle -> withCompletePlaylist { player.play(it, shuffle = true, context = context()) }
            songs.isEmpty() -> notifyEmpty()
            playing.belongsToPlaylist() && playing.shuffle -> withCompletePlaylist { player.playShuffledFrom(it, event.index, context()) }
            else -> player.play(songs, event.index, context = context())
        }
    }

    private fun playAll() {
        val songs = state.value.songs
        if (songs.isEmpty()) notifyEmpty() else player.play(songs, context = context())
    }

    /** El botón verde reanuda o pausa esta cola o empieza una nueva con la lista en orden. */
    private fun togglePlay() {
        if (player.state.value.belongsToPlaylist() && state.value.songs.isNotEmpty()) player.togglePlayPause() else playAll()
    }

    /**
     * Alterna el aleatorio sin reiniciar: si esta lista ya es la cola, la baraja (o restaura su
     * orden) manteniendo la canción actual; si no, empieza a sonar en orden aleatorio.
     */
    private fun toggleShuffle() {
        val snapshot = state.value
        when {
            !player.state.value.belongsToPlaylist() -> play(PlaylistEvent.Play(0, shuffle = true))
            snapshot.songs.isEmpty() -> notifyEmpty()
            player.state.value.shuffle || snapshot.continuation == null -> player.toggleShuffle()
            else -> withCompletePlaylist { songs ->
                // Una cola ya editada por el usuario es autónoma. Solo completamos el prefijo intacto.
                if (player.state.value.queue == snapshot.songs) player.addToQueue(songs.drop(snapshot.songs.size))
                player.toggleShuffle()
            }
        }
    }

    /** Comparte las páginas leídas con la pantalla y las próximas reproducciones de esta misma lista. */
    private fun withCompletePlaylist(start: (List<Song>) -> Unit) {
        val snapshot = state.value
        if (snapshot.continuation == null) {
            if (snapshot.songs.isEmpty()) notifyEmpty() else start(snapshot.songs)
            return
        }
        pagesJob = viewModelScope.launch {
            val tracks = try {
                player.pendingPlayback.load { allSongs(snapshot) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emit(PlaylistEffect.Message("No se pudo completar la playlist. Vuelve a intentarlo."))
                return@launch
            }
            if (state.value.songs === snapshot.songs && state.value.continuation == snapshot.continuation) {
                setState { copy(songs = tracks, continuation = null) }
            }
            if (tracks.isEmpty()) notifyEmpty() else start(tracks)
        }
    }

    private fun notifyEmpty() = viewModelScope.launch {
        emit(PlaylistEffect.Message(emptyPlaylistNotice(likes, state.value.loading)))
    }

    private fun saveCopy() = viewModelScope.launch {
        emit(PlaylistEffect.Saved(library.createPlaylist(state.value.playlist?.title.orEmpty(), state.value.songs)))
    }

    private fun toggleSave() = viewModelScope.launch {
        state.value.playlist?.let { playlist ->
            val item = MusicItem.PlaylistItem(playlist)
            if (editable || likes) library.togglePin(item) else library.toggleSaved(item)
        }
    }

    private fun togglePin() = viewModelScope.launch {
        state.value.playlist?.let { library.togglePin(MusicItem.PlaylistItem(it)) }
    }

    /** Quitar de «Tus me gusta» apaga el mismo corazón que el resto de la app. */
    private fun removeLike(songId: String) = viewModelScope.launch {
        state.value.songs.firstOrNull { it.id == songId }?.let { library.toggleFavorite(it) }
    }

    /** Guarda el interruptor; al activarlo encola las canciones que ya están en la lista. */
    private fun setAutoDownloadLikes(enabled: Boolean) = viewModelScope.launch {
        settings.update { it.copy(autoDownloadLikes = enabled) }
        if (!enabled || !likes) return@launch
        val songs = state.value.songs.filterNot { it.isLocal }
        if (songs.isEmpty()) return@launch
        val result = downloads.enqueue(songs, settings.settings.first().downloadQuality)
        emit(PlaylistEffect.Message(result.notice() ?: "Descargando ${songs.size} canciones de Tus me gusta"))
    }

    /** Añade al corazón en «Tus me gusta» o a la playlist local; la hoja ya filtró duplicados. */
    private fun addSongs(songs: List<Song>) = viewModelScope.launch {
        val playable = songs.filterNot { it.isLocal }
        if (playable.isEmpty()) return@launch
        when {
            likes -> playable.forEach { library.addFavorite(it) }
            editable -> id?.let { library.addToPlaylist(it, playable) }
        }
    }

    /** La bolita de la cabecera alterna: descarga, pausa lo que baja y reanuda lo pausado. */
    private fun toggleDownload(snapshot: PlaylistUiState) = viewModelScope.launch {
        val infos = snapshot.songs.mapNotNull { snapshot.downloadInfo[it.id] }
        val active = infos.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        if (active.isNotEmpty()) {
            active.forEach { downloads.pause(it.song.id) }
            emit(PlaylistEffect.Message("Descarga en pausa"))
            return@launch
        }
        val paused = infos.filter { it.status == DownloadStatus.PAUSED }
        if (paused.isNotEmpty()) {
            downloads.enqueue(paused.map { it.song }, settings.settings.first().downloadQuality)
                .notice()?.let { emit(PlaylistEffect.Message(it)) }
            return@launch
        }
        downloadAll(snapshot)
    }

    /** O(n) canciones y O(p) tokens. No elimina canciones repetidas entre páginas. */
    private suspend fun allSongs(snapshot: PlaylistUiState): List<Song> = withContext(Dispatchers.IO) {
        val songs = snapshot.songs.toMutableList()
        val seen = mutableSetOf<String>()
        var token = snapshot.continuation
        while (token != null) {
            ensureActive()
            check(seen.add(token)) { "El catálogo repitió una página de la playlist" }
            val (page, next) = catalog.playlistContinuation(token)
            songs.addAll(page)
            token = next
        }
        songs
    }

    private fun downloadAll(snapshot: PlaylistUiState) = viewModelScope.launch {
        try {
            val songs = allSongs(snapshot)
            downloads.enqueue(songs, settings.settings.first().downloadQuality).notice()?.let { emit(PlaylistEffect.Message(it)) }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            setState { copy(error = error.message ?: "No se pudo descargar la playlist") }
        }
    }

    /** Compartir una lista local recorre sus canciones: O(n) tiempo y espacio para el texto. */
    private fun share() {
        val playlist = state.value.playlist ?: return
        val text = if (editable || MixIds.isVirtual(playlist.id)) {
            playlistShareText(playlist.title, state.value.songs)
        } else "https://music.youtube.com/playlist?list=${Uri.encode(playlist.id.removePrefix("VL"))}"
        viewModelScope.launch { emit(PlaylistEffect.Share(text)) }
    }

    private fun edit(event: PlaylistEvent) {
        val current = id?.takeIf { editable } ?: return
        viewModelScope.launch {
            when (event) {
                is PlaylistEvent.Rename -> library.renamePlaylist(current, event.name)
                PlaylistEvent.Delete -> { library.deletePlaylist(current); emit(PlaylistEffect.Closed) }
                is PlaylistEvent.Remove -> library.removeFromPlaylist(current, event.songId)
                is PlaylistEvent.Move -> library.movePlaylistSong(current, event.from, event.to)
                else -> Unit
            }
        }
    }

    private fun load(playlistId: String, retry: Boolean) {
        if (id == playlistId && !retry) return
        id = playlistId
        loadJob?.cancel()
        pagesJob?.cancel()
        setState { PlaylistUiState() }
        loadJob = viewModelScope.launch {
            launch { library.isSaved("p:$playlistId").collect { setState { copy(saved = it) } } }
            launch { library.isPinned("p:$playlistId").collect { setState { copy(pinned = it) } } }
            launch { sync.unmatched().collect { setState { copy(unmatched = it.size) } } }
            launch { settings.settings.collect { prefs -> setState { copy(autoDownloadLikes = prefs.autoDownloadLikes) } } }
            launch { downloads.downloads().collect { list -> setState { copy(downloadInfo = list.associateBy { it.song.id }) } } }
            if (playlistId == MixIds.FAVORITES) launch {
                library.favorites().collect { songs ->
                    val page = state.value.playlist
                    setState {
                        copy(
                            loading = false,
                            songs = songs,
                            playlist = page?.copy(
                                songCount = songs.size,
                                artworkUrls = songs.asSequence().mapNotNull { it.thumbnailUrl }.filter { it.isNotBlank() }.distinct().take(4).toList(),
                            ),
                        )
                    }
                }
            }
            try {
            when {
                MixIds.isVirtual(playlistId) -> loadVirtual(playlistId)
                else -> {
                    val stored = library.playlist(playlistId).first()
                    if (stored?.isLocal == true || playlistId.startsWith("local_")) loadLocal(playlistId)
                    else loadRemote(playlistId)
                }
            }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                setState { copy(loading = false, error = error.message ?: "No se pudo cargar la playlist") }
            }
        }
    }

    private suspend fun loadVirtual(playlistId: String) {
        try {
            val page = personal.virtualPlaylist(playlistId)
            if (page == null) setState { copy(loading = false, error = "No se encontró este mix") }
            else {
                setState { copy(loading = false, playlist = page.playlist, songs = page.songs, error = null) }
                library.recordOpened(MusicItem.PlaylistItem(page.playlist))
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            setState { copy(loading = false, error = error.message ?: "No se pudo cargar el mix") }
        }
    }

    private suspend fun loadLocal(playlistId: String) {
        var recorded = false
        combine(library.playlist(playlistId), library.playlistSongs(playlistId)) { p, s -> p to s }
            .catch { setState { copy(loading = false, error = it.message) } }.collect { (p, s) ->
                setState { copy(loading = false, playlist = p, songs = s, error = if (p == null) "La playlist ya no existe" else null) }
                if (p != null && !recorded) {
                    recorded = true
                    library.recordOpened(MusicItem.PlaylistItem(p))
                }
            }
    }

    private suspend fun loadRemote(playlistId: String) {
        var recorded = false
        catalog.playlist(playlistId).catch { setState { copy(loading = false, error = it.message) } }.collect { res ->
            when (res) {
                Resource.Loading -> setState { copy(loading = true) }
                is Resource.Success -> {
                    val playlist = res.data.playlist
                    setState { copy(loading = false, playlist = playlist, songs = res.data.songs, continuation = res.data.continuation, error = null) }
                    if (!recorded) {
                        recorded = true
                        library.recordOpened(MusicItem.PlaylistItem(playlist))
                    }
                }
                is Resource.Error -> setState { copy(loading = false, error = res.message) }
            }
        }
    }
}

/** Aviso al darle a reproducir en una lista vacía o que todavía se está cargando. */
internal fun emptyPlaylistNotice(likes: Boolean, loading: Boolean): String = when {
    loading -> "Cargando la playlist…"
    likes -> "Añade canciones a Tus me gusta"
    else -> "Esta playlist está vacía"
}

@Composable
fun PlaylistScreen(playlistId: String, onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: PlaylistViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val shuffling by viewModel.shuffleOn.collectAsStateWithLifecycle()
    val playing by viewModel.playing.collectAsStateWithLifecycle()
    var menu by remember(playlistId) { mutableStateOf<Pair<Int, Song>?>(null) }
    var renaming by remember(playlistId) { mutableStateOf(false) }
    var deleting by remember(playlistId) { mutableStateOf(false) }
    var info by remember(playlistId) { mutableStateOf(false) }
    var more by remember(playlistId) { mutableStateOf(false) }
    var adding by remember(playlistId) { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(playlistId) { viewModel.onEvent(PlaylistEvent.Load(playlistId)) }
    CollectEffects(viewModel.effects) {
        when (it) {
            is PlaylistEffect.Share -> context.startActivity(
                Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it.text), "Compartir"),
            )
            PlaylistEffect.Closed -> onNavigate(Nav.Back)
            is PlaylistEffect.Saved -> onNavigate(Nav.Playlist(it.id))
            is PlaylistEffect.Message -> android.widget.Toast.makeText(context, it.text, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val playlist = state.playlist
    val likes = playlistId == MixIds.FAVORITES
    val local = playlist?.isLocal == true && !MixIds.isVirtual(playlistId)
    val starred = if (local || likes) state.pinned else state.saved
    val count = when {
        MixIds.isVirtual(playlistId) && !likes -> null
        state.songs.size == 1 -> "1 canción"
        else -> "${state.songs.size} canciones"
    }

    // En «Tus me gusta» el subtítulo ya cuenta las canciones: no se repite en la meta.
    val author = playlist?.author.takeUnless { likes }
    val meta = listOfNotNull(author, count,
        formatDuration(state.songs.sumOf { it.durationSec }).ifEmpty { null }).joinToString(" · ")
    val spotify = OndaraTheme.spotifyChrome
    val covers = remember(playlist, state.songs) {
        (state.songs.asSequence().mapNotNull { it.thumbnailUrl } + playlist?.artworkUrls.orEmpty().asSequence())
            .filter { it.isNotBlank() }.distinct().take(4).toList()
    }
    val cover: @Composable (Modifier) -> Unit = { area ->
        if (covers.size == 4) {
            Column(area) {
                repeat(2) { row ->
                    Row(Modifier.weight(1f)) {
                        repeat(2) { col -> Artwork(covers[row * 2 + col], Modifier.weight(1f).fillMaxHeight(), shape = RectangleShape, sizePx = 480) }
                    }
                }
            }
        } else if (MixIds.isVirtual(playlistId) && covers.isEmpty() && playlist?.thumbnailUrl == null) {
            MixCover(playlistId, playlist?.title.orEmpty(), area, RectangleShape, showTitle = false)
        } else Artwork(playlist?.thumbnailUrl ?: covers.firstOrNull(), area, shape = RectangleShape, sizePx = 720)
    }
    var searching by remember(playlistId) { mutableStateOf(false) }
    var query by remember(playlistId) { mutableStateOf("") }
    val indices = remember(state.songs, query) {
        state.songs.indices.filter { query.isBlank() || state.songs[it].let { song ->
            song.title.contains(query, true) || song.artistLine.contains(query, true)
        } }
    }
    val coverUrl = playlist?.thumbnailUrl ?: state.songs.firstOrNull()?.thumbnailUrl?.takeUnless { MixIds.isVirtual(playlistId) }
    val infos = state.downloadInfo
    val downloadedCount = state.songs.count { infos[it.id]?.status == DownloadStatus.COMPLETED }
    val allDownloaded = state.songs.isNotEmpty() && downloadedCount == state.songs.size
    val pausedDownload = !allDownloaded && state.songs.any { infos[it.id]?.status == DownloadStatus.PAUSED }
    val playlistProgress = spotifyDownloadProgress(state.songs, infos)

    /** Play y aleatorio se atenúan mientras la lista todavía se está cargando. */
    val canPlay = state.songs.isNotEmpty() || !state.loading
    val shuffleDescription = if (shuffling) "Desactivar aleatorio" else "Reproducir en aleatorio"
    val sourceLabel = when (playlist?.source) {
        PlaylistSource.SPOTIFY -> "De Spotify"
        PlaylistSource.YOUTUBE -> "De YouTube Music"
        else -> null
    }
    val detailBody: LazyListScope.() -> Unit = {
        if (spotify) {
            if (likes || local) item(key = "spotify-add", contentType = "action") {
                SpotifyAddRow(if (likes) "Añadir a Tus me gusta" else "Añadir a esta playlist", { adding = true })
            }
        }
        if (likes && !spotify) item(key = "likes-auto-download", contentType = "action") {
            GlassCard {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.md, vertical = OndaraTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Descargar automáticamente", style = OndaraTheme.type.bodyStrong)
                        Text(
                            "Al darle al corazón, la canción se descarga sola.",
                            style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted,
                        )
                    }
                    OndaraSwitch(state.autoDownloadLikes, { viewModel.onEvent(PlaylistEvent.SetAutoDownloadLikes(it)) })
                }
            }
        }
        if (state.loading && state.songs.isEmpty()) items(8, key = { "sk$it" }, contentType = { "skeleton" }) { SongRowSkeleton() }
        if (local && playlist.source == PlaylistSource.SPOTIFY && state.unmatched > 0) item(key = "unmatched", contentType = "action") {
            GlassCard { GlassPillButton("${state.unmatched} canciones sin coincidencia · Revisar", { onNavigate(Nav.Unmatched) }) }
        }
        if (searching) item(key = "search") {
            OndaraTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen), placeholder = "Buscar canción o artista")
        }
        if (searching && indices.isEmpty() && state.songs.isNotEmpty()) item { Text("Sin coincidencias", Modifier.padding(OndaraTheme.spacing.screen)) }
        items(indices.size, key = { "song-${indices[it]}-${state.songs[indices[it]].id}" }, contentType = { "song" }) { row ->
            val i = indices[row]
            if (spotify) {
                SpotifySongRow(
                    state.songs[i],
                    onClick = { viewModel.onEvent(PlaylistEvent.Play(i)) },
                    onMore = { menu = i to state.songs[i] },
                    downloaded = infos[state.songs[i].id]?.status == DownloadStatus.COMPLETED,
                )
            } else {
                ImmersiveSongRow(state.songs[i], { viewModel.onEvent(PlaylistEvent.Play(i)) }, { menu = i to state.songs[i] })
            }
        }
        if (!state.loading && (state.songs.isEmpty() || state.error != null)) item(key = "empty", contentType = "empty") {
            EmptyState(OndaraIcons.Playlist, if (state.error != null) "No se pudo abrir la playlist" else "Playlist vacía",
                message = state.error ?: if (likes) "Toca el corazón en cualquier canción o usa «Añadir canciones»." else "Añade canciones desde su menú.")
            if (state.error != null) OndaraButton("Reintentar", { viewModel.onEvent(PlaylistEvent.Load(playlistId, true)) })
        }
    }
    if (spotify) {
        SpotifyDetail(
            imageUrl = coverUrl,
            title = playlist?.title.orEmpty(),
            kind = sourceLabel,
            meta = meta,
            onBack = { onNavigate(Nav.Back) }, modifier = modifier,
            topActions = {
                if (playlist != null) {
                    SpotifyIconButton(OndaraIcons.Share, "Compartir playlist", { viewModel.onEvent(PlaylistEvent.Share) })
                    SpotifyIconButton(OndaraIcons.More, "Más opciones", { more = true })
                }
            },
            centerActions = {
                if (playlist != null) {
                    SpotifyDownloadBubble(
                        onClick = { viewModel.onEvent(PlaylistEvent.ToggleDownload) },
                        downloaded = allDownloaded,
                        progress = playlistProgress,
                        paused = pausedDownload,
                        contentDescription = when {
                            allDownloaded -> "Playlist descargada"
                            pausedDownload -> "Reanudar descarga"
                            else -> "Descargar playlist"
                        },
                    )
                    Spacer(Modifier.weight(1f))
                    SpotifyIconButton(
                        OndaraIcons.Shuffle, shuffleDescription,
                        { viewModel.onEvent(PlaylistEvent.ToggleShuffle) },
                        tint = if (shuffling) OndaraTheme.colors.accent else OndaraTheme.colors.onBackground,
                        size = 24.dp,
                        enabled = canPlay,
                    )
                    Spacer(Modifier.width(OndaraTheme.spacing.lg))
                    SpotifyPlayButton(
                        { viewModel.onEvent(PlaylistEvent.TogglePlay) },
                        enabled = canPlay,
                        playing = playing,
                    )
                }
            },
        ) { detailBody() }
    } else {
        ImmersiveDetail(
            imageUrl = covers.firstOrNull() ?: playlist?.thumbnailUrl,
            cover = cover, compactCover = cover,
            title = playlist?.title.orEmpty(), meta = meta,
            onBack = { onNavigate(Nav.Back) }, modifier = modifier,
            topActions = {
                if (playlist != null) {
                    GlassIconButton(OndaraIcons.More, "Más opciones", { more = true }, size = OndaraTheme.spacing.touch)
                }
            },
            centerActions = {
                if (playlist != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.xs, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm), itemVerticalAlignment = Alignment.CenterVertically) {
                        GlassPillButton("Reproducir", { viewModel.onEvent(PlaylistEvent.PlayAll) },
                            modifier = Modifier.heightIn(min = OndaraTheme.spacing.touch), filled = true, icon = OndaraIcons.Play)
                        GlassIconButton(OndaraIcons.Shuffle, "Aleatorio", { viewModel.onEvent(PlaylistEvent.Play(0, true)) })
                        GlassIconButton(OndaraIcons.Search, "Buscar en la playlist", { searching = !searching; query = "" })
                        if (likes || local) GlassIconButton(OndaraIcons.Add, "Añadir canciones", { adding = true }, size = OndaraTheme.spacing.touch)
                        GlassIconButton(if (starred) OndaraIcons.StarFilled else OndaraIcons.Star,
                            when {
                                likes || local -> if (starred) "Desfijar de Fijados" else "Fijar en Fijados"
                                starred -> "Quitar de guardados"
                                else -> "Guardar playlist"
                            },
                            { viewModel.onEvent(if (likes || local) PlaylistEvent.Pin else PlaylistEvent.Save) }, size = OndaraTheme.spacing.touch)
                    }
                }
            },
        ) { detailBody() }
    }
    if (info) AboutSheet("Acerca de ${playlist?.title.orEmpty()}", meta + when {
        playlist?.source == PlaylistSource.SPOTIFY -> "\n\nImportada de Spotify"
        playlist?.source == PlaylistSource.YOUTUBE -> "\n\nPlaylist de YouTube Music"
        likes -> "\n\nSe actualiza con el corazón · Puedes añadir canciones desde la cabecera"
        else -> if (MixIds.isVirtual(playlistId)) "\n\nMix personal de Ondara · Solo lectura" else "\n\nPlaylist de Ondara"
    }) { info = false }
    if (more) OndaraSheet({ more = false }, title = playlist?.title) {
        if (state.songs.any { !it.isLocal }) {
            MenuAction(OndaraIcons.Download, "Descargar todo", { viewModel.onEvent(PlaylistEvent.Download); more = false })
        }
        if (likes && spotify) {
            AutoDownloadMenuAction(state.autoDownloadLikes) { viewModel.onEvent(PlaylistEvent.SetAutoDownloadLikes(it)) }
        }
        MenuAction(OndaraIcons.Star, if (state.pinned) "Desfijar de Fijados" else "Fijar en Fijados", { viewModel.onEvent(PlaylistEvent.Pin); more = false })
        MenuAction(OndaraIcons.Add, "Guardar copia en la biblioteca", { viewModel.onEvent(PlaylistEvent.SaveCopy); more = false })
        if (state.songs.any { !it.isLocal }) {
            MenuAction(OndaraIcons.Radio, "Iniciar radio", { viewModel.onEvent(PlaylistEvent.Radio); more = false })
        }
        if (local) {
            MenuAction(OndaraIcons.Edit, "Renombrar", { renaming = true; more = false })
            MenuAction(OndaraIcons.Delete, "Eliminar playlist", { deleting = true; more = false })
        }
        if (!spotify) {
            MenuAction(OndaraIcons.Info, "Información de playlist", { more = false; info = true })
            MenuAction(OndaraIcons.Share, "Compartir playlist", { more = false; viewModel.onEvent(PlaylistEvent.Share) })
        }
    }
    menu?.let { (index, song) ->
        SongMenuSheet(
            song, { menu = null }, { onNavigate(Nav.Artist(it)) }, { onNavigate(Nav.Album(it)) },
            extra = {
                if (likes) {
                    MenuAction(OndaraIcons.HeartFilled, "Quitar de Tus me gusta", { viewModel.onEvent(PlaylistEvent.Remove(song.id)); menu = null })
                }
                if (local) {
                    if (index > 0) MenuAction(OndaraIcons.ChevronDown, "Subir una posición", { viewModel.onEvent(PlaylistEvent.Move(index, index - 1)); menu = null })
                    if (index < state.songs.lastIndex) MenuAction(OndaraIcons.ChevronDown, "Bajar una posición", { viewModel.onEvent(PlaylistEvent.Move(index, index + 1)); menu = null })
                    MenuAction(OndaraIcons.Delete, "Quitar de esta playlist", { viewModel.onEvent(PlaylistEvent.Remove(song.id)); menu = null })
                }
            },
        )
    }
    if (adding) {
        AddSongsSheet(
            title = if (likes) "Añadir a Tus me gusta" else "Añadir a ${playlist?.title.orEmpty()}",
            existingIds = state.songs.mapTo(HashSet()) { it.id },
            onAdd = { songs -> viewModel.onEvent(PlaylistEvent.AddSongs(songs)) },
            onDismiss = { adding = false },
        )
    }
    if (renaming) NameDialog("Renombrar playlist", "Guardar", { renaming = false }, initial = playlist?.title.orEmpty()) {
        viewModel.onEvent(PlaylistEvent.Rename(it))
        renaming = false
    }
    if (deleting) {
        OndaraDialog("¿Eliminar playlist?", { deleting = false }, "Eliminar", { deleting = false; viewModel.onEvent(PlaylistEvent.Delete) }, text = "Las canciones no se borran de tus favoritos ni de tus descargas.")
    }
}

/**
 * Fila de «Más opciones» de Tus me gusta en Spotify: misma línea que las acciones del menú,
 * con el conmutador de descarga automática al final. Al tocarla se alterna sin cerrar la hoja.
 */
@Composable
private fun AutoDownloadMenuAction(enabled: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .pressable(haptic = true) { onCheckedChange(!enabled) }
            .heightIn(min = OndaraTheme.spacing.touch + 4.dp)
            .padding(horizontal = OndaraTheme.spacing.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            OndaraIcons.Download, null,
            tint = if (enabled) OndaraTheme.colors.accent else OndaraTheme.colors.onBackground,
            size = 22.dp,
        )
        Spacer(Modifier.width(OndaraTheme.spacing.lg))
        Text(
            "Descargar automáticamente",
            Modifier.weight(1f),
            style = OndaraTheme.type.headline, maxLines = 1,
        )
        OndaraSwitch(enabled, onCheckedChange)
    }
}
