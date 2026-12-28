package app.ondara.tv.player

import app.ondara.core.data.ApplicationScope
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.VideoModeController
import app.ondara.core.domain.VideoModeState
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
    val videoEnabled: StateFlow<Boolean> =
        settings.settings.map { it.tvBackgroundVideo }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, true)
    val lyricsEnabled: StateFlow<Boolean> =
        settings.settings.map { it.tvLyrics }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, true)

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

    fun toggleVideo() {
        scope.launch { settings.update { it.copy(tvBackgroundVideo = !it.tvBackgroundVideo) } }
    }

    fun toggleLyrics() {
        scope.launch { settings.update { it.copy(tvLyrics = !it.tvLyrics) } }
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
