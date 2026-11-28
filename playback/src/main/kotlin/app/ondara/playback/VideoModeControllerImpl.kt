package app.ondara.playback

import android.content.Context
import android.util.Log
import android.view.Surface
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.ondara.core.domain.DriftCorrector
import app.ondara.core.domain.LruMap
import app.ondara.core.domain.LyricsRepository
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.VideoModeController
import app.ondara.core.domain.VideoModeEffect
import app.ondara.core.domain.VideoModeEvent
import app.ondara.core.domain.VideoModeMachine
import app.ondara.core.domain.VideoModeState
import app.ondara.core.domain.isMusicVideo
import app.ondara.core.model.Song
import app.ondara.source.resolver.ResolvedVideo
import app.ondara.source.resolver.StreamResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Modo vídeo: un único ExoPlayer **silenciado** (pista de audio desactivada) reproduce el vídeo completo
 * mientras el audio sigue en el reproductor principal, sin cortes. Toda transición pasa por
 * [VideoModeMachine]; este controlador solo ejecuta sus efectos. Cada carga es un `Job` que se cancela al
 * cambiar de canción, así que nunca queda el vídeo de otra canción ni un reproductor huérfano.
 * La sincronía se corrige cada 500 ms con [DriftCorrector].
 */
@OptIn(UnstableApi::class)
@Singleton
class VideoModeControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audio: PlayerController,
    private val resolver: StreamResolver,
    lyrics: LyricsRepository,
    private val mediaCache: CanvasMediaCache,
) : VideoModeController {
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val finder = YouTubeCanvasProvider(resolver, lyrics) { true }
    private val _state = MutableStateFlow<VideoModeState>(VideoModeState.Off)
    override val state: StateFlow<VideoModeState> = _state.asStateFlow()
    private val _available = MutableStateFlow(false)
    override val available: StateFlow<Boolean> = _available.asStateFlow()
    private val _notice = MutableStateFlow<String?>(null)
    override val notice: StateFlow<String?> = _notice.asStateFlow()
    private val _videoSize = MutableStateFlow(0 to 0)
    override val videoSize: StateFlow<Pair<Int, Int>> = _videoSize.asStateFlow()

    /** Id del vídeo encontrado por canción (`null` = no tiene). LRU de 64, O(1). Las URLs las cachea el resolver con su TTL. */
    private data class Found(val videoId: String?)
    private val videos = LruMap<String, Found>(64)
    private var player: ExoPlayer? = null
    private var surface: Surface? = null
    private var load: Job? = null
    private var sync: Job? = null
    private var lookup: Job? = null
    private var visible = true
    private var currentSong: Song? = null

    init {
        main.launch {
            audio.state.map { it.current }.distinctUntilChanged { a, b -> a?.id == b?.id }.collect(::onSong)
        }
        main.launch {
            audio.state.map { it.isPlaying }.distinctUntilChanged().collect { playing -> player?.playWhenReady = playing && visible }
        }
    }

    override fun toggle() = dispatch(VideoModeEvent.Toggle(currentSong?.id, _available.value))

    override fun setSurface(surface: Any?) {
        this.surface = surface as? Surface
        player?.setVideoSurface(this.surface)
    }

    override fun clearSurface(surface: Any) {
        if (this.surface !== surface) return
        this.surface = null
        player?.clearVideoSurface()
    }

    /** En segundo plano el vídeo se pausa (el audio sigue); al volver se re-sincroniza con un seek. */
    override fun setVisible(visible: Boolean) {
        this.visible = visible
        val p = player ?: return
        if (visible) {
            p.seekTo(audio.positionMs())
            p.playWhenReady = audio.state.value.isPlaying
        } else {
            p.playWhenReady = false
        }
    }

    override fun consumeNotice() {
        _notice.value = null
    }

    private fun onSong(song: Song?) {
        currentSong = song
        lookup?.cancel()
        _available.value = false
        if (song == null || song.isLocal) {
            dispatch(VideoModeEvent.SongChanged(song?.id, hasVideo = false))
            return
        }
        lookup = main.launch {
            val video = findVideo(song)
            if (currentSong?.id != song.id) return@launch
            _available.value = video != null
            dispatch(VideoModeEvent.SongChanged(song.id, hasVideo = video != null))
        }
    }

    private suspend fun findVideo(song: Song): ResolvedVideo? {
        videos[song.id]?.let { found ->
            val id = found.videoId ?: return null
            return withContext(Dispatchers.IO) { resolver.resolveVideo(id) }
        }
        val video = try {
            withContext(Dispatchers.IO) {
                if (song.isMusicVideo()) resolver.resolveVideo(song.id)?.takeIf { it.hasVideo && !it.isArtTrack }
                else finder.findVideo(song)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Sin vídeo para ${song.id}: ${e.message}")
            null
        }
        videos[song.id] = Found(video?.videoId)
        return video
    }

    private fun dispatch(event: VideoModeEvent) {
        val transition = VideoModeMachine.reduce(_state.value, event)
        _state.value = transition.state
        transition.effects.forEach(::run)
    }

    private fun run(effect: VideoModeEffect) {
        when (effect) {
            VideoModeEffect.Release -> release(full = _state.value == VideoModeState.Off)
            is VideoModeEffect.Load -> start(effect.songId)
            is VideoModeEffect.Notify -> _notice.value = effect.message
        }
    }

    private fun start(songId: String) {
        load?.cancel()
        load = main.launch {
            val song = currentSong?.takeIf { it.id == songId } ?: return@launch
            val video = findVideo(song)
            val stream = video?.videoOnly ?: video?.muxed
            if (stream == null) {
                dispatch(VideoModeEvent.Failed(songId, "sin stream de vídeo"))
                return@launch
            }
            val p = ensurePlayer()
            p.setMediaItem(MediaItem.Builder().setUri(stream.url).setMediaId(songId).build())
            p.prepare()
            p.seekTo(audio.positionMs())
            p.playWhenReady = audio.state.value.isPlaying && visible
            sync?.cancel()
            sync = main.launch { syncLoop(p) }
        }
    }

    private fun ensurePlayer(): ExoPlayer = player ?: ExoPlayer.Builder(context)
        .setMediaSourceFactory(DefaultMediaSourceFactory(mediaCache.factory))
        .build().also { p ->
            p.volume = 0f
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            p.setVideoSurface(surface)
            p.addListener(object : Player.Listener {
                override fun onRenderedFirstFrame() {
                    p.currentMediaItem?.mediaId?.let { dispatch(VideoModeEvent.FirstFrame(it)) }
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    _videoSize.value = videoSize.width to videoSize.height
                }

                override fun onPlayerError(error: PlaybackException) {
                    val id = p.currentMediaItem?.mediaId ?: return
                    Log.w(TAG, "Fallo de vídeo en $id", error)
                    currentSong?.let { song -> videos[song.id]?.videoId?.let(resolver::invalidateVideo) }
                    dispatch(VideoModeEvent.Failed(id, error.errorCodeName))
                }
            })
            player = p
        }

    /** Audio manda: velocidad 0,98–1,02× para desfases pequeños y seek solo en los grandes. O(1) por paso. */
    private suspend fun syncLoop(p: ExoPlayer) {
        while (main.isActive) {
            delay(SYNC_MS)
            if (!visible || p.playbackState != Player.STATE_READY) continue
            when (val action = DriftCorrector.correct(audio.positionMs(), p.currentPosition)) {
                is DriftCorrector.Action.Speed -> if (p.playbackParameters.speed != action.speed) p.playbackParameters = PlaybackParameters(action.speed)
                is DriftCorrector.Action.Seek -> p.seekTo(action.positionMs)
                DriftCorrector.Action.Keep -> Unit
            }
        }
    }

    /**
     * Cancela la carga y la sincronía. Al cambiar de canción el reproductor se **reutiliza** (stop); solo se
     * libera al salir del modo vídeo. Nunca hay más de uno ni quedan huérfanos.
     */
    private fun release(full: Boolean) {
        load?.cancel()
        sync?.cancel()
        load = null
        sync = null
        if (full) {
            player?.release()
            player = null
        } else {
            player?.run { stop(); clearMediaItems() }
        }
        _videoSize.value = 0 to 0
    }

    private companion object {
        const val TAG = "OndaraVideo"
        const val SYNC_MS = 500L
    }
}
