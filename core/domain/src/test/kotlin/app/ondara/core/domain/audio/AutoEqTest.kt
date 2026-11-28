package app.ondara.core.domain.audio

import app.ondara.core.model.EqMode
import app.ondara.core.model.FilterType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoEqTest {
    private val index = """
        # Index
        - [Sennheiser HD 650](./oratory1990/over-ear/Sennheiser%20HD%20650) by oratory1990
        - [1MORE Aero (ANC Off)](./HypetheSonics/GRAS%20RA0045%20in-ear/1MORE%20Aero%20(ANC%20Off)) by HypetheSonics on GRAS RA0045
        - [Samsung Galaxy Buds2 Pro](./crinacle/711%20in-ear/Samsung%20Galaxy%20Buds2%20Pro) by crinacle on 711
    """.trimIndent()

    @Test
    fun `lee el indice y busca sin distinguir mayusculas`() {
        val entries = AutoEq.parseIndex(index)
        assertEquals(3, entries.size)
        assertEquals("HypetheSonics", entries[1].source)
        assertEquals(listOf("Samsung Galaxy Buds2 Pro"), AutoEq.search(entries, "galaxy buds2").map { it.model })
        assertEquals("Sennheiser HD 650", AutoEq.search(entries, "hd650 ").firstOrNull()?.model ?: AutoEq.search(entries, "hd 650").first().model)
    }

    @Test
    fun `construye la url del archivo parametrico`() {
        val entry = AutoEq.parseIndex(index).first()
        assertEquals(
            AutoEq.BASE_URL + "oratory1990/over-ear/Sennheiser%20HD%20650/Sennheiser%20HD%20650%20ParametricEQ.txt",
            AutoEq.parametricUrl(entry),
        )
    }

    @Test
    fun `convierte ParametricEQ txt en bandas`() {
        val text = """
            Preamp: -6.1 dB
            Filter 1: ON LSC Fc 105 Hz Gain 6.4 dB Q 0.70
            Filter 2: ON PK Fc 8800 Hz Gain 5.1 dB Q 1.42
            Filter 3: ON HSC Fc 10000 Hz Gain -2.0 dB Q 0.70
        """.trimIndent()
        val profile = AutoEq.parseParametric(text, AutoEq.parseIndex(index).first())
        assertEquals(EqMode.PARAMETRIC, profile.mode)
        assertEquals(listOf(FilterType.LOW_SHELF, FilterType.PEAKING, FilterType.HIGH_SHELF), profile.parametric.map { it.type })
        assertEquals(6.4f, profile.parametric[0].gainDb)
        assertTrue(profile.source!!.contains("oratory1990"))
    }

    @Test
    fun `los presets incluidos no usan marcas ajenas`() {
        val banned = listOf("dolby", "atmos", "dirac", "bose", "harman")
        assertTrue(BuiltInPresets.all.none { p -> banned.any { it in p.name.lowercase() } })
        assertEquals(12, BuiltInPresets.all.size)
        assertTrue(BuiltInPresets.all.all { it.graphicDb.size == 10 })
    }
}
