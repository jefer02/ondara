// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · AudioFxPictures.kt, LabVisualizer.kt, ReverbCard.kt, EightDAudioCard.kt, AudioLabKit.kt
package app.ondara.feature.settings

import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import app.ondara.core.domain.audio.AudioTap
import app.ondara.core.domain.audio.SpectrumAnalyzer
import app.ondara.core.model.AudioLabSettings
import app.ondara.core.model.PerformanceTier
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlin.math.*

internal class PictureClock {
    val level = LevelFollower()
    private var lastTime = -1f

    /** seconds between this frame and the one before */
    var dt = 0f
        private set

    /** once per drawn frame, works out dt and keeps the music level current */
    fun tick(t: Float) {
        if (t == lastTime) {
            dt = 0f
            return
        }
        dt = if (lastTime < 0f) 0f else (t - lastTime).coerceIn(0f, 0.05f)
        level.update(dt)
        lastTime = t
    }
}


internal class LevelFollower {
    private val scratch = FloatArray(1024)
    var level = 0f
        private set
    var punch = 0f
        private set
    private var slow = 0f

    /** call once per frame with the seconds since the last one */
    fun update(dt: Float) {
        val now = AudioTap.level(scratch)
        level += (now - level) * (if (now > level) 0.5f else 0.12f)
        slow += (now - slow) * 0.03f
        // how far above its own recent average it is: a kick or a downbeat
        val p = ((now - slow * 1.25f) * 6f).coerceIn(0f, 1f)
        punch = if (p > punch) p else (punch - dt * 3f).coerceAtLeast(0f)
    }
}


@Composable
internal fun PictureCanvas(draw: DrawScope.(Float, PictureClock) -> Unit) {
    val animate = OndaraTheme.tier != PerformanceTier.MINIMAL && !OndaraTheme.motion.reduced
    val time = remember { mutableFloatStateOf(0f) }
    if (animate) {
        DisposableEffect(Unit) { AudioTap.listen(); onDispose { AudioTap.stopListening() } }
        LaunchedEffect(Unit) {
            val start = withFrameNanos { it }
            while (true) withFrameNanos { time.floatValue = (it - start) / 1e9f }
        }
    }
    val clock = remember { PictureClock() }
    Box(Modifier.fillMaxSize().drawBehind {
        val t = time.floatValue
        clock.tick(t)
        draw(t, clock)
    })
}
private class LevelHistory {
    val values = FloatArray(56)
    var head = 0
    var accumulated = 0f
}

@Composable
internal fun LoudnessPicture(settings: AudioLabSettings) {
    val on by animateFloatAsState(if (settings.loudness) 1f else 0f, tween(400), label = "on")
    val history = remember { LevelHistory() }
    PictureCanvas { t, clock ->
        history.accumulated += clock.dt
        if (history.accumulated > 1f / 24f) {
            history.accumulated = 0f
            val v = if (AudioTap.isLive) clock.level.level * 2.6f
            else 0.18f + 0.12f * sin(t * 2.1f) + 0.1f * sin(t * 5.3f + 1f) + 0.06f * sin(t * 11f)
            history.values[history.head] = v.coerceIn(0.005f, 1.4f)
            history.head = (history.head + 1) % history.values.size
        }
        val w = size.width
        val h = size.height
        val top = 18.dp.toPx()
        val bottom = h - 14.dp.toPx()
        fun yOf(db: Float) = bottom - ((db + 42f) / 42f).coerceIn(0f, 1f) * (bottom - top)
        val ceiling = yOf(-0.5f)

        val compression = settings.compression
        val threshold = -10f - 24f * compression
        val slope = 1f - 1f / (1f + 3f * compression)
        val makeup = if (compression > 0f) -threshold * slope * 0.5f else 0f

        val n = history.values.size
        val barW = (w - 24.dp.toPx()) / n
        for (k in 0 until n) {
            val v = history.values[(history.head + k) % n]
            val inDb = 20f * log10(max(v, 1e-4f))
            val reduced = if (inDb > threshold) (threshold - inDb) * slope else 0f
            val outDb = (inDb + (settings.boostDb + makeup + reduced) * on).coerceAtMost(-0.5f)
            val x = 12.dp.toPx() + k * barW
            val yIn = yOf(min(inDb, 0f))
            val yOut = yOf(outDb)
            val mid = (top + bottom) / 2f
            // what came in, faint; what goes out, solid, mirrored around the middle like a waveform
            val inHalf = (bottom - yIn) / 2f
            val outHalf = (bottom - yOut) / 2f
            drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(x, mid - inHalf), Size(barW * 0.62f, inHalf * 2),
                CornerRadius(barW * 0.3f))
            val limited = on > 0.5f && outDb >= -0.6f
            drawRoundRect(
                if (limited) Color.White else Color.White.copy(alpha = 0.72f),
                Offset(x, mid - outHalf), Size(barW * 0.62f, outHalf * 2), CornerRadius(barW * 0.3f),
            )
        }
        // the ceiling the limiter holds, top and bottom
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        val mid = (top + bottom) / 2f
        val half = (bottom - ceiling) / 2f
        drawLine(Color.White.copy(alpha = 0.3f * on + 0.08f), Offset(10.dp.toPx(), mid - half), Offset(w - 10.dp.toPx(), mid - half),
            1.dp.toPx(), pathEffect = dash)
        drawLine(Color.White.copy(alpha = 0.3f * on + 0.08f), Offset(10.dp.toPx(), mid + half), Offset(w - 10.dp.toPx(), mid + half),
            1.dp.toPx(), pathEffect = dash)
    }
}
private class Spin { var angle = 0f; var phase = 0f }

@Composable
internal fun SpeedPicture(settings: AudioLabSettings) {
    val speed by animateFloatAsState(settings.speed, spring(dampingRatio = 0.9f, stiffness = 80f), label = "speed")
    val pitch by animateFloatAsState(settings.pitch, spring(dampingRatio = 0.9f, stiffness = 80f), label = "pitch")
    val spin = remember { Spin() }
    PictureCanvas { t, clock ->
        val dt = clock.dt
        spin.angle = (spin.angle + dt * 200f * speed) % 360f
        spin.phase += dt * 2.4f * speed
        val h = size.height
        val w = size.width
        val disc = h * 0.36f
        val c = Offset(disc + 18.dp.toPx(), h / 2f)

        // the record
        drawCircle(Color(0xFF16161A), disc, c)
        for (g in 1..5) drawCircle(Color.White.copy(alpha = 0.06f), disc * (0.45f + g * 0.1f), c, style = Stroke(1.dp.toPx()))
        rotate(spin.angle, c) {
            drawArc(
                Brush.sweepGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.22f), Color.Transparent), c),
                startAngle = 0f, sweepAngle = 70f, useCenter = true,
                topLeft = Offset(c.x - disc, c.y - disc), size = Size(disc * 2, disc * 2),
            )
            drawCircle(Color.White.copy(alpha = 0.9f), disc * 0.3f, c)
            drawCircle(Color.Black, disc * 0.06f, Offset(c.x, c.y - disc * 0.16f))
        }
        drawCircle(Color.Black, disc * 0.05f, c)

        // the pitch: shorter waves, higher
        val left = c.x + disc + 22.dp.toPx()
        val right = w - 16.dp.toPx()
        val amp = h * (0.16f + 0.12f * clock.level.level.coerceAtMost(1f))
        val cycles = 2.5f * pitch
        val path = Path()
        var x = left
        while (x <= right) {
            val p = (x - left) / (right - left)
            val env = sin(p * PI.toFloat())
            val y = h / 2f + sin((p * cycles * 2f * PI.toFloat()) - spin.phase) * amp * env
            if (x == left) path.moveTo(x, y) else path.lineTo(x, y)
            x += 2.dp.toPx()
        }
        drawPath(path, Color.White.copy(alpha = 0.9f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
    }
}

// ---- volume curve: the slider's travel against the gain it gives ------------------------------

@Composable
internal fun VolumeCurvePicture(settings: AudioLabSettings, volume: Float) {
    val exponent by animateFloatAsState(if (settings.volumeCurve) settings.exponent else 1f, spring(dampingRatio = 0.85f, stiffness = 160f), label = "exp")
    val limit by animateFloatAsState(if (settings.volumeCurve) settings.limit else 1f, tween(300), label = "limit")
    val position by animateFloatAsState(volume, tween(200), label = "vol")
    PictureCanvas { _, clock ->
        val w = size.width
        val h = size.height
        val plot = Rect(16.dp.toPx(), 14.dp.toPx(), w - 16.dp.toPx(), h - 14.dp.toPx())
        fun at(p: Float) = Offset(plot.left + p * plot.width, plot.bottom - limit * p.pow(exponent) * plot.height)

        // linear, for comparison
        drawLine(Color.White.copy(alpha = 0.16f), Offset(plot.left, plot.bottom), Offset(plot.right, plot.top), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        if (limit < 0.999f) {
            val y = plot.bottom - limit * plot.height
            drawLine(Color.White.copy(alpha = 0.3f), Offset(plot.left, y), Offset(plot.right, y), 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx())))
        }
        val curve = Path()
        val fill = Path().apply { moveTo(plot.left, plot.bottom) }
        for (i in 0..60) {
            val p = at(i / 60f)
            if (i == 0) curve.moveTo(p.x, p.y) else curve.lineTo(p.x, p.y)
            fill.lineTo(p.x, p.y)
        }
        fill.lineTo(plot.right, plot.bottom)
        fill.close()
        drawPath(fill, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.Transparent), plot.top, plot.bottom))
        drawPath(curve, Color.White, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
        // ten equal steps of the slider: see how small the quiet ones are
        for (i in 1..9) {
            val p = at(i / 10f)
            drawLine(Color.White.copy(alpha = 0.25f), Offset(p.x, plot.bottom), Offset(p.x, p.y), 1.dp.toPx())
        }
        val dot = at(position.coerceIn(0f, 1f))
        drawCircle(Color.White.copy(alpha = 0.18f + 0.2f * clock.level.punch), 11.dp.toPx(), dot)
        drawCircle(Color.White, 5.dp.toPx(), dot)
    }
}
private class RoomWaves {
    val born = FloatArray(14) { -100f }
    val strength = FloatArray(14)
    var next = 0
    var nextEmit = 0f
    var lastEmit = -10f

    fun emit(t: Float, s: Float) {
        born[next] = t
        strength[next] = s
        next = (next + 1) % born.size
        lastEmit = t
    }
}

@Composable
internal fun ReverbPicture(settings: AudioLabSettings) {
    val room by animateFloatAsState(settings.roomSize, spring(dampingRatio = 0.8f, stiffness = 120f), label = "room")
    val on by animateFloatAsState(if (settings.reverb) 1f else 0f, tween(400), label = "on")
    val waves = remember { RoomWaves() }
    PictureCanvas { t, clock ->
        val w = size.width
        val h = size.height
        val cy = h / 2f
        val speakerX = w * 0.15f
        val backX = w * 0.05f
        val wallX = w * (0.52f + 0.4f * room)
        val speed = w * 0.42f

        // a wave on every beat when music plays, a calm pulse when it doesn't
        val live = AudioTap.isLive
        val punch = clock.level.punch
        if (t >= waves.nextEmit || (live && punch > 0.55f && t - waves.lastEmit > 0.28f)) {
            waves.emit(t, if (live) 0.55f + 0.45f * min(1f, clock.level.level * 3f + punch) else 0.75f)
            waves.nextEmit = t + if (live) 0.9f else 1.3f
        }

        val reflectivity = (0.35f + 0.55f * settings.roomSize) * (1f - 0.55f * settings.damping)
        val echoAlpha = on * (0.35f + 0.65f * settings.wet) * (0.4f + 0.6f * settings.mix)
        var flash = 0f
        val span = wallX - backX
        for (i in waves.born.indices) {
            val age = t - waves.born[i]
            if (age < 0f || age > 8f) continue
            val d = age * speed
            val first = wallX - speakerX
            if (d <= first || on < 0.01f) {
                // the direct sound; with the reverb off it passes straight through the wall
                val x = speakerX + d
                if (x > w + 20f) continue
                val a = waves.strength[i] * exp(-d / (w * 1.6f))
                drawWave(x, cy, h, d, a * (if (d > first) 1f - on else 1f), rightward = true, softness = 0f)
                continue
            }
            // after the first hit it folds back and forth between the walls, losing energy each time
            val past = d - first
            val bounces = 1 + (past / span).toInt()
            val inLeg = past % span
            val rightward = bounces % 2 == 0
            val x = if (rightward) backX + inLeg else wallX - inLeg
            val a = waves.strength[i] * reflectivity.pow(bounces) * exp(-d / (w * 2.2f)) * echoAlpha
            if (a < 0.02f) continue
            if (inLeg < span * 0.08f && !rightward) flash = max(flash, a * (1f - inLeg / (span * 0.08f)))
            drawWave(x, cy, h, d, a, rightward, softness = settings.damping)
        }

        // the wall, lit for a moment by each wave that reaches it
        val wallH = h * 0.62f
        drawRoundRect(
            Color.White.copy(alpha = (0.18f + 0.55f * on + 0.6f * flash).coerceAtMost(1f)),
            Offset(wallX, cy - wallH / 2), Size(5.dp.toPx(), wallH), CornerRadius(3.dp.toPx()),
        )
        drawSpeaker(Offset(speakerX, cy), 1f + clock.level.punch * 0.12f)
    }
}

private fun DrawScope.drawWave(x: Float, cy: Float, h: Float, travelled: Float, alpha: Float, rightward: Boolean, softness: Float) {
    if (alpha <= 0.005f) return
    val reach = min(h * 0.42f, 14.dp.toPx() + travelled * 0.18f)
    val bulge = reach * 0.42f * if (rightward) 1f else -1f
    val path = Path().apply {
        moveTo(x - bulge * 0.2f, cy - reach)
        quadraticTo(x + bulge, cy, x - bulge * 0.2f, cy + reach)
    }
    if (softness > 0.15f) {
        drawPath(path, Color.White.copy(alpha = alpha * 0.25f * softness), style = Stroke(7.dp.toPx() * softness, cap = StrokeCap.Round))
    }
    drawPath(path, Color.White.copy(alpha = alpha.coerceAtMost(1f)), style = Stroke((2.2f - softness).dp.toPx(), cap = StrokeCap.Round))
}

private fun DrawScope.drawSpeaker(center: Offset, scale: Float) {
    val s = 9.dp.toPx() * scale
    val body = Path().apply {
        moveTo(center.x - s * 1.1f, center.y - s * 0.45f)
        lineTo(center.x - s * 0.4f, center.y - s * 0.45f)
        lineTo(center.x + s * 0.5f, center.y - s * 1.1f)
        lineTo(center.x + s * 0.5f, center.y + s * 1.1f)
        lineTo(center.x - s * 0.4f, center.y + s * 0.45f)
        lineTo(center.x - s * 1.1f, center.y + s * 0.45f)
        close()
    }
    drawPath(body, Color.White.copy(alpha = 0.92f), style = Stroke(1.6.dp.toPx()))
}

@Composable
internal fun OrbitPicture(settings: AudioLabSettings) {
    PictureCanvas { t, _ ->
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = minOf(size.width * 0.34f, size.height * 0.43f)
        val line = Color(0xFF2E2E32)
        repeat(3) { index ->
            drawCircle(
                color = line,
                radius = radius * (index + 1) / 3f,
                center = center,
                style = Stroke(1.dp.toPx()),
            )
        }
        drawLine(line, Offset(center.x - radius, center.y), Offset(center.x + radius, center.y), 1.dp.toPx())
        drawLine(line, Offset(center.x, center.y - radius), Offset(center.x, center.y + radius), 1.dp.toPx())

        val radians = ((if (settings.eightD) t * 360f * settings.rotation else 0f) - 90f) * PI.toFloat() / 180f
        val orbitRadius = radius * (0.25f + settings.depth * 0.75f)
        val source = Offset(
            center.x + cos(radians) * orbitRadius,
            center.y + sin(radians) * orbitRadius,
        )
        drawLine(
            color = Color.White.copy(alpha = if (settings.eightD) 0.32f else 0.12f),
            start = center,
            end = source,
            strokeWidth = 1.dp.toPx(),
        )
        drawCircle(
            color = Color.White.copy(alpha = if (settings.eightD) 1f else 0.35f),
            radius = 5.dp.toPx(),
            center = source,
        )

        val headsetRadius = radius * 0.22f
        drawArc(
            color = Color.White,
            startAngle = 200f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(center.x - headsetRadius, center.y - headsetRadius),
            size = Size(headsetRadius * 2f, headsetRadius * 2f),
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(center.x - headsetRadius, center.y - 2.dp.toPx()),
            size = Size(5.dp.toPx(), 13.dp.toPx()),
        )
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(center.x + headsetRadius - 5.dp.toPx(), center.y - 2.dp.toPx()),
            size = Size(5.dp.toPx(), 13.dp.toPx()),
        )
    }
}


@Composable
internal fun LabVisualizer() {
    val spectrum = remember { SpectrumAnalyzer(DoubleArray(32) { 45.0 * (14000.0 / 45.0).pow(it / 31.0) }) }
    val heights = remember { FloatArray(32) }
    PictureCanvas { t, clock ->
        val live = spectrum.update()
        for (i in heights.indices) {
            val target = if (live) ((spectrum.levels[i] + 14f * i / 31 + 66f) / 54f).coerceIn(0f, 1f)
                else 0.17f + 0.1f * sin(t * 1.3f + i * 0.62f) + 0.05f * sin(t * 2.1f - i * 1.13f)
            val smoothing = if (target > heights[i]) 30f else 7f
            heights[i] += (target - heights[i]) * (if (clock.dt == 0f) 1f else 1f - exp(-clock.dt * smoothing))
            val slot = size.width / heights.size
            val h = max(slot / 2, size.height * heights[i])
            drawRoundRect(Color(0xFF9A9AA0), Offset(slot * (i + 0.25f), size.height - h),
                Size(slot / 2, h), CornerRadius(slot / 4))
        }
    }
}
