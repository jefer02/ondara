package app.ondara.feature.settings

import app.ondara.core.model.EqBand
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.FilterType
import app.ondara.core.model.SimpleEq
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class EqGeometryTest {
    @Test
    fun `el eje x es logaritmico`() {
        assertEquals(0f, EqGeometry.xOf(20f), 1e-5f)
        assertEquals(1f, EqGeometry.xOf(20_000f), 1e-5f)
        // 632 Hz es la media geométrica de 20 Hz y 20 kHz.
        assertEquals(0.5f, EqGeometry.xOf(632.46f), 1e-3f)
        assertEquals(0f, EqGeometry.xOf(5f), 1e-5f)
    }

    @Test
    fun `x y frecuencia son inversas`() {
        for (hz in listOf(31f, 100f, 1_000f, 8_000f, 16_000f)) assertEquals(hz, EqGeometry.hzOf(EqGeometry.xOf(hz)), hz * 1e-4f)
    }

    @Test
    fun `y y dB son inversas y se recortan`() {
        assertEquals(0.5f, EqGeometry.yOf(0f), 1e-6f)
        assertEquals(0f, EqGeometry.yOf(EqGeometry.RANGE_DB), 1e-6f)
        assertEquals(1f, EqGeometry.yOf(-40f), 1e-6f)
        for (db in listOf(-12f, -3f, 0f, 6f, 12f)) assertEquals(db, EqGeometry.dbOf(EqGeometry.yOf(db)), 1e-4f)
    }

    @Test
    fun `la banda mas cercana respeta el radio`() {
        val bands = listOf(EqBand(frequencyHz = 100f, gainDb = 6f), EqBand(frequencyHz = 4_000f, gainDb = -3f))
        val x = EqGeometry.xOf(4_000f)
        val y = EqGeometry.yOf(-3f)
        assertEquals(1, EqGeometry.nearestBand(bands, x + 0.01f, y, radius = 0.05f))
        assertNull(EqGeometry.nearestBand(bands, 0.5f, 0.9f, radius = 0.05f))
    }

    @Test
    fun `una banda nueva cae lejos de las existentes`() {
        val hz = EqGeometry.freeFrequency(listOf(EqBand(frequencyHz = 1_000f)))
        assertTrue(kotlin.math.abs(EqGeometry.xOf(hz) - EqGeometry.xOf(1_000f)) > 0.2f)
        assertEquals(1_000f, EqGeometry.freeFrequency(emptyList()))
    }

    @Test
    fun `etiquetas`() {
        assertEquals("31 Hz", EqGeometry.label(31f))
        assertEquals("1 kHz", EqGeometry.label(1_000f))
        assertEquals("2,5 kHz", EqGeometry.label(2_500f))
        assertEquals("+3,0 dB", EqGeometry.dbLabel(3f))
        assertEquals("0,0 dB", EqGeometry.dbLabel(-0.01f))
    }

    @Test
    fun `restablecer solo aplana el modo visible`() {
        val p = EqProfile("x", "x", mode = EqMode.GRAPHIC, simple = SimpleEq(3f, 0f, 0f), graphicDb = List(10) { 4f })
        val r = p.reset()
        assertTrue(r.graphicDb.all { it == 0f })
        assertEquals(3f, r.simple.bassDb)
        val param = EqProfile("y", "y", mode = EqMode.PARAMETRIC, parametric = listOf(EqBand(FilterType.HIGH_PASS, 30f), EqBand(frequencyHz = 1_000f, gainDb = 5f)))
        assertEquals(listOf(0f, 0f), param.reset().parametric.map { it.gainDb })
        assertEquals(FilterType.HIGH_PASS, param.reset().parametric[0].type)
    }

    @Test
    fun `las ediciones se recortan al rango`() {
        val p = EqProfile("x", "x").withGraphic(0, 40f)
        assertEquals(EqProfile.MAX_DB, p.graphicDb[0])
        assertEquals(p, p.withGraphic(99, 1f))
        val band = EqBand(frequencyHz = 5f, gainDb = -30f, q = 50f).clamped()
        assertEquals(EqGeometry.MIN_HZ, band.frequencyHz)
        assertEquals(EqProfile.MIN_DB, band.gainDb)
        assertEquals(EqGeometry.MAX_Q, band.q)
    }
}
