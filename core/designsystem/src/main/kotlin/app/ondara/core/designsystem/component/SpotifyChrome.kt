package app.ondara.core.designsystem.component

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme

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

/** Botón circular verde de reproducir. */
@Composable
fun SpotifyPlayButton(onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val colors = OndaraTheme.colors
    Box(
        modifier.size(size).clip(CircleShape).background(colors.accent)
            .pressable(haptic = true, onClick = onClick)
            .semantics { contentDescription = "Reproducir" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(OndaraIcons.Play, null, tint = colors.onAccent, size = size * 0.42f)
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
) {
    Box(
        modifier.pressable(haptic = true, onClick = onClick).semantics { this.contentDescription = contentDescription }
            .size(OndaraTheme.spacing.touch),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = tint, size = size)
    }
}

/**
 * Bolita de descarga de Spotify.
 *
 * @param progress 0..1 mientras descarga; `null` si no hay descarga en curso.
 * @param downloaded muestra el check verde.
 */
@Composable
fun SpotifyDownloadBubble(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    downloaded: Boolean = false,
    progress: Float? = null,
    size: Dp = 32.dp,
    contentDescription: String = if (downloaded) "Descargada" else "Descargar",
) {
    val colors = OndaraTheme.colors
    Box(
        modifier.size(size).clip(CircleShape)
            .border(1.dp, if (downloaded) colors.accent else colors.onMuted, CircleShape)
            .background(if (downloaded) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
            .pressable(haptic = true, onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        when {
            progress != null -> Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                drawArc(
                    color = colors.accent,
                    startAngle = -90f,
                    sweepAngle = 360f * progress.coerceIn(0f, 1f),
                    useCenter = false,
                    topLeft = Offset.Zero,
                    size = Size(this.size.width, this.size.height),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
                drawCircle(colors.accent, radius = 2.dp.toPx(), center = center)
            }
            downloaded -> Icon(OndaraIcons.Check, null, tint = colors.accent, size = size * 0.48f)
            else -> Icon(OndaraIcons.Download, null, tint = colors.onBackground, size = size * 0.48f)
        }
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
