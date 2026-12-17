// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/setup/onboarding/ProfileIdCard.kt y ui/component/DeviceTilt.kt.
package app.ondara.feature.account

import app.ondara.core.designsystem.icon.OndaraBrand
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.Avatar
import app.ondara.core.ui.ProfileBadge
import coil3.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.flow.first

/** Ancho entre alto de la tarjeta (maqueta de 332 × 176). */
internal const val ID_CARD_ASPECT = 1.89f

/** El nombre que muestra la tarjeta: «{username}» mientras está vacío. */
internal fun idCardName(username: String): String = username.trim().ifEmpty { "{username}" }

/** «unido el 2 dic 2026». */
internal fun joinedText(epochMs: Long, locale: Locale = Locale.forLanguageTag("es")): String =
    "unido el " + SimpleDateFormat("d MMM yyyy", locale).format(Date(epochMs)).replace(".", "")

/** Número de tarjeta de 14 dígitos (nunca empieza por 0). */
internal fun newProfileTag(random: kotlin.random.Random = kotlin.random.Random.Default): Long =
    random.nextLong(10_000_000_000_000L, 100_000_000_000_000L)

/** Datos que muestran las tarjetas de ¡Hola!, Todo listo y Perfil. */
internal data class CardInfo(val username: String, val photo: Any?, val cardNumber: String, val joinedText: String)

/** La misma tarjeta para la vista previa durante el registro y para el perfil guardado. */
@Composable
internal fun ProfileIdentity(
    profile: ProfileBadge,
    cardNumber: String,
    since: String?,
    onPhotoClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val type = OndaraTheme.type
    Column(
        modifier.fillMaxWidth().clip(OndaraTheme.shapes.large).background(colors.surfaceHigh)
            .drawBehind { drawRect(colors.onMuted.copy(alpha = 0.65f), size = Size(4.dp.toPx(), size.height)) }
            .padding(spacing.xl),
        verticalArrangement = Arrangement.spacedBy(spacing.lg),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("PERFIL · #$cardNumber", Modifier.weight(1f), style = type.code, color = colors.onMuted)
            Icon(OndaraBrand.Mark, null, tint = colors.onMuted, size = 22.dp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(spacing.lg)) {
            Avatar(
                profile,
                Modifier.pressable(onClickLabel = "Cambiar foto de perfil", onClick = onPhotoClick),
                size = 64.dp, background = colors.surface, inkColor = colors.onBackground,
            )
            Column(Modifier.weight(1f)) {
                Text(profile.name.ifBlank { "Tu perfil" }, style = type.title, color = colors.onBackground, maxLines = 2)
                if (since != null) Text(since, style = type.caption, color = colors.onMuted, maxLines = 2)
            }
        }
    }
}

/**
 * Tarjeta de identidad del perfil: «PERFIL USR#…», foto, nombre, fecha de alta y talón lateral con texto vertical.
 * [silver] la pasa a plateado metálico con un brillo en [sheen] (0..1 a lo ancho). Todo escala con el ancho.
 */
@Composable
internal fun ProfileIdCard(
    card: CardInfo,
    modifier: Modifier = Modifier,
    silver: Boolean = false,
    sheen: () -> Float = { 0.5f },
    onPhotoClick: (() -> Unit)? = null,
    marqueeRunning: () -> Boolean = { true },
) {
    val name = idCardName(card.username)
    val shape = RoundedCornerShape(22.dp)
    val bodyText = if (silver) Color(0xFF111114) else Color.White
    val mutedText = if (silver) Color(0xFF3A3A40) else Color(0xFFB5B5B5)
    BoxWithConstraints(
        modifier.fillMaxWidth().aspectRatio(ID_CARD_ASPECT).clip(shape)
            .then(if (silver) Modifier.silverSurface(sheen) else Modifier.background(Color(0xFF2F2F2F))),
    ) {
        val unit = maxWidth / 332f
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxHeight()
                    .padding(start = unit * 22f, top = unit * 20f, end = unit * 12f, bottom = unit * 18f),
            ) {
                Text(
                    "PERFIL USR#${card.cardNumber}",
                    style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = (unit.value * 11f).sp),
                    color = mutedText, maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(unit * 96f).clip(CircleShape)
                            .background(if (silver) Color(0xFF5A5A60) else Color(0xFF4F4F4F))
                            .then(if (onPhotoClick != null) Modifier.clickable(onClick = onPhotoClick) else Modifier),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (card.photo != null) {
                            AsyncImage(card.photo, "Foto de perfil", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else if (onPhotoClick != null) {
                            Icon(OndaraIcons.Add, "Añadir foto de perfil", tint = Color.White.copy(alpha = 0.7f), size = unit * 34f)
                        }
                    }
                    Spacer(Modifier.width(unit * 18f))
                    Column(Modifier.weight(1f)) {
                        if (silver) {
                            Text(
                                "TARJETA DE IDENTIDAD DE",
                                style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = (unit.value * 10f).sp),
                                color = mutedText, maxLines = 1,
                            )
                        }
                        Text(name, style = onbStyle((unit.value * 21f).sp), color = bodyText, maxLines = 1)
                        Text(card.joinedText, style = onbStyle((unit.value * 10.5f).sp, FontWeight.SemiBold), color = bodyText.copy(alpha = 0.85f), maxLines = 1)
                    }
                }
                Spacer(Modifier.weight(1f))
            }
            MarqueeStrip(
                text = "TARJETA DE $name",
                color = if (silver) Color(0xFF2B2B30).copy(alpha = 0.75f) else Color(0xFF8A8A8A),
                background = if (silver) Color.Black.copy(alpha = 0.18f) else Color(0xFF1B1B1B),
                fontSizeSp = unit.value * 17f,
                modifier = Modifier.width(unit * 40f).fillMaxHeight(),
                running = marqueeRunning,
            )
        }
    }
}

/** Una vuelta completa del texto del talón. */
private const val MARQUEE_PERIOD_NANOS = 5_200_000_000f

/** Texto girado un cuarto de vuelta que baja sin fin; se dibuja, no recompone. Se detiene con [running] = false. */
@Composable
internal fun MarqueeStrip(
    text: String,
    color: Color,
    background: Color,
    fontSizeSp: Float,
    modifier: Modifier = Modifier,
    running: () -> Boolean = { true },
) {
    val measurer = rememberTextMeasurer()
    val family = onbStyle(fontSizeSp.sp).fontFamily
    val style = remember(color, fontSizeSp, family) {
        TextStyle(color = color, fontFamily = family, fontSize = fontSizeSp.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
    }
    val layout = remember(text, style) { measurer.measure("$text   ·   ", style) }
    var progress by remember { mutableFloatStateOf(0f) }
    val isRunning by rememberUpdatedState(running)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            if (!isRunning()) {
                snapshotFlow { isRunning() }.first { it }
                last = 0L
            }
            withInfiniteAnimationFrameNanos { now ->
                if (last != 0L) progress = (progress + (now - last) / MARQUEE_PERIOD_NANOS) % 1f
                last = now
            }
        }
    }
    Canvas(modifier.background(background)) {
        val step = layout.size.width.toFloat().coerceAtLeast(1f)
        rotate(90f, pivot = Offset.Zero) {
            translate(left = 0f, top = -size.width / 2f - layout.size.height / 2f) {
                var x = -step + progress * step
                while (x < size.height) {
                    drawText(layout, topLeft = Offset(x, 0f))
                    x += step
                }
            }
        }
    }
}

/** Plata cepillada con un brillo diagonal en [sheen]. */
private fun Modifier.silverSurface(sheen: () -> Float): Modifier = drawWithCache {
    val base = Brush.linearGradient(
        0f to Color(0xFFBFC1C6), 0.35f to Color(0xFFE9EAEE), 0.55f to Color(0xFFA9ABB2),
        0.8f to Color(0xFFD7D9DE), 1f to Color(0xFF9C9EA5),
        start = Offset.Zero, end = Offset(size.width, size.height),
    )
    val lines = (size.height / 3f).toInt()
    onDrawBehind {
        drawRect(base)
        for (i in 0 until lines) {
            val y = i * 3f
            drawLine(Color.White.copy(alpha = if (i % 2 == 0) 0.05f else 0.025f), Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        }
        val center = sheen().coerceIn(-0.2f, 1.2f) * size.width
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent, 0.5f to Color.White.copy(alpha = 0.55f), 1f to Color.Transparent,
                start = Offset(center - size.width * 0.35f, 0f), end = Offset(center + size.width * 0.15f, size.height),
            ),
            blendMode = BlendMode.Screen,
        )
    }
}

/** Inclinación del teléfono en grados para `graphicsLayer` (cambia ~60 veces por segundo: leer solo al dibujar). */
@Stable
internal class DeviceTilt {
    var rotationX by mutableFloatStateOf(0f)
    var rotationY by mutableFloatStateOf(0f)
}

private const val TILT_FOLLOW = 0.9f
private const val TILT_RECENTRE = 0.012f
private const val TILT_SMOOTH = 0.22f
private const val TILT_STILL = 0.05f

/**
 * Escucha el vector de rotación de juego (giroscopio + acelerómetro, sin brújula) solo mientras la pantalla está
 * reanudada. Con [enabled] = false (reducir animaciones o nivel MINIMAL) la tarjeta no se inclina.
 */
@Composable
internal fun rememberDeviceTilt(enabled: Boolean = true, maxDegrees: Float = 14f): DeviceTilt {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val tilt = remember { DeviceTilt() }
    DisposableEffect(context, lifecycleOwner, enabled) {
        val sensors = context.getSystemService(SensorManager::class.java)
        val sensor = sensors?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sensors?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (!enabled || sensors == null || sensor == null) return@DisposableEffect onDispose { }
        val matrix = FloatArray(9)
        val angles = FloatArray(3)
        var restPitch = Float.NaN
        var restRoll = Float.NaN
        var leanX = 0f
        var leanY = 0f
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                SensorManager.getOrientation(matrix, angles)
                val pitch = Math.toDegrees(angles[1].toDouble()).toFloat()
                val roll = Math.toDegrees(angles[2].toDouble()).toFloat()
                if (restPitch.isNaN()) {
                    restPitch = pitch
                    restRoll = roll
                }
                val dPitch = pitch - restPitch
                val dRoll = wrapDegrees(roll - restRoll)
                restPitch += dPitch * TILT_RECENTRE
                restRoll = wrapDegrees(restRoll + dRoll * TILT_RECENTRE)
                leanX += ((-dPitch * TILT_FOLLOW).coerceIn(-maxDegrees, maxDegrees) - leanX) * TILT_SMOOTH
                leanY += ((dRoll * TILT_FOLLOW).coerceIn(-maxDegrees, maxDegrees) - leanY) * TILT_SMOOTH
                if (abs(leanX - tilt.rotationX) >= TILT_STILL || abs(leanY - tilt.rotationY) >= TILT_STILL) {
                    tilt.rotationX = leanX
                    tilt.rotationY = leanY
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        var listening = false
        fun listen(on: Boolean) {
            if (on == listening) return
            listening = on
            if (on) {
                restPitch = Float.NaN
                sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
            } else {
                sensors.unregisterListener(listener)
                leanX = 0f
                leanY = 0f
                tilt.rotationX = 0f
                tilt.rotationY = 0f
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> listen(true)
                Lifecycle.Event.ON_PAUSE -> listen(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) listen(true)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            listen(false)
        }
    }
    return tilt
}

private fun wrapDegrees(d: Float): Float {
    var x = d % 360f
    if (x > 180f) x -= 360f
    if (x < -180f) x += 360f
    return x
}
