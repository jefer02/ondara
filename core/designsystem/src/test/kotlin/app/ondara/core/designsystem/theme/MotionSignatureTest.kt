package app.ondara.core.designsystem.theme

import app.ondara.core.model.PerformanceTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs

class MotionSignatureTest {
    private val characters = MotionCharacter.entries.filter { it != MotionCharacter.STANDARD }

    @Test
    fun `cada tema incluido declara su caracter y Spotify conserva el estandar`() {
        val themes = File("src/main/assets/themes").listFiles { f -> f.extension == "json" }!!
            .associate { ThemeJson.decode(it.readText()).let { spec -> spec.id to spec.motion.character } }
        assertEquals(
            mapOf(
                "ondara" to MotionCharacter.ONDARA, "cupertino" to MotionCharacter.CUPERTINO, "mono" to MotionCharacter.MONO,
                "vinilo" to MotionCharacter.VINILO, "neon" to MotionCharacter.NEON, "dinamico" to MotionCharacter.DINAMICO,
                "tinta" to MotionCharacter.TINTA, "spotify" to MotionCharacter.STANDARD,
            ),
            themes,
        )
    }

    @Test
    fun `un tema antiguo o del editor sin caracter sigue cargando con valores por defecto`() {
        val legacy = ThemeJson.decode(
            """{"id":"mio","name":"Mío","colors":{"dark":{"background":"#000000","surface":"#111111","surfaceHigh":"#222222",
               "onBackground":"#FFFFFF","onMuted":"#AAAAAA","accent":"#FF0000","onAccent":"#000000","outline":"#333333"}},
               "motion":{"stiffness":300}}""",
        )
        assertEquals(MotionCharacter.STANDARD, legacy.motion.character)
        assertEquals(1f, legacy.motion.signature)
        assertEquals(legacy, ThemeJson.decode(ThemeJson.encode(legacy)))
    }

    @Test
    fun `FULL tiene todo, LIGHT es barato y MINIMAL o movimiento reducido apagan lo decorativo`() {
        for (c in characters) {
            assertEquals(MotionBudget(true, true, true, true), MotionPolicy.budget(PerformanceTier.FULL, false, c))
            assertEquals(MotionBudget(true, false, false, false), MotionPolicy.budget(PerformanceTier.LIGHT, false, c))
            assertEquals(MotionBudget(false, false, false, false), MotionPolicy.budget(PerformanceTier.MINIMAL, false, c))
            for (tier in PerformanceTier.entries) {
                assertEquals(MotionBudget(false, false, false, false), MotionPolicy.budget(tier, true, c), "$c $tier reducido")
            }
        }
        assertFalse(MotionPolicy.budget(PerformanceTier.FULL, false, MotionCharacter.STANDARD).decorative)
    }

    @Test
    fun `los escalonados tienen tope, se acortan en LIGHT y desaparecen sin presupuesto`() {
        val full = MotionPolicy.budget(PerformanceTier.FULL, false, MotionCharacter.ONDARA)
        val light = MotionPolicy.budget(PerformanceTier.LIGHT, false, MotionCharacter.ONDARA)
        val off = MotionPolicy.budget(PerformanceTier.MINIMAL, false, MotionCharacter.ONDARA)
        assertEquals(0, MotionPolicy.staggerDelayMs(MotionCharacter.ONDARA, 0, full, 30))
        assertEquals(42, MotionPolicy.staggerDelayMs(MotionCharacter.ONDARA, 1, full, 30))
        assertEquals(
            MotionPolicy.staggerDelayMs(MotionCharacter.ONDARA, MotionTokensSpec.STAGGER_CAP, full, 30),
            MotionPolicy.staggerDelayMs(MotionCharacter.ONDARA, 50, full, 30),
        )
        assertEquals(21, MotionPolicy.staggerDelayMs(MotionCharacter.ONDARA, 1, light, 30))
        assertEquals(0, MotionPolicy.staggerDelayMs(MotionCharacter.ONDARA, 5, off, 30))
        // Mono es el más seco; Vinilo y Tinta, los más pausados.
        val step = characters.associateWith { MotionPolicy.staggerDelayMs(it, 1, full, 30) }
        assertEquals(MotionCharacter.MONO, step.minByOrNull { it.value }!!.key)
        assertTrue(step.getValue(MotionCharacter.TINTA) >= step.getValue(MotionCharacter.ONDARA))
    }

    @Test
    fun `la entrada mas larga con escalonado termina en menos de un segundo`() {
        val full = MotionPolicy.budget(PerformanceTier.FULL, false, MotionCharacter.ONDARA)
        for (c in characters) {
            val total = MotionPolicy.entryDurationMs(c, full) + MotionPolicy.staggerDelayMs(c, 99, full, 30)
            assertTrue(total <= 1_000, "$c tarda $total ms")
            assertTrue(MotionPolicy.touchDurationMs(c, full) in 1..800, "$c toque")
        }
        val off = MotionPolicy.budget(PerformanceTier.MINIMAL, false, MotionCharacter.ONDARA)
        assertEquals(0, MotionPolicy.entryDurationMs(MotionCharacter.ONDARA, off))
        assertEquals(0, MotionPolicy.touchDurationMs(MotionCharacter.ONDARA, off))
    }

    @Test
    fun `la coreografia de entrada empieza oculta y termina exactamente en reposo`() {
        for (c in MotionCharacter.entries) for (rich in listOf(true, false)) {
            assertEquals(EntryFrame(1f, 0f, 1f, 0f), EntryChoreography.frame(c, 1f, rich), "$c")
            val start = EntryChoreography.frame(c, 0f, rich)
            assertTrue(start.alpha < .05f, "$c empieza visible")
            if (!rich) {
                assertEquals(1f, start.scale, "$c ligero sin escala")
                assertEquals(0f, start.rotationDeg, "$c ligero sin giro")
            }
            // Monótona en opacidad: nunca parpadea al entrar.
            var last = -1f
            for (i in 0..100) {
                val a = EntryChoreography.frame(c, i / 100f, rich).alpha
                assertTrue(a >= last - 1e-4f, "$c opacidad no monótona en $i")
                last = a
            }
        }
        assertEquals(0f, EntryChoreography.frame(MotionCharacter.MONO, 0f, true).translationYDp)
    }

    @Test
    fun `la onda del progreso nace y muere en la linea y se aplana sin nivel`() {
        val filled = 200f
        assertEquals(0f, ProgressWave.offsetDp(0f, filled, .3f, 1f), 1e-4f)
        assertEquals(0f, ProgressWave.offsetDp(filled, filled, .3f, 1f), 1e-4f)
        for (x in 0..200 step 5) {
            assertEquals(0f, ProgressWave.offsetDp(x.toFloat(), filled, .3f, 0f), 1e-6f)
            assertTrue(abs(ProgressWave.offsetDp(x.toFloat(), filled, .7f, 1f)) <= ProgressWave.AMPLITUDE_DP + 1e-4f)
        }
        val peak = (0..200).maxOf { abs(ProgressWave.offsetDp(it.toFloat(), filled, 0f, 1f)) }
        assertEquals(ProgressWave.AMPLITUDE_DP, peak, .05f)
    }

    @Test
    fun `la amplitud suavizada atenua las variaciones rapidas`() {
        // Cota de diseño, no certificación WCAG (eso se mide en dispositivo): una modulación cuadrada de 3 Hz entre 0 y 1
        // sale con menos de 0,4 de pico a pico (los efectos la multiplican después por su intensidad, p. ej. 0,12 de escala).
        val probe = AmplitudeSmoother()
        val frame = 1000f / 120f
        val wave = FloatArray(480) { i -> probe.step(if ((i * frame / (1000f / 6f)).toInt() % 2 == 0) 1f else 0f, frame) }
        val swing = wave.drop(240).let { it.max() - it.min() }
        assertTrue(swing < .4f, "3 Hz oscila $swing")

        // Peor caso: un audio que salta entre 0 y 1 cada fotograma a 120 Hz. La salida debe moverse poco y despacio.
        val smoother = AmplitudeSmoother()
        val out = FloatArray(240) { i -> smoother.step(if (i % 2 == 0) 1f else 0f, 1000f / 120f) }
        val steady = out.drop(120)
        assertTrue(steady.max() - steady.min() < .05f, "oscila ${steady.max() - steady.min()}")
        // Un escalón tarda más de 200 ms en recorrer el 60 %: como mucho ~0,7 Hz de modulación visible.
        smoother.reset()
        var t = 0
        while (smoother.step(1f, 1f) < .6f) t++
        assertTrue(t >= 200, "subida en $t ms")
        // Un salto grande de fotogramas no se pasa del objetivo.
        smoother.reset()
        assertTrue(smoother.step(1f, 10_000f) <= 1f)
    }
}
