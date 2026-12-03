package app.ondara.feature.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AudioEffectsController
import app.ondara.core.model.AudioEffectsState
import app.ondara.core.model.AutoEqEntry
import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.FilterType
import app.ondara.core.model.SimpleEq
import app.ondara.core.model.SpatialEffects
import app.ondara.core.model.ToneEffects
import app.ondara.core.ui.MviViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Curva de respuesta en dB, muestreada en [EqGeometry.FREQUENCIES]. Sin `equals` estructural: cada cálculo es nuevo. */
@Immutable
class ResponseCurve(val db: FloatArray)

data class AudioEffectsUiState(
    val effects: AudioEffectsState = AudioEffectsState(),
    val curve: ResponseCurve = ResponseCurve(FloatArray(EqGeometry.FREQUENCIES.size)),
    /** Banda paramétrica resaltada (la que se arrastra o edita). */
    val selectedBand: Int? = null,
    val autoEqQuery: String = "",
    val autoEqResults: List<AutoEqEntry> = emptyList(),
    val autoEqBusy: Boolean = false,
)

sealed interface AudioEffectsEvent {
    data class Enable(val enabled: Boolean) : AudioEffectsEvent
    data class Mode(val mode: EqMode) : AudioEffectsEvent
    data class Simple(val simple: SimpleEq) : AudioEffectsEvent
    data class Graphic(val index: Int, val db: Float) : AudioEffectsEvent
    data class Band(val index: Int, val band: EqBand) : AudioEffectsEvent
    data object AddBand : AudioEffectsEvent
    data class RemoveBand(val index: Int) : AudioEffectsEvent
    data class SelectBand(val index: Int?) : AudioEffectsEvent
    data object Reset : AudioEffectsEvent
    data class Preset(val id: String) : AudioEffectsEvent
    data class SavePreset(val name: String) : AudioEffectsEvent
    data class RenamePreset(val id: String, val name: String) : AudioEffectsEvent
    data class DeletePreset(val id: String) : AudioEffectsEvent
    data class Tone(val tone: ToneEffects) : AudioEffectsEvent
    data class Spatial(val spatial: SpatialEffects) : AudioEffectsEvent
    data class Bypass(val bypass: Boolean) : AudioEffectsEvent
    data class AutoEqQuery(val query: String) : AudioEffectsEvent
    data class AutoEqApply(val entry: AutoEqEntry) : AudioEffectsEvent
}

sealed interface AudioEffectsEffect {
    data class Message(val text: String) : AudioEffectsEffect
}

/**
 * Pantalla del ecualizador (v5). Toda edición va al [AudioEffectsController] (que la guarda en el perfil de
 * la salida actual); la curva de respuesta se recalcula con cada estado: O(f · b) = 96 × ≤16 biquads.
 */
@OptIn(FlowPreview::class)
@HiltViewModel
class AudioEffectsViewModel @Inject constructor(
    private val controller: AudioEffectsController,
) : MviViewModel<AudioEffectsUiState, AudioEffectsEvent, AudioEffectsEffect>(AudioEffectsUiState()) {
    fun mixerPeaks() = controller.mixerPeaks()
    fun monitorMixer(active: Boolean) = controller.monitorMixer(active)

    private val query = MutableStateFlow("")

    init {
        viewModelScope.launch {
            controller.state.collect { effects ->
                val curve = ResponseCurve(controller.responseDb(EqGeometry.FREQUENCIES, effects.profile))
                setState {
                    val bands = effects.profile.parametric.size
                    copy(effects = effects, curve = curve, selectedBand = selectedBand?.takeIf { it < bands })
                }
            }
        }
        viewModelScope.launch {
            query.debounce(AUTOEQ_DEBOUNCE_MS).distinctUntilChanged().filter { it.length >= 2 }.collect(::searchAutoEq)
        }
    }

    override fun onEvent(event: AudioEffectsEvent) {
        when (event) {
            is AudioEffectsEvent.Enable -> controller.setEnabled(event.enabled)
            is AudioEffectsEvent.Mode -> controller.setMode(event.mode)
            is AudioEffectsEvent.Simple -> controller.updateProfile { it.copy(simple = event.simple.clamped()) }
            is AudioEffectsEvent.Graphic -> controller.updateProfile { it.withGraphic(event.index, event.db) }
            is AudioEffectsEvent.Band, AudioEffectsEvent.AddBand, is AudioEffectsEvent.RemoveBand -> editBands(event)
            is AudioEffectsEvent.SelectBand -> setState { copy(selectedBand = event.index) }
            AudioEffectsEvent.Reset -> controller.updateProfile { it.reset() }
            else -> onPresetOrEffect(event)
        }
    }

    private fun onPresetOrEffect(event: AudioEffectsEvent) {
        when (event) {
            is AudioEffectsEvent.Preset -> controller.applyPreset(event.id)
            is AudioEffectsEvent.SavePreset -> {
                controller.savePreset(event.name)
                emit(AudioEffectsEffect.Message("Preset «${event.name.trim()}» guardado"))
            }
            is AudioEffectsEvent.RenamePreset -> controller.renamePreset(event.id, event.name)
            is AudioEffectsEvent.DeletePreset -> controller.deletePreset(event.id)
            is AudioEffectsEvent.Tone -> controller.setTone(event.tone)
            is AudioEffectsEvent.Spatial -> controller.setSpatial(event.spatial)
            is AudioEffectsEvent.Bypass -> controller.setBypass(event.bypass)
            is AudioEffectsEvent.AutoEqQuery -> {
                setState { copy(autoEqQuery = event.query, autoEqResults = if (event.query.length < 2) emptyList() else autoEqResults) }
                query.value = event.query.trim()
            }
            is AudioEffectsEvent.AutoEqApply -> applyAutoEq(event.entry)
            else -> Unit
        }
    }

    private fun editBands(event: AudioEffectsEvent) {
        when (event) {
            is AudioEffectsEvent.Band -> controller.updateProfile { p ->
                p.copy(parametric = p.parametric.mapIndexed { i, b -> if (i == event.index) event.band.clamped() else b })
            }
            AudioEffectsEvent.AddBand -> {
                val bands = state.value.effects.profile.parametric
                if (bands.size >= EqProfile.MAX_PARAMETRIC_BANDS) return
                controller.updateProfile { p -> p.copy(parametric = p.parametric + EqBand(FilterType.PEAKING, EqGeometry.freeFrequency(p.parametric), 0f, 1f)) }
                setState { copy(selectedBand = bands.size) }
            }
            is AudioEffectsEvent.RemoveBand -> {
                controller.updateProfile { p -> p.copy(parametric = p.parametric.filterIndexed { i, _ -> i != event.index }) }
                setState { copy(selectedBand = null) }
            }
            else -> Unit
        }
    }

    private suspend fun searchAutoEq(text: String) {
        setState { copy(autoEqBusy = true) }
        val results = try {
            controller.searchAutoEq(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(AudioEffectsEffect.Message("No se pudo cargar el índice de AutoEQ: ${e.message ?: "sin conexión"}"))
            emptyList()
        }
        setState { copy(autoEqBusy = false, autoEqResults = if (autoEqQuery.trim() == text) results else autoEqResults) }
    }

    private fun applyAutoEq(entry: AutoEqEntry) {
        setState { copy(autoEqBusy = true) }
        viewModelScope.launch {
            controller.applyAutoEq(entry)
                .onSuccess { emit(AudioEffectsEffect.Message("Perfil de ${entry.model} aplicado a ${state.value.effects.output.name}")) }
                .onFailure { emit(AudioEffectsEffect.Message("No se pudo descargar el perfil: ${it.message ?: "sin conexión"}")) }
            setState { copy(autoEqBusy = false) }
        }
    }

    private companion object {
        const val AUTOEQ_DEBOUNCE_MS = 250L
    }
}

private fun Float.db() = coerceIn(EqProfile.MIN_DB, EqProfile.MAX_DB)

private fun SimpleEq.clamped() = SimpleEq(bassDb.db(), midDb.db(), trebleDb.db())

internal fun EqProfile.withGraphic(index: Int, db: Float): EqProfile =
    if (index !in graphicDb.indices) this else copy(graphicDb = graphicDb.toMutableList().also { it[index] = db.db() })

internal fun EqBand.clamped() = copy(
    frequencyHz = frequencyHz.coerceIn(EqGeometry.MIN_HZ, EqGeometry.MAX_HZ),
    gainDb = gainDb.db(),
    q = q.coerceIn(EqGeometry.MIN_Q, EqGeometry.MAX_Q),
)

/** "Restablecer" deja plano solo el modo visible; los otros dos se conservan. */
internal fun EqProfile.reset(): EqProfile = when (mode) {
    EqMode.SIMPLE -> copy(simple = SimpleEq())
    EqMode.GRAPHIC -> copy(graphicDb = List(EqProfile.GRAPHIC_FREQUENCIES_HZ.size) { 0f })
    EqMode.PARAMETRIC -> copy(parametric = parametric.map { if (it.type == FilterType.LOW_PASS || it.type == FilterType.HIGH_PASS) it else it.copy(gainDb = 0f) })
}
