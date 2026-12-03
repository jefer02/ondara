package app.ondara.core.domain

import app.ondara.core.model.AudioEffectsState
import app.ondara.core.model.AutoEqEntry
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.SpatialEffects
import app.ondara.core.model.ToneEffects
import kotlinx.coroutines.flow.StateFlow

/**
 * Ecualizador y efectos de Ondara (v5). Implementado en `:playback`; la UI solo ve esta interfaz.
 * Todos los cambios se guardan en el perfil de la salida actual ([AudioEffectsState.output]) y se
 * aplican con interpolación (~50 ms) para que no haya clics.
 */
interface AudioEffectsController {
    val state: StateFlow<AudioEffectsState>

    /** Últimos picos central, lateral y maestro de la salida DSP, en amplitud lineal. */
    fun mixerPeaks(): FloatArray = FloatArray(3)
    fun monitorMixer(active: Boolean) {}

    fun setEnabled(enabled: Boolean)
    fun setMode(mode: EqMode)

    /** Edita la curva actual (cualquier modo). La curva deja de ser un preset incluido si cambia. */
    fun updateProfile(transform: (EqProfile) -> EqProfile)

    fun applyPreset(id: String)

    /** Guarda la curva actual como preset propio; devuelve su id. */
    fun savePreset(name: String): String
    fun renamePreset(id: String, name: String)
    fun deletePreset(id: String)

    fun setTone(tone: ToneEffects)
    fun setSpatial(spatial: SpatialEffects)

    /** A/B: `true` = escuchar sin ningún efecto (mantener presionado "Original"). */
    fun setBypass(bypass: Boolean)

    suspend fun searchAutoEq(query: String): List<AutoEqEntry>

    /** Descarga/lee el perfil paramétrico de AutoEq y lo aplica a la salida actual. */
    suspend fun applyAutoEq(entry: AutoEqEntry): Result<EqProfile>

    /**
     * Respuesta en dB de la curva actual (con preamplificación y efectos de tono) en cada frecuencia.
     * Para la curva en vivo de la UI. O(f · b).
     */
    fun responseDb(frequenciesHz: FloatArray, profile: EqProfile = state.value.profile): FloatArray
}
