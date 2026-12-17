package app.ondara.feature.settings.mixer

import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.audio.MixerReading
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.domain.audio.SoundMixerMeter
import app.ondara.core.model.MixerChannel
import app.ondara.core.model.MixerLayout
import app.ondara.core.model.MixerPreset
import app.ondara.core.model.SoundMixerSettings
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

@Immutable
internal data class MixerUiState(
    val settings: SoundMixerSettings = SoundMixerSettings(),
    val route: MixerRoute = MixerRoute.WAITING,
    val playing: Boolean = false,
    val detail: Int? = null,
    val naming: MixerNaming? = null,
    val reading: MixerReading = MixerReading(),
    val history: List<Float> = emptyList(),
)

internal data class MixerNaming(val id: String?, val name: String)

internal val MixerUiState.mixerStatus: String?
    get() = when {
        !settings.enabled -> "mezclador desactivado"
        !playing -> "sin reproducción"
        else -> when (route) {
            MixerRoute.PCM -> null
            MixerRoute.WAITING -> "esperando la salida de audio"
            MixerRoute.BIT_PERFECT -> "salida bit a bit"
            MixerRoute.DIRECT -> "salida directa"
            MixerRoute.USB -> "salida USB"
            MixerRoute.DSD -> "audio DSD"
            MixerRoute.OFFLOAD -> "decodificación delegada (offload)"
            MixerRoute.TUNNELING -> "reproducción por túnel"
            MixerRoute.UNSUPPORTED -> "formato de audio no compatible"
        }
    }

internal sealed interface MixerEvent {
    data object Back : MixerEvent
    data object Poll : MixerEvent
    data object ResetLoudness : MixerEvent
    data object NewChannel : MixerEvent
    data object ResetMix : MixerEvent
    data object ConfirmName : MixerEvent
    data class Enable(val enabled: Boolean) : MixerEvent
    data class Detail(val id: Int?) : MixerEvent
    data class NamePreset(val preset: MixerPreset?) : MixerEvent
    data object CancelName : MixerEvent
    data class Name(val value: String) : MixerEvent
    data class DeletePreset(val id: String) : MixerEvent
    data class LoadPreset(val id: String) : MixerEvent
    data class Edit(val id: Int, val transform: (MixerChannel) -> MixerChannel) : MixerEvent
    data class Remove(val id: Int) : MixerEvent
}

@HiltViewModel
internal class MixerViewModel @Inject constructor(
    private val repository: SettingsRepository,
    player: PlayerController,
    private val meter: SoundMixerMeter,
) : MviViewModel<MixerUiState, MixerEvent, Nav>(MixerUiState()) {
    private var lastSequence = 0L

    init {
        viewModelScope.launch {
            combine(repository.settings, meter.route, player.state) { prefs, route, playback ->
                Triple(prefs.soundMixer, route, playback.isPlaying)
            }.collect { (mixer, route, playing) ->
                setState { copy(settings = mixer, route = route, playing = playing) }
            }
        }
    }

    fun observeMeters() = meter.observe()
    fun stopMeters() = meter.stop()

    override fun onEvent(event: MixerEvent) {
        when (event) {
            MixerEvent.Back -> emit(Nav.Back)
            MixerEvent.Poll -> syncMeters()
            MixerEvent.ResetLoudness -> {
                meter.resetLoudness()
                setState { copy(reading = MixerReading(), history = emptyList()) }
            }
            MixerEvent.NewChannel -> update(::addChannel)
            MixerEvent.ResetMix -> update { it.editLayout(MixerLayout()).copy(selectedPreset = "") }
            is MixerEvent.Enable -> update { it.copy(enabled = event.enabled) }
            is MixerEvent.Detail -> setState { copy(detail = event.id) }
            is MixerEvent.NamePreset -> setState { copy(naming = MixerNaming(event.preset?.id, event.preset?.name.orEmpty())) }
            MixerEvent.CancelName -> setState { copy(naming = null) }
            is MixerEvent.Name -> setState { copy(naming = naming?.copy(name = event.value.take(40))) }
            MixerEvent.ConfirmName -> save()
            is MixerEvent.DeletePreset -> {
                update { current ->
                    current.copy(
                        presets = current.presets.filterNot { it.id == event.id },
                        selectedPreset = current.selectedPreset.takeUnless { it == event.id }.orEmpty(),
                    )
                }
                setState { copy(naming = null) }
            }
            is MixerEvent.LoadPreset -> update { it.load(event.id) }
            is MixerEvent.Edit -> edit(event)
            is MixerEvent.Remove -> {
                update { removeChannel(it, event.id) }
                setState { copy(detail = null) }
            }
        }
    }

    private fun addChannel(current: SoundMixerSettings): SoundMixerSettings {
        val layout = current.layout
        val id = (0 until MixerChannel.MASTER).firstOrNull { id -> layout.channels.none { it.id == id } } ?: return current
        return current.editLayout(layout.copy(channels = layout.channels + MixerChannel(id)))
    }

    private fun edit(event: MixerEvent.Edit) = update { current ->
        val next = current.layout.edit(event.id, event.transform)
        if (next.signalOrder() == null) current else current.editLayout(next)
    }

    private fun removeChannel(current: SoundMixerSettings, id: Int): SoundMixerSettings {
        val layout = current.layout
        if (layout.channels.size <= 1) return current
        val remaining = layout.channels.filterNot { it.id == id }.map { it.copy(sends = it.sends - id) }
        return current.editLayout(layout.copy(channels = remaining))
    }

    private fun save() {
        val naming = state.value.naming ?: return
        val name = naming.name.trim()
        if (name.isEmpty()) return
        val id = naming.id ?: UUID.randomUUID().toString()
        update { current ->
            if (naming.id == null) current.copy(
                presets = current.presets + MixerPreset(id, name, current.layout),
                selectedPreset = id,
            ) else current.copy(presets = current.presets.map { if (it.id == id) it.copy(name = name) else it })
        }
        setState { copy(naming = null) }
    }

    private fun syncMeters() {
        val update = meter.read() ?: return
        setState {
            // Cuando se pausa, los LED bajan y la sonoridad conserva su última lectura.
            if (update.sequence == 0L) copy(reading = reading.copy(levels = emptyList()))
            else {
                val addSample = lastSequence != update.sequence && update.loudness.momentary.isFinite()
                lastSequence = update.sequence
                copy(reading = update, history = if (addSample) (history + update.loudness.momentary).takeLast(120) else history)
            }
        }
    }

    private fun update(change: (SoundMixerSettings) -> SoundMixerSettings) {
        viewModelScope.launch { repository.update { it.copy(soundMixer = change(it.soundMixer)) } }
    }
}
