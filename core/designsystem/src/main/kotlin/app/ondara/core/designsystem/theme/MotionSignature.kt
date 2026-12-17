package app.ondara.core.designsystem.theme

import app.ondara.core.model.PerformanceTier
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * Lenguaje de movimiento de Ondara (ver `branding/motion/MOTION.md`).
 *
 * Kotlin puro, sin tipos de Compose: los tokens, los escalonados y las variantes por nivel de rendimiento se prueban
 * en la JVM. Los componentes de Compose (`Signature.kt`) solo leen estos valores.
 */
object MotionTokensSpec {
    /** Respuesta inmediata: la marca de un toque, un cambio de estado binario. */
    const val INSTANT_MS = 90

    /** Microinteracciones: corazón, iconos, chips. */
    const val QUICK_MS = 160

    /** Transición estándar de contenido. */
    const val STANDARD_MS = 280

    /** Movimientos con énfasis: entradas de pantalla, la onda del toque. */
    const val EMPHASIZED_MS = 480

    /** Ciclo de respiración de los fondos vivos (una inspiración + espiración). */
    const val BREATH_MS = 9_000

    /** Periodo de la onda de la barra de progreso mientras suena. */
    const val WAVE_PERIOD_MS = 1_800

    /** Último índice con retardo propio (9 instantes, del 0 al 8): los siguientes entran a la vez que el noveno. */
    const val STAGGER_CAP = 8

    /**
     * Constante de tiempo del suavizado de amplitud en los efectos reactivos. Con 220 ms el corte queda en ~0,7 Hz y
     * una modulación cuadrada de 3 Hz sale con menos de 0,4 de pico a pico, lejos del umbral de 3 destellos por segundo
     * (WCAG 2.3.1). Es una cota de diseño: el cumplimiento real se comprueba en dispositivo.
     */
    const val AMPLITUDE_TAU_MS = 220f
}

/** Qué puede hacer la capa decorativa en el nivel actual. */
data class MotionBudget(
    /** Efectos de firma (onda del toque, fondos vivos, halos). */
    val decorative: Boolean,
    /** Animaciones continuas (fondos que respiran, onda del progreso). */
    val continuous: Boolean,
    /** Variante completa (capas extra, shaders) frente a la ligera. */
    val rich: Boolean,
    /** Efectos que siguen la amplitud del audio. */
    val audioReactive: Boolean,
)

object MotionPolicy {
    /**
     * FULL: experiencia completa. LIGHT: variantes baratas (una sola capa y ningún bucle continuo: la onda del
     * progreso queda dibujada pero quieta). MINIMAL, movimiento reducido del sistema o `signature = 0`: nada
     * decorativo. O(1).
     */
    fun budget(tier: PerformanceTier, reduced: Boolean, character: MotionCharacter, signature: Float = 1f): MotionBudget {
        val off = reduced || tier == PerformanceTier.MINIMAL || character == MotionCharacter.STANDARD || signature <= 0f
        if (off) return MotionBudget(decorative = false, continuous = false, rich = false, audioReactive = false)
        val full = tier == PerformanceTier.FULL
        return MotionBudget(decorative = true, continuous = full, rich = full, audioReactive = full)
    }

    /** Retardo de entrada del elemento [index] para el carácter dado; 0 si no se escalona. O(1). */
    fun staggerDelayMs(character: MotionCharacter, index: Int, budget: MotionBudget, themeStaggerMs: Int): Int {
        if (!budget.decorative) return 0
        val step = when (character) {
            MotionCharacter.MONO -> 18 // seco, casi tipográfico
            MotionCharacter.NEON -> 26
            MotionCharacter.CUPERTINO -> 32
            MotionCharacter.ONDARA -> 42 // la onda que se propaga: se nota el frente
            MotionCharacter.VINILO, MotionCharacter.TINTA -> 48
            MotionCharacter.DINAMICO -> 36
            MotionCharacter.STANDARD -> themeStaggerMs
        }
        val scaled = if (budget.rich) step else step / 2
        return index.coerceIn(0, MotionTokensSpec.STAGGER_CAP) * scaled
    }

    /** Duración de la entrada de contenido por carácter. */
    fun entryDurationMs(character: MotionCharacter, budget: MotionBudget): Int = when {
        !budget.decorative -> 0
        character == MotionCharacter.MONO -> 140
        character == MotionCharacter.NEON -> 300
        character == MotionCharacter.TINTA -> 560
        character == MotionCharacter.VINILO -> 520
        else -> if (budget.rich) MotionTokensSpec.EMPHASIZED_MS else 320
    }

    /** Duración de la respuesta al toque (de la pulsación al desvanecimiento). */
    fun touchDurationMs(character: MotionCharacter, budget: MotionBudget): Int = when {
        !budget.decorative -> 0
        character == MotionCharacter.MONO -> MotionTokensSpec.INSTANT_MS + 30
        character == MotionCharacter.CUPERTINO -> 260
        character == MotionCharacter.NEON -> 420
        character == MotionCharacter.TINTA -> 720
        character == MotionCharacter.VINILO -> 620
        else -> if (budget.rich) 560 else 380
    }
}

/** Transformación de un elemento que entra, en unidades independientes de la densidad. */
data class EntryFrame(
    val alpha: Float,
    /** Desplazamiento vertical en dp (positivo = viene de abajo). */
    val translationYDp: Float,
    val scale: Float,
    val rotationDeg: Float,
)

object EntryChoreography {
    /**
     * Estado de la entrada en el progreso [t] 0..1 (ya con la curva aplicada por el reloj) para cada carácter.
     * En la variante ligera solo hay fundido y desplazamiento corto: sin escala ni giro (menos capas que invalidar).
     */
    fun frame(character: MotionCharacter, t: Float, rich: Boolean): EntryFrame {
        val out = FloatArray(4)
        write(character, t, rich, out)
        return EntryFrame(out[0], out[1], out[2], out[3])
    }

    /**
     * Igual que [frame] pero escribe opacidad, desplazamiento (dp), escala y giro en [out] (tamaño 4): se llama en
     * la fase de dibujo de cada elemento que entra, sin crear objetos por fotograma. O(1).
     */
    fun write(character: MotionCharacter, t: Float, rich: Boolean, out: FloatArray) {
        val p = t.coerceIn(0f, 1f)
        if (p >= 1f) {
            out[0] = 1f; out[1] = 0f; out[2] = 1f; out[3] = 0f
            return
        }
        val r = 1f - p
        var alpha: Float
        var travel: Float
        var scale = 1f
        var rotation = 0f
        when (character) {
            // Sube como una onda: llega antes la opacidad que la posición.
            MotionCharacter.ONDARA -> { alpha = ease(p * 1.4f); travel = 18f * r * r; scale = 1f - .025f * r }
            MotionCharacter.CUPERTINO -> { alpha = p; travel = 12f * r; scale = 1f - .03f * r }
            // Seco: aparece sin recorrido ni escala.
            MotionCharacter.MONO -> { alpha = if (p < .5f) p * 1.2f else .6f + (p - .5f) * .8f; travel = 0f }
            // Inercia de plato: un leve giro que se asienta.
            MotionCharacter.VINILO -> { alpha = p; travel = 14f * r; scale = 1f - .02f * r; rotation = -1.4f * r * r }
            MotionCharacter.NEON -> { alpha = ease(p * 1.2f); travel = 6f * r; scale = 1f + .02f * r }
            MotionCharacter.DINAMICO -> { alpha = p; travel = 16f * r; scale = 1f - .04f * r }
            // La tinta se asienta: casi sin recorrido, la opacidad llega tarde como un pigmento que empapa.
            MotionCharacter.TINTA -> { alpha = p * p; travel = 4f * r; scale = 1f + .015f * r }
            MotionCharacter.STANDARD -> { alpha = p; travel = 20f * r }
        }
        if (!rich) {
            travel *= .5f
            scale = 1f
            rotation = 0f
        }
        out[0] = alpha; out[1] = travel; out[2] = scale; out[3] = rotation
    }

    private fun ease(x: Float): Float = x.coerceIn(0f, 1f).let { 1f - (1f - it) * (1f - it) }
}

/** Onda de la barra de progreso (tema Ondara). */
object ProgressWave {
    /** Longitud de onda en dp. */
    const val WAVELENGTH_DP = 30f

    /** Amplitud máxima en dp (pico). */
    const val AMPLITUDE_DP = 2.6f

    /**
     * Desplazamiento vertical en dp del punto [xDp] de la parte reproducida, con fase [phase] 0..1 y amplitud
     * [level] 0..1. La onda se atenúa en los extremos para que nazca y muera en la línea (sin saltos). O(1).
     */
    fun offsetDp(xDp: Float, filledDp: Float, phase: Float, level: Float): Float {
        if (level <= 0f || filledDp <= 0f) return 0f
        val edge = (minOf(xDp, filledDp - xDp) / (WAVELENGTH_DP * .5f)).coerceIn(0f, 1f)
        val angle = 2.0 * PI * (xDp / WAVELENGTH_DP - phase)
        return (sin(angle) * AMPLITUDE_DP * level * edge).toFloat()
    }
}

/** Filtro de un polo para la amplitud del audio: sin asignaciones, pensado para llamarse una vez por fotograma. */
class AmplitudeSmoother(private val tauMs: Float = MotionTokensSpec.AMPLITUDE_TAU_MS) {
    var value: Float = 0f
        private set

    /** Avanza [dtMs] milisegundos hacia [target]. Con dt grandes (salto de fotogramas) converge sin pasarse. */
    fun step(target: Float, dtMs: Float): Float {
        val alpha = 1f - exp(-(dtMs.coerceAtLeast(0f)) / tauMs)
        value += (target.coerceIn(0f, 1f) - value) * alpha
        return value
    }

    fun reset() {
        value = 0f
    }
}
