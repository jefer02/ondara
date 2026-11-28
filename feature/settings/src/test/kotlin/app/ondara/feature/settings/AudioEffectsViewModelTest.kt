package app.ondara.feature.settings

import androidx.lifecycle.viewModelScope
import app.ondara.core.domain.AudioEffectsController
import app.ondara.core.domain.audio.EqCurve
import app.ondara.core.model.AudioEffectsState
import app.ondara.core.model.AutoEqEntry
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.SpatialEffects
import app.ondara.core.model.ToneEffects
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AudioEffectsViewModelTest {
    /** Controlador en memoria: aplica las ediciones al estado y calcula la curva con el motor real. */
    private class FakeController : AudioEffectsController {
        override val state = MutableStateFlow(AudioEffectsState(enabled = true))
        var searches = mutableListOf<String>()
        override fun setEnabled(enabled: Boolean) = state.update { it.copy(enabled = enabled) }
        override fun setMode(mode: EqMode) = state.update { it.copy(profile = it.profile.copy(mode = mode)) }
        override fun updateProfile(transform: (EqProfile) -> EqProfile) = state.update { it.copy(profile = transform(it.profile)) }
        override fun applyPreset(id: String) = Unit
        override fun savePreset(name: String) = "custom:1"
        override fun renamePreset(id: String, name: String) = Unit
        override fun deletePreset(id: String) = Unit
        override fun setTone(tone: ToneEffects) = state.update { it.copy(tone = tone) }
        override fun setSpatial(spatial: SpatialEffects) = state.update { it.copy(spatial = spatial) }
        override fun setBypass(bypass: Boolean) = state.update { it.copy(bypass = bypass) }
        override suspend fun searchAutoEq(query: String): List<AutoEqEntry> {
            searches += query
            return listOf(AutoEqEntry("Modelo $query", "oratory1990", "x/$query"))
        }
        override suspend fun applyAutoEq(entry: AutoEqEntry) = Result.success(state.value.profile)
        override fun responseDb(frequenciesHz: FloatArray, profile: EqProfile) = EqCurve.responseDb(frequenciesHz, EqCurve.bands(profile))
    }

    private fun test(block: suspend kotlinx.coroutines.test.TestScope.(AudioEffectsViewModel, FakeController) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val controller = FakeController()
        val viewModel = AudioEffectsViewModel(controller)
        try {
            runCurrent()
            block(viewModel, controller)
        } finally {
            viewModel.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `la curva sigue a la banda grafica y la edicion se recorta`() = test { vm, _ ->
        vm.onEvent(AudioEffectsEvent.Graphic(5, 40f))
        runCurrent()
        assertEquals(EqProfile.MAX_DB, vm.state.value.effects.profile.graphicDb[5])
        val curve = vm.state.value.curve.db
        val at1k = EqGeometry.FREQUENCIES.indices.minBy { kotlin.math.abs(EqGeometry.FREQUENCIES[it] - 1_000f) }
        val at40 = EqGeometry.FREQUENCIES.indices.minBy { kotlin.math.abs(EqGeometry.FREQUENCIES[it] - 40f) }
        assertTrue(curve[at1k] - curve[at40] > 8f, "pico en 1 kHz: ${curve[at1k]} vs ${curve[at40]}")
    }

    @Test
    fun `anadir bandas se detiene en el maximo y selecciona la nueva`() = test { vm, _ ->
        repeat(EqProfile.MAX_PARAMETRIC_BANDS + 3) {
            vm.onEvent(AudioEffectsEvent.AddBand)
            runCurrent()
        }
        assertEquals(EqProfile.MAX_PARAMETRIC_BANDS, vm.state.value.effects.profile.parametric.size)
        assertEquals(EqProfile.MAX_PARAMETRIC_BANDS - 1, vm.state.value.selectedBand)
        vm.onEvent(AudioEffectsEvent.RemoveBand(0))
        runCurrent()
        assertEquals(null, vm.state.value.selectedBand)
    }

    @Test
    fun `mantener Original activa y suelta el bypass`() = test { vm, controller ->
        vm.onEvent(AudioEffectsEvent.Bypass(true))
        assertTrue(controller.state.value.bypass)
        vm.onEvent(AudioEffectsEvent.Bypass(false))
        assertEquals(false, controller.state.value.bypass)
    }

    @Test
    fun `la busqueda de AutoEQ espera a que se deje de escribir`() = test { vm, controller ->
        listOf("h", "hd", "hd6", "hd60", "hd600").forEach {
            vm.onEvent(AudioEffectsEvent.AutoEqQuery(it))
            advanceTimeBy(50)
        }
        advanceTimeBy(400)
        runCurrent()
        assertEquals(listOf("hd600"), controller.searches)
        assertEquals("Modelo hd600", vm.state.value.autoEqResults.single().model)
    }
}
