package app.ondara.feature.player

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.PerformanceGovernor
import app.ondara.core.domain.perf.LIGHT_VIDEO_HEIGHT
import app.ondara.core.model.PerformanceTier
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.VideoModeController
import app.ondara.core.domain.VideoModeState
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.CanvasController
import app.ondara.core.model.UserSettings
import app.ondara.core.model.CanvasState
import app.ondara.core.model.CanvasSurfaces
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.RemoteSession
import app.ondara.core.domain.displayed
import app.ondara.core.domain.displayedPlayer
import app.ondara.core.domain.displayedPositionFlow
import app.ondara.core.domain.displayedPositionMs
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.model.StreamInfo
import app.ondara.core.ui.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@androidx.compose.runtime.Immutable
data class PlayerUiState(
    val player: PlayerState = PlayerState(),
    val favorite: Boolean = false,
    /** Canción a la que se refiere [favorite]: la animación de Me gusta solo celebra cambios sobre la misma. */
    val favoriteSongId: String? = null,
    val canvas: CanvasState = CanvasState.Idle,
    val canvasSurfaces: CanvasSurfaces = CanvasSurfaces(),
    val settings: UserSettings = UserSettings(),
    val streamInfo: StreamInfo? = null,
    val videoMode: VideoModeState = VideoModeState.Off,
    /** La canción actual tiene vídeo: solo entonces aparece el selector "Canción · Vídeo". */
    val videoAvailable: Boolean = false,
    val videoNotice: String? = null,
    val videoSize: Pair<Int, Int> = 0 to 0,
    val videoQualities: List<Int> = emptyList(),
    /**
     * La música suena en un televisor (Ondara Connect): [player] es lo que suena allí y lo que solo existe en el
     * reproductor del teléfono (calidad, vídeo, canvas, ecualizador, temporizador, aleatorio, repetir, editar la cola)
     * se oculta o se desactiva (decisión 170).
     */
    val remote: RemoteSession? = null,
)

sealed interface PlayerEvent {
    data class SeekBy(val deltaMs: Long) : PlayerEvent
    data object NotInterested : PlayerEvent
    data object TogglePlayerLyrics : PlayerEvent
    data class VideoQuality(val maxHeight: Int) : PlayerEvent
    data class CanvasActive(val active: Boolean) : PlayerEvent

    /** La cola o la letra a pantalla completa tapan el fondo: el clip se libera mientras tanto. */
    data class CanvasCovered(val covered: Boolean) : PlayerEvent
    data class CanvasSurface(val slot: Int, val surface: Any?) : PlayerEvent
    data object TogglePlay : PlayerEvent
    data object Next : PlayerEvent
    data object Previous : PlayerEvent
    data class SeekFraction(val fraction: Float) : PlayerEvent
    data object ToggleShuffle : PlayerEvent
    data object CycleRepeat : PlayerEvent
    data object ToggleFavorite : PlayerEvent
    data class SkipTo(val index: Int) : PlayerEvent
    data class MoveQueueItem(val from: Int, val to: Int) : PlayerEvent
    data class RemoveQueueItem(val index: Int) : PlayerEvent
    data class SleepTimer(val minutes: Int?) : PlayerEvent
    data object ToggleVideoMode : PlayerEvent
    data class VideoSurface(val surface: Any?) : PlayerEvent
    data class VideoSurfaceGone(val surface: Any) : PlayerEvent
    data class VideoVisible(val visible: Boolean) : PlayerEvent
    data object VideoNoticeShown : PlayerEvent
}

@HiltViewModel
class PlayerViewModel @Inject constructor(
    private val player: PlayerController,
    private val library: LibraryRepository,
    private val canvas: CanvasController,
    private val settings: SettingsRepository,
    private val video: VideoModeController,
    private val governor: PerformanceGovernor,
    private val remote: RemotePlayback,
) : MviViewModel<PlayerUiState, PlayerEvent, Nothing>(PlayerUiState()) {
    /** Lo que se muestra: el televisor si hay sesión, si no el reproductor local tal cual. */
    private val shown = remote.displayed(player.state)

    init {
        viewModelScope.launch { canvas.surfaces.collect { setState { copy(canvasSurfaces = it) } } }
        viewModelScope.launch {
            combine(canvas.state, remote.session) { clip, session -> if (session == null) clip else CanvasState.Idle }
                .collect { setState { copy(canvas = it) } }
        }
        viewModelScope.launch { settings.settings.collect { setState { copy(settings = it) } } }
        viewModelScope.launch {
            combine(player.state, remote.session) { local, session -> displayedPlayer(local, session) to session }
                .collect { (displayedState, session) -> setState { copy(player = displayedState, remote = session) } }
        }
        // La calidad del flujo es la del teléfono, no la de la TV: con sesión no se muestra.
        viewModelScope.launch {
            combine(player.streamInfo, remote.session) { info, session -> info.takeIf { session == null } }
                .collect { setState { copy(streamInfo = it) } }
        }
        viewModelScope.launch {
            // El clip de fondo es de la canción local: al empezar una sesión se suelta.
            remote.session.map { it != null }.distinctUntilChanged().drop(1).collect { setCanvasActive() }
        }
        viewModelScope.launch { video.state.collect { setState { copy(videoMode = it) } } }
        viewModelScope.launch { video.available.collect { setState { copy(videoAvailable = it) } } }
        viewModelScope.launch { video.notice.collect { setState { copy(videoNotice = it) } } }
        viewModelScope.launch { video.videoSize.collect { setState { copy(videoSize = it) } } }
        viewModelScope.launch { video.qualities.collect { setState { copy(videoQualities = it) } } }
        viewModelScope.launch {
            // Calidad automática según el nivel: 540p en LIGHT y 480p en MINIMAL (decodificar 1080p satura la gama baja).
            combine(settings.settings, governor.tier) { prefs, tier ->
                when {
                    prefs.videoQuality != 0 -> prefs.videoQuality
                    tier == PerformanceTier.MINIMAL -> MINIMAL_VIDEO_HEIGHT
                    tier == PerformanceTier.LIGHT -> LIGHT_VIDEO_HEIGHT
                    else -> 0
                }
            }.distinctUntilChanged().collect(video::setQuality)
        }
        viewModelScope.launch {
            shown.map { it.current?.takeUnless(Song::isLocal)?.id }.distinctUntilChanged()
                .flatMapLatest { id -> if (id == null) flowOf(null to false) else library.isFavorite(id).map { id to it } }
                .collect { (id, favorite) -> setState { copy(favorite = favorite, favoriteSongId = id) } }
        }
    }

    fun positionMs(): Long = remote.displayedPositionMs(player)

    /**
     * Una sola instancia: antes cada recomposición de `PlayerHost` creaba un flujo nuevo y la barra de progreso
     * reiniciaba su suscripción (y volvía a 0 un instante) en cada redibujado.
     */
    private val position: Flow<Long> = remote.displayedPositionFlow(player, 500)

    fun positionFlow(): Flow<Long> = position

    private fun toggleFavorite() {
        state.value.player.current?.takeUnless(Song::isLocal)?.let { song -> viewModelScope.launch { library.toggleFavorite(song) } }
    }

    private var canvasWanted = false
    private var canvasCovered = false

    private fun setCanvasActive(active: Boolean = canvasWanted) {
        canvasWanted = active
        if (active && !canvasCovered && remote.session.value == null) canvas.start() else canvas.stop()
    }

    override fun onCleared() {
        canvas.stop()
        super.onCleared()
    }

    private fun onQueueEvent(event: PlayerEvent) {
        // Con sesión la cola que se ve es la de la TV: tocar una fila salta allí; editarla no está disponible.
        if (remote.session.value != null) {
            if (event is PlayerEvent.SkipTo) remote.skipTo(event.index)
            return
        }
        when (event) {
            PlayerEvent.NotInterested -> player.removeQueueItem(state.value.player.currentIndex)
            is PlayerEvent.SkipTo -> player.skipToIndex(event.index)
            is PlayerEvent.MoveQueueItem -> player.moveQueueItem(event.from, event.to)
            is PlayerEvent.RemoveQueueItem -> player.removeQueueItem(event.index)
            else -> Unit
        }
    }

    override fun onEvent(event: PlayerEvent) {
        when (event) {
            is PlayerEvent.SeekBy -> player.seekBy(event.deltaMs)
            PlayerEvent.TogglePlayerLyrics -> viewModelScope.launch { settings.update { it.copy(playerLyrics = !it.playerLyrics) } }
            is PlayerEvent.VideoQuality -> viewModelScope.launch { settings.update { it.copy(videoQuality = event.maxHeight) } }
            is PlayerEvent.CanvasActive -> setCanvasActive(event.active)
            is PlayerEvent.CanvasCovered -> { canvasCovered = event.covered; setCanvasActive() }
            is PlayerEvent.CanvasSurface -> canvas.setSurface(event.slot, event.surface)
            PlayerEvent.TogglePlay -> player.togglePlayPause()
            PlayerEvent.Next -> player.next()
            PlayerEvent.Previous -> player.previous()
            is PlayerEvent.SeekFraction -> player.seekTo((state.value.player.durationMs * event.fraction).toLong())
            PlayerEvent.ToggleShuffle, PlayerEvent.CycleRepeat -> onModeEvent(event)
            PlayerEvent.ToggleFavorite -> toggleFavorite()
            PlayerEvent.NotInterested, is PlayerEvent.SkipTo, is PlayerEvent.MoveQueueItem, is PlayerEvent.RemoveQueueItem -> onQueueEvent(event)
            // El temporizador sigue funcionando con la TV: al acabar la pausa a ella (gancho de redirección).
            is PlayerEvent.SleepTimer -> player.setSleepTimer(event.minutes)
            PlayerEvent.ToggleVideoMode, is PlayerEvent.VideoSurface, is PlayerEvent.VideoSurfaceGone, is PlayerEvent.VideoVisible, PlayerEvent.VideoNoticeShown -> onVideoEvent(event)
        }
    }

    /** Aleatorio y repetir son del teléfono: con la TV no viajan (el protocolo no los tiene) y no se tocan aquí. */
    private fun onModeEvent(event: PlayerEvent) {
        if (remote.session.value != null) return
        if (event == PlayerEvent.ToggleShuffle) player.toggleShuffle() else player.cycleRepeat()
    }

    private fun onVideoEvent(event: PlayerEvent) {
        when (event) {
            PlayerEvent.ToggleVideoMode -> if (remote.session.value == null) video.toggle()
            is PlayerEvent.VideoSurface -> video.setSurface(event.surface)
            is PlayerEvent.VideoSurfaceGone -> video.clearSurface(event.surface)
            is PlayerEvent.VideoVisible -> video.setVisible(event.visible)
            PlayerEvent.VideoNoticeShown -> video.consumeNotice()
            else -> Unit
        }
    }
}

private const val MINIMAL_VIDEO_HEIGHT = 480
