package app.ondara.feature.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.rememberHaptics
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.EqBand
import app.ondara.core.model.FilterType

/**
 * Curva de respuesta en vivo (REF 8‑A): eje logarítmico 20 Hz–20 kHz, rejilla discreta y relleno en degradado
 * del color de acento. Cada curva nueva se interpola desde la anterior (180 ms); mientras se arrastra un punto
 * se dibuja sin animación para que siga al dedo. En modo paramétrico los puntos de cada banda se arrastran
 * (X = frecuencia, Y = ganancia) y un toque selecciona la banda. Dibujo O(n) con n = 96 puntos.
 */
@Composable
internal fun ResponseCurveView(
    curve: ResponseCurve,
    bands: List<EqBand>?,
    selected: Int?,
    dimmed: Boolean,
    onSelect: (Int?) -> Unit,
    onBandChange: (Int, EqBand) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OndaraTheme.colors
    val haptics = rememberHaptics()
    val measurer = rememberTextMeasurer()
    var dragging by remember { mutableStateOf<Int?>(null) }
    val from = remember { curve.db.copyOf() }
    val shown = remember { curve.db.copyOf() }
    val progress = remember { Animatable(1f) }
    val target by rememberUpdatedState(curve.db)
    val reduced = OndaraTheme.motion.reduced
    LaunchedEffect(curve) {
        shown.copyInto(from)
        if (dragging != null || reduced) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(CURVE_MS))
        }
    }
    val currentBands by rememberUpdatedState(bands)
    val accent = colors.accent
    val grid = colors.onMuted.copy(alpha = 0.18f)
    val labelStyle = TextStyle(color = colors.onMuted, fontSize = 10.sp)
    Box(
        modifier
            .fillMaxWidth()
            .height(200.dp)
            .clip(OndaraTheme.shapes.large)
            .semantics { contentDescription = "Curva de respuesta del ecualizador" }
            .then(
                if (bands == null) Modifier else Modifier.pointerInput(Unit) {
                    // Solo se captura el gesto si empieza sobre un punto: fuera de ellos la lista sigue desplazándose.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val aspect = size.width / size.height.toFloat()
                        val hit = EqGeometry.nearestBand(currentBands.orEmpty(), down.position.x / size.width, down.position.y / size.height, TOUCH_RADIUS, aspect)
                        if (hit == null) {
                            if (waitForUpOrCancellation() != null) onSelect(null)
                            return@awaitEachGesture
                        }
                        down.consume()
                        onSelect(hit)
                        haptics.tick()
                        dragging = hit
                        drag(down.id) { change ->
                            val band = currentBands?.getOrNull(hit) ?: return@drag
                            change.consume()
                            val gain = if (band.type.hasGain()) EqGeometry.dbOf(change.position.y / size.height) else band.gainDb
                            onBandChange(hit, band.copy(frequencyHz = EqGeometry.hzOf(change.position.x / size.width), gainDb = gain))
                        }
                        dragging = null
                    }
                },
            ),
    ) {
        Canvas(Modifier.fillMaxWidth().height(200.dp)) {
            drawRect(colors.surface)
            drawGrid(grid, measurer, labelStyle)
            val t = progress.value
            val data = target
            val path = Path()
            val fill = Path()
            for (i in data.indices) {
                shown[i] = from.getOrElse(i) { 0f } + (data[i] - from.getOrElse(i) { 0f }) * t
                val x = size.width * i / (data.size - 1)
                val y = size.height * EqGeometry.yOf(shown[i])
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            fill.addPath(path)
            fill.lineTo(size.width, size.height / 2)
            fill.lineTo(0f, size.height / 2)
            fill.close()
            val alpha = if (dimmed) 0.4f else 1f
            drawPath(fill, Brush.verticalGradient(listOf(accent.copy(alpha = 0.32f * alpha), accent.copy(alpha = 0.04f * alpha))))
            drawPath(path, accent.copy(alpha = alpha), style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            bands?.forEachIndexed { i, band ->
                if (!band.enabled) return@forEachIndexed
                val center = Offset(size.width * EqGeometry.xOf(band.frequencyHz), size.height * EqGeometry.yOf(if (band.type.hasGain()) band.gainDb else 0f))
                val active = i == selected
                drawCircle(colors.background, (if (active) 11.dp else 8.dp).toPx(), center)
                drawCircle(accent.copy(alpha = alpha), (if (active) 9.dp else 6.dp).toPx(), center)
                if (active) drawCircle(colors.onAccent, 3.dp.toPx(), center)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGrid(
    grid: androidx.compose.ui.graphics.Color,
    measurer: TextMeasurer,
    style: TextStyle,
) {
    for (db in listOf(-12f, -6f, 0f, 6f, 12f)) {
        val y = size.height * EqGeometry.yOf(db)
        drawLine(grid, Offset(0f, y), Offset(size.width, y), strokeWidth = if (db == 0f) 1.5f else 1f)
        if (db != 0f) drawText(measurer, (if (db > 0) "+" else "") + db.toInt(), Offset(4.dp.toPx(), y - 14.dp.toPx()), style)
    }
    for (hz in EqGeometry.GRID_HZ) {
        val x = size.width * EqGeometry.xOf(hz)
        drawLine(grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        drawText(measurer, EqGeometry.label(hz).replace(" ", ""), Offset(x + 3.dp.toPx(), size.height - 14.dp.toPx()), style)
    }
}

internal fun FilterType.hasGain() = this != FilterType.LOW_PASS && this != FilterType.HIGH_PASS

private const val CURVE_MS = 180
private const val TOUCH_RADIUS = 0.09f
