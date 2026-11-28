package app.ondara.playback.audio

import app.ondara.core.domain.audio.BuiltInPresets
import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.SpatialEffects
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StoredEffectsTest {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun `los perfiles por salida sobreviven a guardar y leer`() {
        val buds = BuiltInPresets.all[1].copy(id = "personal", builtIn = false)
        val parametric = BuiltInPresets.flat.copy(id = "p", mode = EqMode.PARAMETRIC, parametric = listOf(EqBand(frequencyHz = 120f, gainDb = 3f)))
        val stored = StoredEffects(
            enabled = true,
            spatial = SpatialEffects(ondaraSpatial = true, spatialAmount = 0.7f),
            profiles = mapOf("bt:Galaxy Buds" to buds, "speaker" to parametric),
            custom = listOf(buds),
        )
        val back = json.decodeFromString(StoredEffects.serializer(), json.encodeToString(StoredEffects.serializer(), stored))
        assertEquals(stored, back)
    }

    @Test
    fun `un archivo antiguo o con campos desconocidos no rompe`() {
        val back = json.decodeFromString(StoredEffects.serializer(), """{"enabled":true,"futuro":1}""")
        assertEquals(true, back.enabled)
        assertEquals(emptyMap<String, Any>(), back.profiles)
    }
}
