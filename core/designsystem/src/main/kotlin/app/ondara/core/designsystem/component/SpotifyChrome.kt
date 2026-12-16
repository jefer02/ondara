package app.ondara.core.designsystem.component

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlin.math.roundToInt

/** Píldora de filtro de Spotify: verde cuando está activa, gris oscuro cuando no. */
@Composable
fun SpotifyChip(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = OndaraTheme.colors
    Text(
        label,
        modifier
            .clip(CircleShape)
            .background(if (selected) colors.accent else colors.surfaceHigh)
            .pressable(haptic = true, onClick = onClick)
            .padding(horizontal = OndaraTheme.spacing.lg, vertical = OndaraTheme.spacing.sm),
        style = OndaraTheme.type.bodyStrong,
        color = if (selected) colors.onAccent else colors.onBackground,
        maxLines = 1,
    )
}

/**
 * Portada del acceso a Ondara Flow: el hueco que Spotify reserva a su DJ, con el verde y la onda
 * de Ondara. Sin la etiqueta BETA ni el arte de Spotify.
 */
@Composable
fun OndaraFlowCover(modifier: Modifier = Modifier, shape: Shape = OndaraTheme.shapes.small) {
    val colors = OndaraTheme.colors
    Box(
        modifier.clip(shape)
            .background(colors.accent)
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
            .semantics { contentDescription = "Ondara Flow" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize(0.58f).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OndaraIcons.Wave, null, tint = colors.accent, size = 22.dp)
        }
    }
}

/** Título de sección grande y en negrita, como las estanterías de Spotify. */
@Composable
fun SpotifySectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
        style = OndaraTheme.type.title.copy(fontWeight = FontWeight.Bold, fontSize = 23.sp, lineHeight = 28.sp),
        maxLines = 1,
    )
}

/**
 * Botón circular verde de reproducir. [enabled] lo atenúa mientras la lista no tiene canciones;
 * con [playing] en true muestra pausa y suena como el transporte de Spotify.
 */
@Composable
fun SpotifyPlayButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 56.dp,
    enabled: Boolean = true,
    playing: Boolean = false,
) {
    val colors = OndaraTheme.colors
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (enabled) colors.accent else colors.accent.copy(alpha = 0.38f))
            .pressable(enabled = enabled, haptic = true, onClick = onClick)
            .semantics { contentDescription = if (playing) "Pausar" else "Reproducir" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (playing) OndaraIcons.Pause else OndaraIcons.Play, null, tint = colors.onAccent, size = size * 0.42f)
    }
}

/** Acción plana (sin vidrio) de las cabeceras de Spotify. */
@Composable
fun SpotifyIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = OndaraTheme.colors.onBackground,
    size: Dp = 26.dp,
    enabled: Boolean = true,
) {
    Box(
        modifier.pressable(enabled = enabled, haptic = true, onClick = onClick).semantics { this.contentDescription = contentDescription }
            .size(OndaraTheme.spacing.touch),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = if (enabled) tint else tint.copy(alpha = 0.35f), size = size)
    }
}

/**
 * Bolita «me gusta» de Spotify: `+` en un círculo gris cuando la canción no está en Tus me gusta
 * y ✓ sobre verde cuando sí. Un toque añade o quita; en el reproductor sustituye al corazón y
 * una pulsación larga puede abrir el selector de playlist ([longClickLabel]).
 *
 * El área táctil es de 48 dp ([OndaraTheme.spacing.touch]) aunque el círculo visible sea pequeño,
 * para que quepa junto al título sin romper el aspecto.
 */
@Composable
fun SpotifyLikeBubble(
    liked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String = "Más opciones",
    bubbleSize: Dp = 30.dp,
) {
    val colors = OndaraTheme.colors
    Box(
        modifier.size(OndaraTheme.spacing.touch)
            .pressable(haptic = true, onLongClickLabel = longClickLabel, onLongClick = onLongClick, onClick = onClick)
            .semantics { contentDescription = if (liked) "Quitar de Tus me gusta" else "Añadir a Tus me gusta" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(bubbleSize).clip(CircleShape)
                .then(if (liked) Modifier.background(colors.accent) else Modifier.border(1.5.dp, colors.onMuted, CircleShape)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (liked) OndaraIcons.Check else OndaraIcons.Add,
                null,
                tint = if (liked) colors.onAccent else colors.onMuted,
                size = bubbleSize * 0.52f,
            )
        }
    }
}

/**
 * Bolita de descarga de Spotify.
 *
 * @param progress 0..1 mientras descarga; `null` si no hay descarga en curso.
 * @param downloaded círculo verde relleno con la flecha, como Spotify.
 * @param paused descarga en pausa: anillo quieto con el triángulo de reanudar.
 */
@Composable
fun SpotifyDownloadBubble(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    downloaded: Boolean = false,
    progress: Float? = null,
    paused: Boolean = false,
    size: Dp = 32.dp,
    contentDescription: String? = null,
) {
    val colors = OndaraTheme.colors
    val percent = progress?.let { (it.coerceIn(0f, 1f) * 100).roundToInt() }
    val description = when {
        downloaded -> contentDescription ?: "Descargada"
        paused -> "Reanudar descarga"
        percent != null -> "Descargando $percent %"
        else -> contentDescription ?: "Descargar"
    }
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (downloaded) colors.accent else Color.Transparent)
            .border(1.dp, if (downloaded) Color.Transparent else colors.onMuted, CircleShape)
            .pressable(haptic = true, onClick = onClick)
            .semantics { this.contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when {
            downloaded -> Icon(OndaraIcons.Download, null, tint = colors.onAccent, size = size * 0.52f)
            progress != null || paused -> DownloadRing(progress ?: 0f, size, paused)
            else -> Icon(OndaraIcons.Download, null, tint = colors.onBackground, size = size * 0.48f)
        }
    }
}

/**
 * Anillo de progreso con la flecha dentro. A 0 % gira un arco corto para que se vea que la cola
 * está viva; en ningún estado queda solo un punto verde. En pausa el anillo se queda quieto y
 * muestra el triángulo para reanudar.
 */
@Composable
private fun DownloadRing(progress: Float, size: Dp, paused: Boolean = false) {
    val colors = OndaraTheme.colors
    val idle = progress < 0.005f
    val spin = rememberInfiniteTransition(label = "downloadRing")
    val angle by spin.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
        label = "downloadRingAngle",
    )
    val start = if (paused) -90f else if (idle) angle - 90f else -90f
    Canvas(Modifier.fillMaxSize().padding(3.dp)) {
        val stroke = 2.dp.toPx()
        val inset = stroke / 2
        val arc = Size(this.size.width - stroke, this.size.height - stroke)
        drawArc(
            color = colors.onMuted.copy(alpha = 0.35f),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arc,
            style = Stroke(width = stroke),
        )
        drawArc(
            color = colors.accent,
            startAngle = start,
            sweepAngle = if (paused) maxOf(360f * progress.coerceIn(0f, 1f), 18f) else if (idle) 60f else maxOf(360f * progress.coerceIn(0f, 1f), 18f),
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arc,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
    Icon(if (paused) OndaraIcons.Play else OndaraIcons.Download, null, tint = colors.onBackground, size = size * 0.4f)
}

/** Flecha de descarga completada: círculo verde con la flecha del tema, como en las filas de Spotify. */
@Composable
fun SpotifyDownloadedBadge(modifier: Modifier = Modifier, size: Dp = 17.dp) {
    Box(modifier.size(size).clip(CircleShape).background(OndaraTheme.colors.accent), contentAlignment = Alignment.Center) {
        Icon(OndaraIcons.Download, "Descargada", tint = OndaraTheme.colors.onAccent, size = size * 0.62f)
    }
}

/** Fila "Agregar a esta playlist": recuadro con + y texto, como Spotify. */
@Composable
fun SpotifyAddRow(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = OndaraTheme.colors
    Row(
        modifier.pressable(haptic = true, onClick = onClick).padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Box(Modifier.size(56.dp).clip(OndaraTheme.shapes.small).background(colors.surfaceHigh), contentAlignment = Alignment.Center) {
            Icon(OndaraIcons.Add, null, tint = colors.onBackground, size = 26.dp)
        }
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Text(text, style = OndaraTheme.type.title.copy(fontWeight = FontWeight.Bold, fontSize = 19.sp), maxLines = 2)
    }
}

/**
 * Tarjeta de «Descargar automáticamente» de Tus me gusta en el tema Spotify: círculo con la flecha
 * de descarga, texto y conmutador tipo píldora. Encendida se tiñe de verde y el círculo se llena,
 * como los controles activos de Spotify. [onCheckedChange] recibe el estado nuevo al tocar.
 */
@Composable
fun SpotifyAutoDownloadCard(
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val shape = OndaraTheme.shapes.large
    val background by animateColorAsState(
        if (enabled) lerp(colors.surfaceHigh, colors.accent, 0.14f) else colors.surfaceHigh,
        motion.fade(motion.fastMs), label = "autoDownloadBackground",
    )
    val border by animateColorAsState(
        if (enabled) colors.accent.copy(alpha = 0.6f) else colors.outline,
        motion.fade(motion.fastMs), label = "autoDownloadBorder",
    )
    Row(
        modifier.fillMaxWidth().clip(shape).background(background)
            .border(1.dp, border, shape)
            .padding(horizontal = OndaraTheme.spacing.md, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(if (enabled) colors.accent else colors.onBackground.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(OndaraIcons.Download, null, tint = if (enabled) colors.onAccent else colors.onMuted, size = 22.dp)
        }
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        Column(Modifier.weight(1f)) {
            Text(
                "Descargar automáticamente",
                style = OndaraTheme.type.title.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
                maxLines = 1,
            )
            Text(
                "Al darle al corazón, la canción se descarga sola.",
                Modifier.padding(top = 2.dp),
                style = OndaraTheme.type.caption,
                color = if (enabled) colors.onBackground.copy(alpha = 0.72f) else colors.onMuted,
                maxLines = 2,
            )
        }
        Spacer(Modifier.width(OndaraTheme.spacing.md))
        SpotifyPillSwitch(enabled, onCheckedChange)
    }
}

/** Conmutador píldora de Spotify: pista verde cuando está encendido y pulgar que viaja con el spring. */
@Composable
private fun SpotifyPillSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val progress by animateFloatAsState(if (checked) 1f else 0f, motion.spring(), label = "spotifySwitch")
    val track by animateColorAsState(
        if (checked) colors.accent else colors.onBackground.copy(alpha = 0.24f),
        motion.fade(motion.fastMs), label = "spotifySwitchTrack",
    )
    val thumb by animateColorAsState(
        if (checked) colors.onAccent else colors.onBackground,
        motion.fade(motion.fastMs), label = "spotifySwitchThumb",
    )
    Box(
        Modifier.pressable(haptic = true, role = Role.Switch) { onCheckedChange(!checked) }
            .semantics {
                contentDescription = "Descargar automáticamente"
                toggleableState = if (checked) ToggleableState.On else ToggleableState.Off
            }
            .size(width = 52.dp, height = 32.dp)
            .clip(CircleShape)
            .background(track),
    ) {
        Box(
            Modifier.padding(4.dp)
                .graphicsLayer { translationX = progress * 20.dp.toPx() }
                .size(24.dp).clip(CircleShape)
                .background(thumb),
        )
    }
}

/** Fila de la barra inferior de Spotify. */
@Composable
fun SpotifyBottomBar(
    items: List<NavItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = OndaraTheme.colors
    Row(
        modifier.fillMaxWidth().background(colors.background).navigationBarsPadding().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, item ->
            val active = i == selected
            androidx.compose.foundation.layout.Column(
                Modifier.weight(1f).pressable(haptic = true, role = androidx.compose.ui.semantics.Role.Tab) { onSelect(i) }
                    .semantics(mergeDescendants = true) {
                        this.selected = active
                        contentDescription = item.label
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(item.icon, null, tint = if (active) colors.onBackground else colors.onMuted, size = 24.dp)
                Spacer(Modifier.size(3.dp))
                Text(
                    item.label,
                    style = OndaraTheme.type.label.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    color = if (active) colors.onBackground else colors.onMuted,
                    maxLines = 1,
                )
            }
        }
    }
}
