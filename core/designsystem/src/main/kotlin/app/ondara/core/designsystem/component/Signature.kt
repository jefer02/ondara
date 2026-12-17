package app.ondara.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.AmplitudeSmoother
import app.ondara.core.designsystem.theme.LocalAudioAmplitude
import app.ondara.core.designsystem.theme.MotionBudget
import app.ondara.core.designsystem.theme.MotionCharacter
import app.ondara.core.designsystem.theme.MotionPolicy
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * `true` mientras suena algo. Lo provee la actividad; los efectos continuos (fondos que respiran, onda del progreso,
 * halos) se detienen en pausa para no gastar batería. En segundo plano Compose pausa su reloj de fotogramas (ON_STOP),
 * así que ningún bucle de `withFrameNanos` corre con la pantalla apagada o la app oculta.
 */
val LocalPlaybackActive = compositionLocalOf { false }

/** Carácter de movimiento del tema activo. */
val OndaraTheme.character: MotionCharacter
    @Composable @ReadOnlyComposable get() = spec.motion.character

/** Presupuesto de efectos del tema y el nivel de rendimiento actuales. */
val OndaraTheme.motionBudget: MotionBudget
    @Composable @ReadOnlyComposable get() = MotionPolicy.budget(tier, motion.reduced, spec.motion.character, spec.motion.signature)

private val OndaraEase = CubicBezierEasing(.2f, .8f, .2f, 1f)
private val InkEase = CubicBezierEasing(.1f, .6f, .1f, 1f)

/**
 * Respuesta al toque con el carácter del tema (sustituye al *ripple*; la escala de `pressable` se mantiene).
 * `null` cuando no hay presupuesto decorativo (MINIMAL, movimiento reducido o temas sin carácter).
 */
@Composable
internal fun rememberSignatureIndication(): IndicationNodeFactory? {
    val budget = OndaraTheme.motionBudget
    if (!budget.decorative) return null
    val character = OndaraTheme.character
    val colors = OndaraTheme.colors
    val vibrant = OndaraTheme.artwork.vibrant
    val tint = when (character) {
        MotionCharacter.NEON -> colors.accent
        MotionCharacter.DINAMICO -> vibrant
        else -> colors.onBackground
    }
    val radius = OndaraTheme.spec.shapes.medium.toFloat()
    val duration = MotionPolicy.touchDurationMs(character, budget)
    return remember(character, tint, budget.rich, duration, radius) {
        SignatureIndication(character, tint, budget.rich, duration, radius)
    }
}

private data class SignatureIndication(
    val character: MotionCharacter,
    val tint: Color,
    val rich: Boolean,
    val durationMs: Int,
    val cornerDp: Float,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = SignatureNode(interactionSource, this)
}

/**
 * Nodo de dibujo del toque. Todo el estado vive en el nodo (sin recomposición): dos `Animatable` y un `Path`
 * reutilizado. Sin asignaciones por fotograma salvo el recorte, que solo se recalcula al cambiar el tamaño.
 */
private class SignatureNode(
    private val source: InteractionSource,
    private val spec: SignatureIndication,
) : Modifier.Node(), DrawModifierNode {
    private val wave = Animatable(1f)
    private val hold = Animatable(0f)
    private var origin = Offset.Zero
    private var seed = 0f
    private var waveJob: Job? = null
    private var holdJob: Job? = null
    private val ink = Path()
    private val clip = Path()
    private var clipSize = Size.Zero
    private var thin: Stroke? = null
    private var wide: Stroke? = null
    private var hair: Stroke? = null
    private var strokeDensity = 0f

    override fun onAttach() {
        coroutineScope.launch {
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> press(interaction.pressPosition)
                    is PressInteraction.Release, is PressInteraction.Cancel -> release()
                }
            }
        }
    }

    private fun press(at: Offset) {
        origin = at
        seed = (at.x * 0.013f + at.y * 0.007f) % 6.283f
        waveJob?.cancel()
        holdJob?.cancel()
        val easing = when (spec.character) {
            MotionCharacter.TINTA -> InkEase
            MotionCharacter.MONO -> LinearEasing
            else -> OndaraEase
        }
        // Cupertino y Mono solo dibujan la pulsación sostenida: no se anima un canal que nadie pinta.
        val usesWave = spec.character != MotionCharacter.CUPERTINO && spec.character != MotionCharacter.MONO
        if (usesWave) waveJob = coroutineScope.launch {
            wave.snapTo(0f)
            wave.animateTo(1f, tween(spec.durationMs, easing = easing))
        }
        holdJob = coroutineScope.launch {
            if (spec.character == MotionCharacter.MONO) hold.snapTo(1f) else hold.animateTo(1f, tween(90))
        }
    }

    private fun release() {
        holdJob?.cancel()
        holdJob = coroutineScope.launch {
            hold.animateTo(0f, tween(if (spec.character == MotionCharacter.MONO) 120 else 260, easing = LinearEasing))
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val p = wave.value
        val h = hold.value
        if (p >= 1f && h <= 0f) return
        if (clipSize != size) {
            clipSize = size
            clip.reset()
            val small = min(size.width, size.height) <= 64f * density
            val corner = if (small) min(size.width, size.height) / 2f else spec.cornerDp * density
            clip.addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(corner)))
        }
        if (strokeDensity != density) {
            strokeDensity = density
            thin = Stroke(1.5f * density)
            wide = Stroke(6f * density)
            hair = Stroke(density)
        }
        // Leer `wave` y `hold` aquí basta: el nodo se vuelve a dibujar mientras animan, sin recomponer.
        clipPath(clip) { drawSignature(p, h) }
    }

    private fun DrawScope.drawSignature(p: Float, h: Float) {
        val maxR = max(
            max(hypot(origin.x, origin.y), hypot(size.width - origin.x, origin.y)),
            max(hypot(origin.x, size.height - origin.y), hypot(size.width - origin.x, size.height - origin.y)),
        )
        when (spec.character) {
            MotionCharacter.ONDARA, MotionCharacter.STANDARD -> drawWave(p, h, maxR)
            // Cupertino: atenuación suave de toda la superficie, sin anillos.
            MotionCharacter.CUPERTINO -> if (h > 0f) drawRect(spec.tint, alpha = .07f * h)
            // Mono: un filete de 1 px, seco, que desaparece en 120 ms.
            MotionCharacter.MONO -> if (h > 0f) {
                val inset = .75f * density
                drawRect(spec.tint, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset), alpha = .55f * h, style = hair!!)
            }
            MotionCharacter.VINILO -> if (p < 1f) drawGlow(p, maxR)
            // Neón: un anillo con halo, un solo pulso (nunca parpadea).
            MotionCharacter.NEON -> if (p < 1f) {
                val r = maxR * .85f * p
                if (spec.rich) drawCircle(spec.tint, r, origin, alpha = .12f * (1f - p), style = wide!!)
                drawCircle(spec.tint, r, origin, alpha = .55f * (1f - p), style = thin!!)
            }
            // Dinámico: una mancha del color de la portada que se expande y se disuelve.
            MotionCharacter.DINAMICO -> if (p < 1f) drawCircle(spec.tint, maxR * p, origin, alpha = .18f * (1f - p))
            // Tinta: una gota de tinta irregular que se difunde despacio.
            MotionCharacter.TINTA -> if (p < 1f) {
                inkBlot(ink, origin, maxR * .8f * p, seed, if (spec.rich) 48 else 24)
                drawPath(ink, spec.tint, alpha = .13f * (1f - p * p))
                if (h > 0f) drawCircle(spec.tint, maxR * .18f * p, origin, alpha = .08f * h)
            }
        }
    }

    /** La onda doble del logotipo: dos frentes concéntricos que nacen en el dedo (el segundo solo en FULL). */
    private fun DrawScope.drawWave(p: Float, h: Float, maxR: Float) {
        val c = spec.tint
        if (h > 0f) drawCircle(c, maxR * p, origin, alpha = .05f * h)
        if (p < 1f) drawCircle(c, maxR * p, origin, alpha = .26f * (1f - p), style = thin!!)
        if (!spec.rich) return
        val p2 = ((p - .18f) / .82f).coerceIn(0f, 1f)
        if (p2 in 0.001f..0.999f) drawCircle(c, maxR * .72f * p2, origin, alpha = .16f * (1f - p2), style = thin!!)
    }

    /** Vinilo: un brillo cálido que se abre como la luz sobre los surcos. */
    private fun DrawScope.drawGlow(p: Float, maxR: Float) {
        val c = spec.tint
        val fade = 1f - p
        val r = maxR * .9f * p
        drawCircle(c, r, origin, alpha = .045f * fade)
        drawCircle(c, r * .66f, origin, alpha = .05f * fade)
        drawCircle(c, r * .33f, origin, alpha = .06f * fade)
        if (spec.rich) drawCircle(c, r, origin, alpha = .12f * fade, style = thin!!)
    }
}

/**
 * Contorno de una gota de tinta: radio modulado por dos armónicos con fase [seed]. Reutiliza [path]. O(points).
 */
internal fun inkBlot(path: Path, center: Offset, radius: Float, seed: Float, points: Int) {
    path.reset()
    for (i in 0..points) {
        val a = i * 2f * PI.toFloat() / points
        val r = radius * (1f + .07f * sin(5f * a + seed) + .045f * sin(9f * a + 2f * seed))
        val x = center.x + r * cos(a)
        val y = center.y + r * sin(a)
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
}

/**
 * Amplitud del audio suavizada (filtro de un polo, τ = 220 ms) que se actualiza una vez por fotograma solo mientras
 * [active]. Se lee en la fase de dibujo. El filtro atenúa las variaciones rápidas (una cuadrada de 3 Hz sale con menos de
 * 0,4 de pico a pico) y los efectos que lo usan modulan poco brillo y poca superficie; no sustituye a una medición en dispositivo.
 */
@Composable
fun rememberSmoothedAmplitude(active: Boolean): FloatState {
    val source = LocalAudioAmplitude.current
    val state = remember { mutableFloatStateOf(0f) }
    val smoother = remember { AmplitudeSmoother() }
    LaunchedEffect(active, source) {
        if (!active) {
            smoother.reset()
            state.floatValue = 0f
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        // Una sola lambda para todo el bucle: sin asignaciones por fotograma.
        val onFrame: (Long) -> Unit = { now ->
            state.floatValue = smoother.step(source(), (now - last) / 1_000_000f)
            last = now
        }
        while (true) withFrameNanos(onFrame)
    }
    return state
}

/** Segundos transcurridos mientras [running]; se congela (sin fotogramas) al pausar. */
@Composable
fun rememberAmbientClock(running: Boolean, speed: () -> Float = { 1f }): FloatState {
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        var last = withFrameNanos { it }
        val onFrame: (Long) -> Unit = { now ->
            time.floatValue += (now - last) / 1_000_000_000f * speed()
            last = now
        }
        while (true) withFrameNanos(onFrame)
    }
    return time
}

/**
 * Microinteracción de Me gusta: al marcar, el glifo late (de 0,72 a 1 con un muelle elástico) y el tema añade su
 * firma: Ondara suelta la onda doble con seis gotas; Vinilo, un surco fino; Neón, un anillo (con halo solo en FULL);
 * Dinámico, un disco del color de la portada; Tinta, una gota que se difunde. Cupertino y Mono solo laten. Al
 * desmarcar se encoge un poco y cualquier resto se borra; con movimiento reducido no hay animación. Los trazos se
 * crean una vez por densidad y la firma solo se dibuja mientras dura (560 ms).
 *
 * @param key elemento al que se refiere [liked] (p. ej. el id de la canción); si cambia, no se celebra.
 */
@Composable
fun Modifier.likeBurst(liked: Boolean, color: Color, key: Any? = null): Modifier {
    val motion = OndaraTheme.motion
    val budget = OndaraTheme.motionBudget
    val character = OndaraTheme.character
    val pop = remember { Animatable(1f) }
    val burst = remember { Animatable(1f) }
    val previous = remember { booleanArrayOf(liked) }
    val previousKey = remember { arrayOfNulls<Any>(1).also { it[0] = key } }
    val density = LocalDensity.current
    val ring = remember(density) { Stroke(with(density) { 1.5.dp.toPx() }) }
    val halo = remember(density) { Stroke(with(density) { 6.dp.toPx() }) }
    val blot = remember { Path() }
    val signed = budget.decorative && character != MotionCharacter.MONO && character != MotionCharacter.CUPERTINO
    LaunchedEffect(liked, key, motion.reduced, signed) {
        // Solo celebra un cambio sobre el mismo elemento: al pasar a otra canción ya marcada no hay animación.
        val changed = liked != previous[0] && key == previousKey[0]
        previous[0] = liked
        previousKey[0] = key
        if (motion.reduced || !changed) {
            // Primer montaje, cambio de accesibilidad o de presupuesto: estado de reposo, sin restos.
            pop.snapTo(1f)
            burst.snapTo(1f)
            return@LaunchedEffect
        }
        if (liked) {
            launch {
                pop.snapTo(.72f)
                pop.animateTo(1f, spring(.42f, 520f))
            }
            if (signed) launch {
                burst.snapTo(0f)
                burst.animateTo(1f, tween(560, easing = OndaraEase))
            } else burst.snapTo(1f)
        } else {
            burst.snapTo(1f)
            pop.snapTo(.88f)
            pop.animateTo(1f, spring(.7f, 600f))
        }
    }
    return this
        .drawBehind {
            val p = burst.value
            if (p >= 1f || !liked || !signed) return@drawBehind
            val center = Offset(size.width / 2f, size.height / 2f)
            val r = size.minDimension * (.35f + .55f * p)
            val fade = 1f - p
            when (character) {
                MotionCharacter.TINTA -> {
                    inkBlot(blot, center, r, 1.3f, 32)
                    drawPath(blot, color, alpha = .22f * fade)
                }
                MotionCharacter.DINAMICO -> drawCircle(color, r, center, alpha = .2f * fade)
                MotionCharacter.VINILO -> drawCircle(color, r * .9f, center, alpha = .45f * fade, style = ring)
                MotionCharacter.NEON -> {
                    if (budget.rich) drawCircle(color, r, center, alpha = .18f * fade, style = halo)
                    drawCircle(color, r, center, alpha = .6f * fade, style = ring)
                }
                else -> {
                    drawCircle(color, r, center, alpha = .6f * fade, style = ring)
                    if (budget.rich) drawCircle(color, r * .7f, center, alpha = .3f * fade, style = ring)
                    val dot = 2.dp.toPx() * fade
                    for (i in 0 until 6) {
                        val a = (i * 60f + 30f) * (PI.toFloat() / 180f)
                        val d = r + 3.dp.toPx() * p
                        drawCircle(color, dot, Offset(center.x + d * cos(a), center.y + d * sin(a)), alpha = fade)
                    }
                }
            }
        }
        .graphicsLayer {
            scaleX = pop.value
            scaleY = pop.value
        }
}
