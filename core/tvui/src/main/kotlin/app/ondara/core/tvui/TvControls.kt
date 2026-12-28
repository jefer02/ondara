package app.ondara.core.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.theme.OndaraTheme

/**
 * Botón de TV: píldora gris que se vuelve plata con el foco (la única acción principal de cada pantalla se distingue
 * por estar enfocada al entrar). El fondo se interpola en la fase de dibujo.
 */
@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    onLongClick: (() -> Unit)? = null,
) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val idle = colors.surfaceHigh
    val active = colors.accent
    val content = if (focused) colors.onAccent else colors.onBackground
    Row(
        modifier
            .heightIn(min = 52.dp)
            .tvClickable(onClick = onClick, onLongClick = onLongClick, onFocus = { focused = it }, label = text)
            .tvFocusFrame(progress, CircleShape, glow = TvTheme.effects.focusGlow, borderColor = active)
            .drawBehind {
                drawRoundRect(lerp(idle, active, progress.value), cornerRadius = CornerRadius(size.height / 2))
            }
            .padding(horizontal = 28.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = content, size = 24.dp)
            Spacer(Modifier.size(12.dp))
        }
        Text(text, style = TvTheme.type.bodyStrong, color = content, maxLines = 1)
    }
}

/**
 * Botón redondo solo con icono (Anterior, Siguiente). [label] es obligatorio: lo lee TalkBack y no hay texto visible.
 */
@Composable
fun TvIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val idle = colors.surfaceHigh
    val active = colors.accent
    val tint = when {
        focused -> colors.onAccent
        enabled -> colors.onBackground
        else -> colors.onMuted
    }
    Box(
        modifier
            .size(60.dp)
            .semantics { contentDescription = label }
            .tvClickable(onClick = { if (enabled) onClick() }, onFocus = { focused = it }, label = label)
            .tvFocusFrame(progress, CircleShape, glow = TvTheme.effects.focusGlow, borderColor = active)
            .drawBehind { drawCircle(lerp(idle, active, progress.value)) },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, size = 28.dp)
    }
}

/**
 * Fila de opción para Ajustes: título, descripción y una marca a la derecha cuando está elegida. Enfocable en todo
 * su ancho; con foco se ilumina el fondo (sin escalar, para que las listas largas no bailen).
 */
@Composable
fun TvOptionRow(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    selected: Boolean = false,
    role: Role = Role.RadioButton,
    trailing: String? = null,
) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val idle = colors.surface.copy(alpha = 0f)
    val active = colors.surfaceHigh
    val border = colors.accent
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .semantics { this.selected = selected }
            .tvClickable(onClick = onClick, onFocus = { focused = it }, role = role, label = title)
            .tvFocusFrame(progress, RoundedCornerShape(16.dp), glow = false, borderColor = border, scale = 1f, border = 2.dp)
            .drawBehind { drawRoundRect(lerp(idle, active, progress.value), cornerRadius = CornerRadius(16.dp.toPx())) }
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = TvTheme.type.bodyStrong, color = colors.onBackground, maxLines = 1)
            if (description != null) {
                Text(description, style = TvTheme.type.label, color = colors.onMuted, maxLines = 2)
            }
        }
        if (trailing != null) {
            Text(trailing, style = TvTheme.type.body, color = colors.onMuted, maxLines = 1)
        }
        if (selected) {
            Spacer(Modifier.size(16.dp))
            Box(Modifier.size(14.dp).background(colors.accent, CircleShape))
        }
    }
}

/** Dato de solo lectura (Ajustes → Este televisor). No es enfocable: no hay nada que hacer con él. */
@Composable
fun TvInfoRow(label: String, value: String, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = TvTheme.type.body, color = OndaraTheme.colors.onMuted, maxLines = 1)
        Spacer(Modifier.size(24.dp))
        Text(value, style = TvTheme.type.body, color = OndaraTheme.colors.onBackground, maxLines = 2, textAlign = TextAlign.End)
    }
}

/**
 * Estado vacío, sin conexión o de error: icono, título, explicación y, si hay algo que hacer, un único botón (que
 * recibe el foco para que nunca quede la pantalla sin elemento enfocado).
 */
@Composable
fun TvMessage(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    actionModifier: Modifier = Modifier,
) {
    Column(
        modifier.widthIn(max = 560.dp).padding(TvSpacing.safeVertical),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(88.dp).background(OndaraTheme.colors.surface, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = OndaraTheme.colors.accent, size = 40.dp)
        }
        Spacer(Modifier.height(24.dp))
        Text(title, style = TvTheme.type.title, color = OndaraTheme.colors.onBackground, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        Text(body, style = TvTheme.type.body, color = OndaraTheme.colors.onMuted, textAlign = TextAlign.Center)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(28.dp))
            TvButton(action, onAction, actionModifier)
        }
    }
}
