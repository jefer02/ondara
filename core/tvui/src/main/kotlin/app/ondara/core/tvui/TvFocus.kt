package app.ondara.core.tvui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.OndaraTheme

/** Escala del elemento con foco: se distingue a 3 m sin mover el diseño (solo `graphicsLayer`). */
const val TV_FOCUS_SCALE = 1.06f

/**
 * Progreso 0..1 del foco, animado en [TvEffects.focusMs] (120–180 ms; 0 con "reducir animaciones"). La animación se
 * puede interrumpir: un cambio de foco a mitad retoma desde el valor actual y nunca hace esperar al control.
 */
@Composable
fun rememberFocusProgress(focused: Boolean): State<Float> {
    val ms = TvTheme.effects.focusMs
    return animateFloatAsState(if (focused) 1f else 0f, if (ms == 0) tween(0) else tween(ms), label = "foco")
}

/**
 * Marco de foco dibujado: escala 1,06, borde claro de 3 dp y, en el nivel alto, un brillo suave alrededor. El
 * progreso se lee en las fases de capa y dibujo, así que animarlo no recompone. Sin sombras grises (DESIGN.md).
 */
fun Modifier.tvFocusFrame(
    progress: State<Float>,
    shape: Shape,
    glow: Boolean,
    borderColor: Color,
    scale: Float = TV_FOCUS_SCALE,
    origin: TransformOrigin = TransformOrigin.Center,
    border: Dp = 3.dp,
): Modifier = this
    .graphicsLayer {
        val p = progress.value
        val s = 1f + (scale - 1f) * p
        scaleX = s
        scaleY = s
        transformOrigin = origin
    }
    .drawWithContent {
        val p = progress.value
        if (glow && p > 0f) {
            // Tres halos concéntricos de baja opacidad: barato (sin desenfoque) y sin gris.
            for (i in 1..GLOW_RINGS) {
                val grow = (GLOW_STEP * i).dp.toPx()
                val outline = shape.createOutline(Size(size.width + grow * 2, size.height + grow * 2), layoutDirection, this)
                translate(-grow, -grow) {
                    drawOutline(outline, borderColor.copy(alpha = GLOW_ALPHA / i * p))
                }
            }
        }
        drawContent()
        if (p > 0f) {
            val width = border.toPx()
            val inset = width / 2
            val outline = shape.createOutline(Size(size.width - width, size.height - width), layoutDirection, this)
            translate(inset, inset) { drawOutline(outline, borderColor.copy(alpha = p), style = Stroke(width)) }
        }
    }

private const val GLOW_RINGS = 3
private const val GLOW_STEP = 4f
private const val GLOW_ALPHA = 0.16f

/**
 * Elemento enfocable y pulsable con el control: OK abre ([onClick]) y OK mantenido abre el menú ([onLongClick]). Sin
 * ripple: la respuesta visible es el propio foco. [onFocus] informa del cambio (para recordar la posición).
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.tvClickable(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onFocus: (Boolean) -> Unit = {},
    role: Role = Role.Button,
    label: String? = null,
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    this
        // Enfocable también en modo táctil (algunos mandos con panel táctil o ratón lo activan).
        .focusProperties { canFocus = true }
        .onFocusChanged { onFocus(it.isFocused) }
        .combinedClickable(
            interactionSource = interaction,
            indication = null,
            role = role,
            onClickLabel = label,
            onLongClick = onLongClick,
            onClick = onClick,
        )
}

/**
 * Recuerda qué elemento tenía el foco en una pantalla y lo devuelve al volver a ella, aunque la pantalla haya salido de
 * la composición (se guarda con `rememberSaveable`). Las claves deben ser estables (ids de canción, álbum…).
 * Pedir foco es O(1).
 */
@Stable
class TvFocusMemory internal constructor(initial: String?) {
    /** No se lee durante la composición: cambiarlo no recompone. */
    var lastKey: String? = initial
        internal set

    private val requesters = HashMap<String, FocusRequester>()

    fun requester(key: String): FocusRequester = requesters.getOrPut(key) { FocusRequester() }

    fun onFocused(key: String) {
        lastKey = key
    }

    /** Intenta devolver el foco al último elemento; `false` si ya no está en pantalla. */
    fun restore(): Boolean = lastKey?.let { requesters[it] }?.let(::tryFocus) ?: false

    fun focus(key: String): Boolean = requesters[key]?.let(::tryFocus) ?: false

    companion object {
        val Saver: Saver<TvFocusMemory, String> = Saver(save = { it.lastKey ?: "" }, restore = { TvFocusMemory(it.ifEmpty { null }) })
    }
}

/** `requestFocus` lanza si el elemento ya no está compuesto; eso cuenta como "no se pudo". */
fun tryFocus(requester: FocusRequester): Boolean = try {
    requester.requestFocus()
} catch (_: IllegalStateException) {
    false
}

@Composable
fun rememberTvFocusMemory(): TvFocusMemory = rememberSaveable(saver = TvFocusMemory.Saver) { TvFocusMemory(null) }

/** Registra el elemento [key] en la memoria de foco de su pantalla. */
fun Modifier.rememberFocus(memory: TvFocusMemory, key: String): Modifier = this
    .focusRequester(memory.requester(key))
    .onFocusChanged { if (it.isFocused) memory.onFocused(key) }

/**
 * Al entrar en una pantalla devuelve el foco al último elemento; si ya no existe (la lista cambió) usa [fallback].
 * Reintenta durante unos fotogramas porque las listas perezosas componen sus elementos un fotograma después.
 */
@Composable
fun RestoreFocusEffect(memory: TvFocusMemory, enabled: Boolean, fallback: () -> Boolean) {
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        repeat(RESTORE_FRAMES) {
            withFrameNanos { }
            if (memory.restore() || fallback()) return@LaunchedEffect
        }
    }
}

private const val RESTORE_FRAMES = 6

/** Pone el foco en [requester] al aparecer (diálogos, mensajes). Reintenta unos fotogramas por la misma razón. */
@Composable
fun FocusOnEnterEffect(requester: FocusRequester, key: Any? = Unit) {
    LaunchedEffect(key) {
        repeat(RESTORE_FRAMES) {
            withFrameNanos { }
            if (tryFocus(requester)) return@LaunchedEffect
        }
    }
}

/** Estado de foco local de un elemento: cambia solo ese elemento al recibir o perder el foco. */
@Composable
fun rememberFocusedState() = remember { mutableStateOf(false) }

/** Color del borde y del brillo del foco: el acento plata del tema. */
val focusBorderColor: Color @Composable get() = OndaraTheme.colors.accent
