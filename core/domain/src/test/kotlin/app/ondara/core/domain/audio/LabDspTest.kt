package app.ondara.core.domain.audio

import app.ondara.core.model.AudioLabSettings
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class LabDspTest {
    @Test
    fun transicionesContinuasYLimitadas() {
        val dry = AudioLabSettings()
        for (wet in listOf(dry.copy(reverb = true), dry.copy(eightD = true), dry.copy(loudness = true, boostDb = 12f),
            dry.copy(volumeCurve = true, volumePosition = 0.5f))) {
            val engine = EffectsEngine().apply { configure(48000, 2) }
            var phase = 0.0
            var last = 0f
            for (settings in listOf(dry, wet, dry)) {
                engine.setConfig(EffectsConfig(enabled = true, lab = settings))
                var difference = 0f
                repeat(80) {
                    val input = FloatArray(512)
                    for (i in input.indices step 2) {
                        input[i] = (0.92 * sin(phase)).toFloat()
                        input[i + 1] = input[i]
                        phase += 2 * PI * 53 / 48000
                    }
                    val output = input.copyOf()
                    engine.process(output, 256)
                    for (i in output.indices step 2) {
                        assertTrue(abs(output[i] - last) < 0.09, "Salto al cambiar $settings")
                        assertTrue(abs(output[i]) <= 1 && abs(output[i + 1]) <= 1)
                        difference = maxOf(difference, abs(output[i] - input[i]))
                        last = output[i]
                    }
                }
                if (settings == wet) assertTrue(difference > 0.01, "Efecto inaudible: $wet")
            }
        }
    }

    @Test
    fun velocidadTonoYCurva() {
        val slow = AudioLabSettings(speed = 0.85f)
        assertEquals(1f, slow.pitch)
        assertEquals(0.85f, slow.copy(preservePitch = false).pitch)
        assertEquals(2f, slow.copy(semitones = 12).pitch)
        assertEquals(0.5f, slow.copy(semitones = -12).pitch)
        assertEquals(0.125f, slow.copy(volumeCurve = true, limit = 0.5f).volumeGain(0.5f))
    }
}
