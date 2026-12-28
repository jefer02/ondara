package app.ondara.core.domain

import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs

/** Modo vídeo del reproductor (v5): el fondo pasa del clip en bucle al vídeo completo, sin tocar el audio. */
sealed interface VideoModeState {
    data object Off : VideoModeState

    /** Cargando: se mantiene el fondo actual hasta el primer fotograma. */
    data class Loading(val songId: String) : VideoModeState
    data class Playing(val songId: String) : VideoModeState

    /** La canción actual no tiene vídeo: fondo normal; el modo sigue pedido. */
    data class Unavailable(val songId: String) : VideoModeState
    data class Error(val songId: String, val message: String) : VideoModeState

    /** El usuario sigue en modo vídeo al cambiar de canción, salvo si la carga falló. */
    val requested: Boolean get() = this !is Off && this !is Error
}

sealed interface VideoModeEvent {
    /** Toque en el selector. [hasVideo] = la canción actual tiene vídeo conocido. */
    data class Toggle(val songId: String?, val hasVideo: Boolean) : VideoModeEvent
    data class SongChanged(val songId: String?, val hasVideo: Boolean) : VideoModeEvent
    data class FirstFrame(val songId: String) : VideoModeEvent
    data class Failed(val songId: String, val message: String) : VideoModeEvent
}

/** Lo que el controlador debe hacer tras una transición. */
sealed interface VideoModeEffect {
    data class Load(val songId: String) : VideoModeEffect

    /** Cancela la carga en curso (`Job.cancel()`) y detiene el reproductor de vídeo. */
    data object Release : VideoModeEffect
    data class Notify(val message: String) : VideoModeEffect
}

data class VideoModeTransition(val state: VideoModeState, val effects: List<VideoModeEffect> = emptyList())

/**
 * Máquina de estados explícita y pura del modo vídeo. O(1) por evento.
 *
 * - Off → Toggle con vídeo → Loading (+Load). Sin vídeo, el selector ni se muestra: se ignora.
 * - Loading → Toggle repetido: se **ignora** (no se duplican reproductores ni cargas).
 * - Loading/Playing → Toggle → Off (+Release).
 * - Loading(id) → FirstFrame(id) → Playing(id) (crossfade en la UI). Un FirstFrame de otra canción se ignora.
 * - Cualquier estado pedido → SongChanged con vídeo → Loading(nuevo) (+Release +Load); sin vídeo →
 *   Unavailable (+Release), que vuelve a Loading en cuanto otra canción tenga vídeo.
 * - Loading/Playing(id) → Failed(id) → Error (+Release); el audio sigue y el usuario puede volver a pedir vídeo.
 */
object VideoModeMachine {
    fun reduce(state: VideoModeState, event: VideoModeEvent): VideoModeTransition = when (event) {
        is VideoModeEvent.Toggle -> toggle(state, event)
        is VideoModeEvent.SongChanged -> songChanged(state, event)
        is VideoModeEvent.FirstFrame ->
            if (state is VideoModeState.Loading && state.songId == event.songId) VideoModeTransition(VideoModeState.Playing(event.songId))
            else VideoModeTransition(state)
        is VideoModeEvent.Failed -> when {
            state is VideoModeState.Loading && state.songId == event.songId ||
                state is VideoModeState.Playing && state.songId == event.songId ->
                VideoModeTransition(VideoModeState.Error(event.songId, event.message), listOf(VideoModeEffect.Release, VideoModeEffect.Notify("No se pudo cargar el vídeo. El audio sigue disponible.")))
            else -> VideoModeTransition(state)
        }
    }

    private fun toggle(state: VideoModeState, event: VideoModeEvent.Toggle): VideoModeTransition = when (state) {
        is VideoModeState.Loading -> VideoModeTransition(state)
        is VideoModeState.Playing -> VideoModeTransition(VideoModeState.Off, listOf(VideoModeEffect.Release))
        VideoModeState.Off, is VideoModeState.Unavailable, is VideoModeState.Error -> {
            val id = event.songId
            when {
                state is VideoModeState.Unavailable -> VideoModeTransition(VideoModeState.Off, listOf(VideoModeEffect.Release))
                id == null || !event.hasVideo -> VideoModeTransition(state)
                else -> VideoModeTransition(VideoModeState.Loading(id), listOf(VideoModeEffect.Load(id)))
            }
        }
    }

    private fun songChanged(state: VideoModeState, event: VideoModeEvent.SongChanged): VideoModeTransition {
        if (!state.requested) return VideoModeTransition(state)
        val id = event.songId ?: return VideoModeTransition(VideoModeState.Off, listOf(VideoModeEffect.Release))
        val current = when (state) {
            is VideoModeState.Loading -> state.songId
            is VideoModeState.Playing -> state.songId
            else -> null
        }
        if (current == id && event.hasVideo) return VideoModeTransition(state)
        return if (event.hasVideo) {
            VideoModeTransition(VideoModeState.Loading(id), listOf(VideoModeEffect.Release, VideoModeEffect.Load(id)))
        } else {
            VideoModeTransition(VideoModeState.Unavailable(id), listOf(VideoModeEffect.Release))
        }
    }
}

/**
 * Corrección de deriva del vídeo silenciado respecto al audio, que manda. O(1).
 * - |deriva| ≤ 40 ms: velocidad 1.
 * - 40 ms < |deriva| ≤ 300 ms: velocidad 1 ± 1–6 % proporcional (alcanza 300 ms en ~5 s), en pasos de 0,5 %
 *   para no reconfigurar el reproductor en cada ciclo.
 * - |deriva| > 300 ms: seek a la posición del audio **más** el retraso aprendido de los seeks anteriores
 *   ([updateLead]): mientras el vídeo vuelve a cargar el audio sigue avanzando, así que hay que apuntar por
 *   delante. Antes solo se saltaba a partir de 1,5 s y la velocidad era ±2 %: un desfase de 1 s tardaba
 *   casi un minuto en corregirse.
 */
object DriftCorrector {
    sealed interface Action {
        data class Speed(val speed: Float) : Action
        data class Seek(val positionMs: Long) : Action
    }

    const val SETTLED_MS = 40L
    const val SEEK_MS = 300L
    const val MAX_ADJUST = 0.06f
    const val INITIAL_LEAD_MS = 400L
    const val MAX_LEAD_MS = 2_500L
    private const val STEP = 0.005f

    fun correct(audioMs: Long, videoMs: Long, leadMs: Long = 0): Action {
        val drift = videoMs - audioMs
        val magnitude = abs(drift)
        return when {
            magnitude <= SETTLED_MS -> Action.Speed(1f)
            magnitude <= SEEK_MS -> {
                val raw = 0.01f + (MAX_ADJUST - 0.01f) * ((magnitude - SETTLED_MS).toFloat() / (SEEK_MS - SETTLED_MS))
                val adjust = (kotlin.math.round(raw / STEP) * STEP).coerceIn(STEP, MAX_ADJUST)
                Action.Speed(if (drift > 0) 1f - adjust else 1f + adjust)
            }
            else -> Action.Seek(audioMs + leadMs)
        }
    }

    /**
     * Ajusta el adelanto de los seeks con lo que se observó al terminar uno: [residualMs] = vídeo − audio en
     * cuanto el vídeo volvió a estar listo (negativo = llegó tarde). Media móvil con peso 0,7. O(1).
     */
    fun updateLead(leadMs: Long, residualMs: Long): Long =
        (leadMs - (residualMs * 0.7f).toLong()).coerceIn(0, MAX_LEAD_MS)
}

/** Controlador del modo vídeo; lo implementa `:playback`. */
interface VideoModeController {
    val state: StateFlow<VideoModeState>

    /** La canción actual tiene vídeo (el selector solo se muestra entonces). */
    val available: StateFlow<Boolean>

    /** Aviso de error al cargar el vídeo musical; `null` tras mostrarlo. */
    val notice: StateFlow<String?>

    /** Proporción del vídeo (ancho, alto) para el recorte; 0 si se desconoce. */
    val videoSize: StateFlow<Pair<Int, Int>>

    fun toggle()
    fun setSurface(surface: Any?)

    /** Suelta [surface] solo si sigue siendo la actual: al pasar del cuadro a pantalla completa la nueva llega antes. */
    fun clearSurface(surface: Any)
    fun setVisible(visible: Boolean)
    fun consumeNotice()

    /** Alturas disponibles para el vídeo actual (p. ej. 1080, 720, 480, 360), de mayor a menor. */
    val qualities: StateFlow<List<Int>>

    /** Tope de altura elegido (0 = automática). Si cambia con el vídeo sonando, recarga en la misma posición. */
    fun setQuality(maxHeight: Int)

    /**
     * Ondara TV: busca también el vídeo oficial de las canciones que no son vídeo (la misma búsqueda que el lienzo).
     * Si no aparece, el estado pasa a [VideoModeState.Unavailable] sin aviso de error. El teléfono no lo activa.
     */
    fun setOfficialVideoSearch(enabled: Boolean) = Unit
}
