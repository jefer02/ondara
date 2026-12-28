package app.ondara.core.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.Artwork

/** Tamaños de tarjeta. A 960 × 540 dp caben cuatro tarjetas cuadradas y media por fila: poco contenido, mucho aire. */
enum class TvCardSize(val width: Dp, val height: Dp) {
    Square(160.dp, 160.dp),
    Wide(304.dp, 171.dp),

    /** Vídeo 16:9: tres por fila y un poco de la cuarta (la miniatura 4:3 de YouTube se recorta a su vídeo). */
    Video(240.dp, 135.dp),
}

/**
 * Tarjeta de portada para el control remoto. La portada se pide al tamaño exacto en píxeles en que se dibuja (Coil la
 * recorta además al tope del nivel visual). Con foco: escala 1,06 desde el centro, borde plata y brillo
 * según el nivel; el título pasa de gris a blanco. Solo cambia esta tarjeta al moverse el foco.
 */
@Composable
fun TvCard(
    title: String,
    subtitle: String?,
    artworkUrl: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    size: TvCardSize = TvCardSize.Square,
    round: Boolean = false,
    onFocused: () -> Unit = {},
    /** Texto corto sobre la esquina inferior derecha de la portada (la duración de un vídeo). */
    badge: String? = null,
) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val shape: Shape = if (round) CircleShape else OndaraTheme.shapes.medium
    val px = with(LocalDensity.current) { size.width.roundToPx() }
    val glow = TvTheme.effects.focusGlow
    val border = focusBorderColor
    Column(
        modifier
            .width(size.width)
            .semantics(mergeDescendants = true) { contentDescription = listOfNotNull(title, subtitle).joinToString(", ") }
            .tvClickable(onClick = onClick, onLongClick = onLongClick, onFocus = {
                focused = it
                if (it) onFocused()
            }),
    ) {
        Box(
            Modifier
                .size(size.width, size.height)
                .tvFocusFrame(progress, shape, glow, border, origin = TransformOrigin(0.5f, 0.5f)),
        ) {
            Artwork(artworkUrl, Modifier.fillMaxSize().clip(shape), shape = shape, sizePx = px)
            if (badge != null) CardBadge(badge, Modifier.align(Alignment.BottomEnd).padding(8.dp))
        }
        Spacer(Modifier.height(14.dp))
        val colors = OndaraTheme.colors
        Text(
            title,
            style = TvTheme.type.bodyStrong,
            maxLines = 1,
            color = colors.onBackground,
            modifier = Modifier.graphicsLayer { alpha = 0.78f + 0.22f * progress.value },
        )
        if (subtitle != null) {
            Text(subtitle, style = TvTheme.type.label, maxLines = 1, color = colors.onMuted)
        }
    }
}

/** Píldora oscura sobre la portada: blanco sobre negro al 78 %, contraste holgado sobre cualquier imagen. */
@Composable
private fun CardBadge(text: String, modifier: Modifier) {
    Box(modifier.background(BADGE, OndaraTheme.shapes.small).padding(horizontal = 8.dp, vertical = 2.dp)) {
        Text(text, style = TvTheme.type.label, maxLines = 1, color = Color.White)
    }
}

private val BADGE = Color.Black.copy(alpha = 0.78f)
