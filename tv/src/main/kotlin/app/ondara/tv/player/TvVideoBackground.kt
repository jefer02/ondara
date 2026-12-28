package app.ondara.tv.player

import app.ondara.core.data.ApplicationScope
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.VideoModeController
import app.ondara.core.domain.VideoModeState
import app.ondara.core.model.PlayerState
import app.ondara.tv.TvPerformanceGovernor
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Vídeo de fondo de «Reproduciendo» en la TV. Reutiliza el modo vídeo del teléfono (`VideoModeController`: un
 * ExoPlayer silenciado sincronizado con el audio) y solo decide **cuándo** pedirlo:
 *
 * - Solo con la pantalla «Reproduciendo» visible y el ajuste activo. Al salir se apaga del todo y se libera el
 *   reproductor de vídeo: en una caja de 2 GB no se deja un decodificador ocupado por un vídeo que nadie ve.
 * - Busca el vídeo oficial también para canciones de audio. Si no hay, se queda la portada, sin avisos.
 * - Si la carga falla (p. ej. un 403 de un enlace caducado, que el controlador ya descarta de la caché) reintenta
 *   **una vez** con un enlace nuevo; si vuelve a fallar no insiste hasta la siguiente canción.
 * - Calidad: la que decodifica el hardware sin pasar de la pantalla (720p en una caja de 720p).
 */
@Singleton
class TvVideoBackground @Inject constructor(
    private val video: VideoModeController,
    private val player: PlayerController,
    private val settings: SettingsRepository,
    private val governor: TvPerformanceGovernor,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** Lo que suena se puso desde Videos (modo vídeo): ver [watching]. */
    val watching: StateFlow<Boolean> =
        player.state.map { it.watching }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, false)

    // Interruptores del modo vídeo: valen solo para esa sesión y no tocan los ajustes guardados.
    private val watchVideo = MutableStateFlow(true)
    private val watchLyrics = MutableStateFlow(false)

    val videoEnabled: StateFlow<Boolean> = combine(settings.settings.map { it.tvBackgroundVideo }, watching, watchVideo, ::stageSwitch)
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, true)
    val lyricsEnabled: StateFlow<Boolean> = combine(settings.settings.map { it.tvLyrics }, watching, watchLyrics, ::stageSwitch)
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, true)

    val state: StateFlow<VideoModeState> get() = video.state
    val videoSize: StateFlow<Pair<Int, Int>> get() = video.videoSize

    private val screenVisible = MutableStateFlow(false)

    /** Canción cuyo vídeo ya se reintentó tras un fallo (solo se toca en el hilo principal). */
    private var retriedSong: String? = null

    /** El vídeo se está viendo: la app apaga brillos y animaciones continuas mientras tanto (`TvTheme.videoPlaying`). */
    val playing: StateFlow<Boolean> = combine(video.state, screenVisible) { s, visible -> visible && s is VideoModeState.Playing }
        .distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, false)

    init {
        // El controlador de vídeo maneja un ExoPlayer: solo se le habla desde el hilo principal. El ámbito de la app
        // corre en Dispatchers.Default, así que todo lo que lo toca va a Main. `Main` y no `Main.immediate`: el
        // controlador publica el estado *antes* de ejecutar los efectos de la transición; si reaccionáramos en línea
        // (p. ej. reintentar tras un Error), su Release posterior cancelaría la carga recién pedida y quedaría
        // «Cargando» para siempre.
        scope.launch(Dispatchers.Main) {
            video.setOfficialVideoSearch(true)
            val songId = player.state.map { it.current?.id }.distinctUntilChanged()
            val wanted = combine(videoEnabled, screenVisible) { enabled, visible -> enabled && visible }
            combine(wanted, video.state, video.available, songId) { want, s, available, id -> Snapshot(want, s, available, id) }
                .collect(::reconcile)
        }
    }

    /** Lo llama la pantalla al mostrarse y al ocultarse (también al pasar la app a segundo plano). */
    fun setScreenVisible(visible: Boolean) {
        screenVisible.value = visible
        video.setVisible(visible)
    }

    fun setSurface(surface: Any?) = video.setSurface(surface)
    fun clearSurface(surface: Any) = video.clearSurface(surface)

    /**
     * Empieza una sesión del modo vídeo (desde la pantalla Videos): vídeo encendido y letra apagada aunque los ajustes
     * digan otra cosa. Se llama antes de poner la cola.
     */
    fun startWatching() {
        watchVideo.value = true
        watchLyrics.value = false
    }

    fun toggleVideo() {
        if (watching.value) {
            watchVideo.value = !watchVideo.value
        } else {
            scope.launch { settings.update { it.copy(tvBackgroundVideo = !it.tvBackgroundVideo) } }
        }
    }

    fun toggleLyrics() {
        if (watching.value) {
            watchLyrics.value = !watchLyrics.value
        } else {
            scope.launch { settings.update { it.copy(tvLyrics = !it.tvLyrics) } }
        }
    }

    private data class Snapshot(val want: Boolean, val state: VideoModeState, val available: Boolean, val songId: String?)

    private fun reconcile(s: Snapshot) {
        val failed = s.state as? VideoModeState.Error
        val action = videoAction(s.want, s.state, s.available, s.songId, retried = failed != null && retriedSong == failed.songId)
        if (action == VideoAction.TOGGLE) {
            if (failed != null) retriedSong = failed.songId
            if (s.want) video.setQuality(governor.videoMaxHeight)
            video.toggle()
        }
    }
}

/**
 * Tipo del `PlaybackContext` de lo que se pone desde la pantalla Videos. Es la marca del **modo vídeo** de
 * «Reproduciendo»: vídeo a pantalla completa, letra oculta y modo ambiente antes. Va en el estado del reproductor, así
 * que poner otra cosa (desde Inicio, desde el teléfono) lo apaga sola y una cola restaurada lo conserva.
 */
const val TV_WATCH_CONTEXT = "TvVideos"

/** Lo que suena se puso desde Videos. */
val PlayerState.watching: Boolean get() = context?.type == TV_WATCH_CONTEXT

/** Interruptor efectivo de Video o Letra: en modo vídeo manda el de la sesión; si no, el ajuste guardado. O(1). */
internal fun stageSwitch(setting: Boolean, watching: Boolean, session: Boolean): Boolean = if (watching) session else setting

internal enum class VideoAction { NONE, TOGGLE }

/**
 * Qué hacer con el modo vídeo para acercarlo a lo deseado ([want]). Pura y O(1). Con la carga en curso no se toca
 * (la máquina ignora el cambio mientras carga; al terminar llega otro estado y se decide entonces). Un error se
 * reintenta una vez en la misma canción ([retried] = ya se hizo) y otra vez al cambiar de canción: nunca en bucle.
 */
internal fun videoAction(want: Boolean, state: VideoModeState, available: Boolean, songId: String?, retried: Boolean = false): VideoAction = when {
    want && state == VideoModeState.Off && available -> VideoAction.TOGGLE
    want && state is VideoModeState.Error && available && (state.songId != songId || !retried) -> VideoAction.TOGGLE
    !want && (state is VideoModeState.Playing || state is VideoModeState.Unavailable) -> VideoAction.TOGGLE
    else -> VideoAction.NONE
}
