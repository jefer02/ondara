package app.ondara.core.tvui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraBrandMark
import app.ondara.core.designsystem.theme.OndaraTheme

@Immutable
data class TvDestination(val key: String, val label: String, val icon: ImageVector)

/**
 * Barra lateral de Ondara TV. Contraída muestra solo iconos; al recibir el foco se abre con los nombres **por encima**
 * del contenido: su tamaño en el diseño no cambia nunca (solo se animan opacidad y posición), así que abrirla no
 * recompone ni remide las pantallas. Al entrar con el control el foco va siempre al destino elegido. OK cambia de
 * pantalla; derecha vuelve al contenido ([onMoveRight]).
 */
@Composable
fun TvSidebar(
    destinations: List<TvDestination>,
    selected: String,
    onSelect: (String) -> Unit,
    requester: (String) -> FocusRequester,
    modifier: Modifier = Modifier,
    onFocusChange: (Boolean) -> Unit = {},
    onMoveRight: () -> Boolean = { false },
    /** Velo opaco bajo los iconos contraídos; `false` sobre un vídeo a pantalla completa (solo con la barra abierta). */
    solid: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    val progress = rememberFocusProgress(expanded)
    val background = OndaraTheme.colors.background
    Box(
        modifier
            .fillMaxHeight()
            .width(TvSpacing.sidebarExpanded)
            .drawBehind {
                val p = progress.value
                val collapsed = TvSpacing.sidebarCollapsed.toPx()
                val veilWidth = collapsed + (size.width - collapsed) * p
                // Velo opaco bajo los iconos (lo que se desliza por debajo no se transparenta) y un fundido corto que,
                // contraída, termina antes del inicio del contenido para no oscurecer la primera letra de cada fila.
                val fade = (FADE_COLLAPSED.dp + (FADE_OPEN - FADE_COLLAPSED).dp * p).toPx()
                val veil = if (solid) background else background.copy(alpha = p)
                if (veil.alpha == 0f) return@drawBehind
                drawRect(veil, size = Size(veilWidth, size.height))
                drawRect(
                    Brush.horizontalGradient(listOf(veil, Color.Transparent), startX = veilWidth, endX = veilWidth + fade),
                    topLeft = Offset(veilWidth, 0f),
                    size = Size(fade, size.height),
                )
            },
    ) {
        Column(
            Modifier
                .fillMaxHeight()
                .padding(start = TvSpacing.safeHorizontal, top = TvSpacing.safeVertical, bottom = TvSpacing.safeVertical)
                .onFocusChanged {
                    expanded = it.hasFocus
                    onFocusChange(it.hasFocus)
                }
                // Derecha vuelve al contenido por su entrada (al último elemento con foco), no por geometría.
                .onPreviewKeyEvent { it.type == KeyEventType.KeyDown && it.key == Key.DirectionRight && onMoveRight() }
                .focusProperties { onEnter = { tryFocus(requester(selected)) } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                OndaraBrandMark(size = 32.dp, animate = false, contentDescription = null)
            }
            Spacer(Modifier.height(36.dp))
            destinations.forEach { destination ->
                SidebarItem(
                    destination = destination,
                    selected = destination.key == selected,
                    expanded = progress,
                    requester = requester(destination.key),
                    onClick = { onSelect(destination.key) },
                )
            }
        }
    }
}

private const val FADE_COLLAPSED = 16
private const val FADE_OPEN = 72

@Composable
private fun SidebarItem(
    destination: TvDestination,
    selected: Boolean,
    expanded: androidx.compose.runtime.State<Float>,
    requester: FocusRequester,
    onClick: () -> Unit,
) {
    var focused by rememberFocusedState()
    val focus = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val iconColor = when {
        focused -> colors.onAccent
        selected -> colors.accent
        else -> colors.onMuted
    }
    Row(
        Modifier
            .height(56.dp)
            .drawBehind {
                // Píldora de foco: cubre el icono y, con la barra abierta, también el nombre.
                val f = focus.value
                if (f > 0f) {
                    val width = 56.dp.toPx() + (PILL_OPEN.dp.toPx() - 56.dp.toPx()) * expanded.value
                    drawRoundRect(colors.accent.copy(alpha = f), size = Size(width, size.height), cornerRadius = CornerRadius(size.height / 2))
                }
                if (selected && f < 1f) {
                    drawCircle(colors.accent.copy(alpha = 1f - f), radius = 3.dp.toPx(), center = Offset(-10.dp.toPx(), size.height / 2))
                }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .focusRequester(requester)
                .semantics { this.selected = selected }
                .tvClickable(onClick = onClick, onFocus = { focused = it }, role = Role.Tab, label = destination.label),
            contentAlignment = Alignment.Center,
        ) {
            Icon(destination.icon, contentDescription = destination.label, tint = iconColor, size = 26.dp)
        }
        Spacer(Modifier.width(14.dp))
        Text(
            destination.label,
            style = TvTheme.type.bodyStrong,
            color = if (focused) colors.onAccent else if (selected) colors.onBackground else colors.onMuted,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                alpha = expanded.value
                translationX = (1f - expanded.value) * -16.dp.toPx()
            },
        )
    }
}

private const val PILL_OPEN = 220
