// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen del estilo de pista de portada: ui/component/SeekBarStyles.kt
package app.ondara.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import app.ondara.core.designsystem.theme.MotionTokensSpec
import app.ondara.core.designsystem.theme.ProgressWave
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.translate
import app.ondara.core.designsystem.theme.EntryChoreography
import app.ondara.core.designsystem.theme.MotionCharacter
import app.ondara.core.designsystem.theme.MotionPolicy
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.LocalTextStyle
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.RevealTravel

enum class ButtonStyle { FILLED, TONAL, GHOST }

/** Botón de Ondara. La forma (píldora o esquina del tema) sale de `shapes.control`. */
@Composable
fun OndaraButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: ButtonStyle = ButtonStyle.FILLED,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    val colors = OndaraTheme.colors
    val shape = OndaraTheme.shapes.control
    val (container, content) = when (style) {
        ButtonStyle.FILLED -> colors.accent to colors.onAccent
        ButtonStyle.TONAL -> colors.surfaceHigh to colors.onBackground
        ButtonStyle.GHOST -> Color.Transparent to colors.accent
    }
    Row(
        modifier
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .pressable(enabled = enabled, haptic = true, onClick = onClick)
            .defaultMinSize(minHeight = OndaraTheme.spacing.touch)
            .clip(shape)
            .background(container)
            .then(if (style == ButtonStyle.GHOST) Modifier.border(1.dp, colors.outline, shape) else Modifier)
            .padding(horizontal = OndaraTheme.spacing.xl, vertical = OndaraTheme.spacing.md),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = content, size = 18.dp)
            Spacer(Modifier.width(OndaraTheme.spacing.sm))
        }
        val type = OndaraTheme.type
        Text(if (type.uppercaseLabels) text.uppercase() else text, style = type.bodyStrong, color = content, maxLines = 1)
    }
}

/** Botón de icono con objetivo táctil de 48 dp. [contentDescription] es obligatorio (TalkBack). */
@Composable
fun OndaraIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalContentColor.current,
    size: Dp = 24.dp,
    container: Color = Color.Transparent,
    enabled: Boolean = true,
    haptic: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    disabledAlpha: Float = 0.35f,
    containerSize: Dp? = null,
    tab: Boolean = false,
    glyphModifier: Modifier = Modifier,
) {
    Box(
        modifier
            .then(if (tab) Modifier.tabPress(onClick) else Modifier.pressable(enabled = enabled, haptic = haptic, onLongClick = onLongClick, onClick = onClick))
            .size(maxOf(OndaraTheme.spacing.touch, size + 20.dp))
            .clip(CircleShape)
            .then(if (containerSize == null) Modifier.background(container) else Modifier.drawBehind { drawCircle(container, containerSize.toPx() / 2) })
            .graphicsLayer { alpha = if (enabled) 1f else disabledAlpha },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, modifier = glyphModifier, tint = tint, size = size)
    }
}

/** Chip de filtro/selección. */
@Composable
fun OndaraChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val container by animateColorAsState(if (selected) colors.accent else colors.surfaceHigh, motion.fade(motion.fastMs), label = "chip")
    val content by animateColorAsState(if (selected) colors.onAccent else colors.onBackground, motion.fade(motion.fastMs), label = "chipContent")
    Row(
        modifier
            .pressable(haptic = true, role = Role.Tab, onClick = onClick)
            .semantics { this.selected = selected }
            .defaultMinSize(minHeight = 36.dp)
            .clip(OndaraTheme.shapes.control)
            .background(container)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = content, size = 16.dp)
            Spacer(Modifier.width(6.dp))
        }
        val type = OndaraTheme.type
        Text(if (type.uppercaseLabels) text.uppercase() else text, style = type.label, color = content, maxLines = 1)
    }
}

/** Conmutador propio: el pulgar viaja con el spring del tema. */
@Composable
fun OndaraSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val progress by animateFloatAsState(if (checked) 1f else 0f, motion.spring(), label = "switch")
    val track by animateColorAsState(if (checked) colors.accent else colors.surfaceHigh, motion.fade(motion.fastMs), label = "track")
    val thumb = if (checked) colors.onAccent else colors.onMuted
    val shape = OndaraTheme.shapes.control
    Box(
        modifier
            .pressable(enabled = enabled, haptic = true, role = Role.Switch) { onCheckedChange(!checked) }
            .semantics { toggleableState = if (checked) ToggleableState.On else ToggleableState.Off }
            .size(width = 52.dp, height = 32.dp)
            .clip(shape)
            .background(track)
            .border(1.dp, colors.outline.copy(alpha = if (checked) 0f else 1f), shape)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f },
    ) {
        Box(
            Modifier
                .padding(4.dp)
                .graphicsLayer { translationX = progress * 20.dp.toPx() }
                .size(24.dp)
                .clip(shape)
                .background(thumb),
        )
    }
}

/**
 * Barra de progreso arrastrable (seek). Se dibuja a mano: pista fina que engorda al tocarla.
 *
 * @param value progreso 0..1 que llega del reproductor.
 * @param onSeek se llama **al soltar**, con el valor final; mientras se arrastra solo se informa por [onScrub].
 */
@Composable
fun OndaraSlider(
    value: Float,
    onSeek: (Float) -> Unit,
    modifier: Modifier = Modifier,
    onScrub: (Float?) -> Unit = {},
    activeColor: Color = OndaraTheme.colors.accent,
    trackColor: Color = OndaraTheme.colors.onBackground.copy(alpha = 0.18f),
    description: String = "",
    buffered: Float = 0f,
    cupertino: Boolean = false,
    coverTrack: Boolean = false,
    wave: Boolean = false,
    playing: Boolean = false,
) {
    val motion = OndaraTheme.motion
    val haptics = rememberHaptics()
    val budget = OndaraTheme.motionBudget
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf(false) }
    fun shown() = if (dragging) dragValue else value.coerceIn(0f, 1f)
    val expanded = dragging || pressed
    val thickness by animateFloatAsState(
        if (expanded) 1f else 0f,
        when {
            coverTrack -> motion.bouncy(.72f, 520f)
            cupertino -> motion.spring()
            else -> motion.bouncy()
        },
        label = "sliderThickness",
    )
    val currentSeek by rememberUpdatedState(onSeek)
    val currentScrub by rememberUpdatedState(onScrub)
    // Onda viva (firma del tema Ondara): ondula mientras suena y se aplana al pausar o al tocar la barra (también en
    // la pista gruesa del reproductor Ondara, que se ensancha recta al pulsarla). En LIGHT queda dibujada pero quieta;
    // en MINIMAL o con movimiento reducido es la línea de siempre.
    val waved = wave && budget.decorative && !cupertino
    val waveLevel by animateFloatAsState(
        if (waved && playing && !expanded) 1f else 0f,
        if (motion.reduced) snap() else tween(if (playing) 700 else 420, easing = FastOutSlowInEasing),
        label = "Onda del progreso",
    )
    // El reloj solo corre mientras la onda se ve en movimiento (no al arrastrar ni en pausa).
    val wavePhase = rememberAmbientClock(waved && playing && !expanded && budget.continuous)
    val wavePath = remember { Path() }
    val waveStroke = remember { arrayOfNulls<Stroke>(1) }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(OndaraTheme.spacing.touch)
            .semantics {
                if (description.isNotEmpty()) contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(shown(), 0f..1f)
                stateDescription = "${(shown() * 100).toInt()} %"
                setProgress { target ->
                    currentSeek(target.coerceIn(0f, 1f))
                    true
                }
            }
            .pointerInput(cupertino, coverTrack) {
                detectTapGestures(
                    onPress = {
                        if (cupertino || coverTrack) {
                            pressed = true
                            try {
                                tryAwaitRelease()
                            } finally {
                                pressed = false
                            }
                        }
                    },
                    onTap = { offset -> currentSeek((offset.x / size.width).coerceIn(0f, 1f)) },
                )
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragValue = (offset.x / size.width).coerceIn(0f, 1f)
                        currentScrub(dragValue)
                    },
                    onDragEnd = {
                        dragging = false
                        currentScrub(null)
                        currentSeek(dragValue)
                    },
                    onDragCancel = {
                        dragging = false
                        currentScrub(null)
                    },
                ) { change, amount ->
                    change.consume()
                    val next = (dragValue + amount / size.width).coerceIn(0f, 1f)
                    if ((next == 0f || next == 1f) && next != dragValue) haptics.edge()
                    dragValue = next
                    currentScrub(next)
                }
            },
    ) {
        val h = if (coverTrack) 7.dp.toPx() * (1f + thickness) else 4.dp.toPx() + 6.dp.toPx() * thickness
        val y = (size.height - h) / 2
        val radius = CornerRadius(h / 2)
        drawRoundRect(trackColor, Offset(0f, y), Size(size.width, h), radius)
        if (buffered > 0f) drawRoundRect(trackColor, Offset(0f, y), Size(size.width * buffered.coerceIn(0f, 1f), h), radius)
        val filled = if (coverTrack) h + (size.width - h) * shown() else size.width * shown()
        if (waveLevel > .01f && filled > h) {
            val stroke = waveStroke[0]?.takeIf { it.width == h } ?: Stroke(h, cap = StrokeCap.Round).also { waveStroke[0] = it }
            val step = 2.dp.toPx()
            val filledDp = (filled - h / 2) / density
            val phase = wavePhase.floatValue * 1000f / MotionTokensSpec.WAVE_PERIOD_MS
            wavePath.reset()
            var x = h / 2
            wavePath.moveTo(x, size.height / 2)
            while (x < filled - h / 2) {
                x = (x + step).coerceAtMost(filled - h / 2)
                wavePath.lineTo(x, size.height / 2 + ProgressWave.offsetDp(x / density, filledDp, phase, waveLevel) * density)
            }
            drawPath(wavePath, activeColor, style = stroke)
        } else {
            drawRoundRect(activeColor, Offset(0f, y), Size(filled, h), radius)
        }
        if (!cupertino && !coverTrack) {
            val thumbR = 6.dp.toPx() * (1f - thickness * 0.4f) + 3.dp.toPx() * thickness
            drawCircle(activeColor, thumbR, Offset(filled.coerceIn(thumbR, size.width - thumbR), size.height / 2))
        }
    }
}

/** Deslizador de valores discretos/continuos para ajustes (crossfade, radio de esquina…). */
@Composable
fun OndaraValueSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    description: String = "",
) {
    val span = range.endInclusive - range.start
    fun snap(fraction: Float): Float {
        val raw = range.start + fraction * span
        if (steps <= 0) return raw
        val step = span / steps
        return range.start + Math.round((raw - range.start) / step) * step
    }
    var scrub by remember { mutableStateOf<Float?>(null) }
    val current by rememberUpdatedState(onValueChange)
    OndaraSlider(
        value = ((scrub?.let(::snap) ?: value) - range.start) / span,
        onSeek = { current(snap(it)) },
        onScrub = { fraction ->
            scrub = fraction
            if (fraction != null) current(snap(fraction))
        },
        modifier = modifier,
        description = description,
    )
}

/** Campo de texto propio sobre `BasicTextField`. */
@Composable
fun OndaraTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    leading: ImageVector? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    imeAction: ImeAction = ImeAction.Done,
    onImeAction: () -> Unit = {},
    singleLine: Boolean = true,
    password: Boolean = false,
) {
    val colors = OndaraTheme.colors
    val shape = OndaraTheme.shapes.control
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        textStyle = OndaraTheme.type.body.copy(color = colors.onBackground),
        cursorBrush = SolidColor(colors.accent),
        singleLine = singleLine,
        visualTransformation = if (password) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(imeAction = imeAction),
        keyboardActions = KeyboardActions(onAny = { onImeAction() }),
        decorationBox = { inner ->
            Row(
                Modifier
                    .defaultMinSize(minHeight = OndaraTheme.spacing.touch)
                    .clip(shape)
                    .background(colors.surfaceHigh)
                    .then(if (OndaraTheme.materials.hairline) Modifier.border(1.dp, colors.outline, shape) else Modifier)
                    .padding(horizontal = OndaraTheme.spacing.lg, vertical = OndaraTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) {
                    Icon(leading, null, tint = colors.onMuted, size = 20.dp)
                    Spacer(Modifier.width(OndaraTheme.spacing.md))
                }
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text(placeholder, color = colors.onMuted, maxLines = 1)
                    inner()
                }
                if (trailing != null) {
                    CompositionLocalProvider(LocalContentColor provides colors.onMuted) { trailing() }
                }
            }
        },
    )
}

/**
 * Marcador de carga con el carácter del tema. El pincel se crea una vez por tamaño (`drawWithCache`) y por fotograma
 * solo se desplaza; con movimiento reducido, en modo ligero o en Mono queda estático (una lista llena de marcadores
 * animados mantiene despierto el reloj de fotogramas).
 *
 * - Ondara: un frente diagonal que pasa y descansa, como una onda que llega a la orilla.
 * - Cupertino y Tinta: respiración de opacidad lenta (0,6 Hz y 0,4 Hz).
 * - Vinilo, Neón y Dinámico: barrido teñido del acento o de la portada.
 */
@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = OndaraTheme.shapes.small) {
    val colors = OndaraTheme.colors
    val base = colors.surfaceHigh
    val character = OndaraTheme.character
    if (OndaraTheme.motion.reduced || OndaraTheme.lite || character == MotionCharacter.MONO) {
        Box(modifier.clip(shape).background(base))
        return
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    val breathing = character == MotionCharacter.CUPERTINO || character == MotionCharacter.TINTA
    val periodMs = when (character) {
        MotionCharacter.ONDARA -> 2_400
        MotionCharacter.CUPERTINO -> 1_700
        MotionCharacter.TINTA -> 2_600
        MotionCharacter.NEON -> 1_600
        MotionCharacter.VINILO -> 2_800
        else -> 2_000
    }
    val phase = transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(
            if (breathing) tween(periodMs, easing = FastOutSlowInEasing) else tween(periodMs, easing = LinearEasing),
            if (breathing) RepeatMode.Reverse else RepeatMode.Restart,
        ),
        label = "phase",
    )
    if (breathing) {
        Box(modifier.clip(shape).drawBehind { drawRect(base, alpha = .55f + .45f * phase.value) })
        return
    }
    val shine = when (character) {
        MotionCharacter.NEON -> colors.accent.copy(alpha = .12f)
        MotionCharacter.VINILO -> colors.accent.copy(alpha = .10f)
        MotionCharacter.DINAMICO -> OndaraTheme.artwork.vibrant.copy(alpha = .14f)
        else -> colors.onBackground.copy(alpha = .08f)
    }
    val diagonal = character == MotionCharacter.ONDARA
    Box(
        modifier
            .clip(shape)
            .background(base)
            .drawWithCache {
                val band = size.width * .8f
                val brush = if (diagonal) {
                    Brush.linearGradient(listOf(Color.Transparent, shine, Color.Transparent), Offset(0f, size.height), Offset(band, 0f))
                } else {
                    Brush.horizontalGradient(listOf(Color.Transparent, shine, Color.Transparent), 0f, band)
                }
                onDrawBehind {
                    // Ondara: el frente cruza en el 70 % del ciclo y descansa el resto.
                    val t = if (diagonal) (phase.value / .7f).coerceAtMost(1f) else phase.value
                    val x = (t * 2f - .5f) * size.width - band / 2f
                    translate(left = x) { drawRect(brush, Offset.Zero, Size(band, size.height)) }
                }
            },
    )
}

/** Separador fino de 1 px, sangrado a la izquierda como en las listas de iOS. */
@Composable
fun Hairline(modifier: Modifier = Modifier, startIndent: Dp = 0.dp) {
    val thickness = if (OndaraTheme.cupertinoChrome) with(LocalDensity.current) { 1f.toDp() } else 1.dp
    Box(modifier.fillMaxWidth().padding(start = startIndent).height(thickness).background(OndaraTheme.colors.outline.copy(alpha = 0.55f)))
}

/** Fila de ajuste: título, descripción opcional y un control al final. */
@Composable
fun SettingRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .defaultMinSize(minHeight = 56.dp)
            .padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = OndaraTheme.colors.accent, size = 22.dp)
            Spacer(Modifier.width(OndaraTheme.spacing.lg))
        }
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, style = OndaraTheme.type.headline, maxLines = 2)
            if (subtitle != null) Text(subtitle, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted, maxLines = 3)
        }
        if (trailing != null) {
            Spacer(Modifier.width(OndaraTheme.spacing.md))
            trailing()
        }
    }
}

/** Título de sección dentro de una pantalla. */
@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text, Modifier.weight(1f).semantics { heading() },
            style = OndaraTheme.type.title, maxLines = if (OndaraTheme.brandBackground || OndaraTheme.cupertinoChrome) 2 else 1,
        )
        if (action != null && onAction != null) {
            Text(
                action,
                Modifier.pressable(onClick = onAction).padding(OndaraTheme.spacing.sm),
                style = OndaraTheme.type.label,
                color = OndaraTheme.colors.accent,
            )
        }
    }
}

/**
 * Anima la aparición de un elemento una sola vez (entrada escalonada de listas). La coreografía depende del carácter
 * del tema (`EntryChoreography`): Ondara sube como una onda, Mono aparece seco y sin recorrido, Vinilo se asienta con
 * un leve giro, Tinta se empapa despacio. Los temas sin carácter conservan la entrada clásica.
 */
@Composable
fun Modifier.staggeredEntry(index: Int, enabled: Boolean): Modifier {
    val motion = OndaraTheme.motion
    if (!enabled) return this
    val lite = OndaraTheme.lite
    val character = OndaraTheme.character
    val budget = OndaraTheme.motionBudget
    val shown = rememberSaveable { mutableStateOf(false) }
    val progress = remember { Animatable(if (shown.value || motion.reduced) 1f else 0f) }
    LaunchedEffect(motion, lite) {
        shown.value = true
        when {
            motion.reduced -> progress.snapTo(1f)
            progress.value >= 1f -> Unit
            character == MotionCharacter.STANDARD || !budget.decorative -> progress.animateTo(1f, motion.reveal(index, lite))
            else -> progress.animateTo(
                1f,
                tween(
                    MotionPolicy.entryDurationMs(character, budget),
                    MotionPolicy.staggerDelayMs(character, index, budget, motion.staggerMs),
                    if (character == MotionCharacter.MONO) LinearEasing else CubicBezierEasing(.2f, 0f, 0f, 1f),
                ),
            )
        }
    }
    if (motion.reduced) return this
    if (character == MotionCharacter.STANDARD || !budget.decorative) {
        return graphicsLayer {
            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
            alpha = progress.value.coerceIn(0f, 1f)
            translationY = if (lite) 0f else (1f - progress.value) * RevealTravel.toPx()
        }
    }
    val rich = budget.rich
    val frame = remember { FloatArray(4) }
    return graphicsLayer {
        EntryChoreography.write(character, progress.value, rich, frame)
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
        alpha = frame[0]
        translationY = frame[1] * density
        scaleX = frame[2]
        scaleY = frame[2]
        rotationZ = frame[3]
    }
}

/** Texto con el estilo local cambiado. */
@Composable
fun ProvideTextStyle(style: androidx.compose.ui.text.TextStyle, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTextStyle provides LocalTextStyle.current.merge(style), content = content)
}
