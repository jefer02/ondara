package app.ondara.tv.search

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberFocusProgress
import app.ondara.core.tvui.rememberFocusedState
import app.ondara.core.tvui.tvFocusFrame

/** Posición con foco dentro del teclado y la última tecla usada. No es estado de Compose: cambiarlo no recompone. */
internal class TvKeyboardFocus {
    var pos: TvKeyPos? = null
    var lastId: String = TvKeyboard.key(TvKeyboard.first).id
}

internal val KEY_WIDTH = 40.dp
internal val KEY_HEIGHT = 40.dp
internal val KEY_GAP = 6.dp

/** Ancho total del teclado: 10 columnas. */
internal val KEYBOARD_WIDTH: Dp = KEY_WIDTH * TvKeyboard.COLUMNS + KEY_GAP * (TvKeyboard.COLUMNS - 1)

/**
 * Teclado en pantalla. Las flechas se resuelven por índice ([TvKeyboard.move]); al salir por un borde se deja a la
 * búsqueda de foco normal (barra lateral, sugerencias, resultados) y al volver se recupera la última tecla. OK actúa
 * al bajar la tecla (no al soltarla) y Borrar se repite mientras se mantiene. El teclado no lee la consulta: escribir
 * no lo recompone, y mover el foco solo cambia las dos teclas implicadas.
 */
@Composable
internal fun TvKeyboardGrid(
    memory: TvFocusMemory,
    focus: TvKeyboardFocus,
    onKey: (TvKey) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .onFocusChanged {
                if (!it.hasFocus) focus.pos = null
                onFocusChange(it.hasFocus)
            }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val move = when (event.key) {
                    Key.DirectionLeft -> TvKeyMove.LEFT
                    Key.DirectionRight -> TvKeyMove.RIGHT
                    Key.DirectionUp -> TvKeyMove.UP
                    Key.DirectionDown -> TvKeyMove.DOWN
                    else -> return@onPreviewKeyEvent false
                }
                val next = focus.pos?.let { TvKeyboard.move(it, move) } ?: return@onPreviewKeyEvent false
                memory.focus(TvKeyboard.key(next).id)
            }
            .focusRestorer()
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(KEY_GAP),
    ) {
        TvKeyboard.rows.forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(KEY_GAP)) {
                row.forEachIndexed { i, key ->
                    val pos = TvKeyPos(r, i)
                    KeyButton(
                        key = key,
                        width = KEY_WIDTH * key.span + KEY_GAP * (key.span - 1),
                        onPress = { onKey(key) },
                        modifier = Modifier
                            .rememberFocus(memory, key.id)
                            .onFocusChanged {
                                if (it.isFocused) {
                                    focus.pos = pos
                                    focus.lastId = key.id
                                }
                            },
                    )
                }
            }
        }
    }
}

private val TvKey.icon: ImageVector?
    get() = when (this) {
        TvKey.Submit -> OndaraIcons.Search
        else -> null
    }

private val TvKey.spoken: String
    get() = when (this) {
        is TvKey.Char -> if (char == ' ') "Espacio" else char.toString()
        else -> label
    }

private val TvKey.repeats: Boolean get() = this == TvKey.Delete

private val OK_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)

@Composable
private fun KeyButton(key: TvKey, width: Dp, onPress: () -> Unit, modifier: Modifier = Modifier) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val idle = colors.surface
    val active = colors.accent
    val content = if (focused) colors.onAccent else colors.onBackground
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier
            .size(width, KEY_HEIGHT)
            .semantics {
                contentDescription = key.spoken
                role = Role.Button
                onClick {
                    onPress()
                    true
                }
            }
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.key !in OK_KEYS) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && (event.nativeKeyEvent.repeatCount == 0 || key.repeats)) onPress()
                true
            }
            .focusable()
            .tvFocusFrame(progress, shape, glow = TvTheme.effects.focusGlow, borderColor = active, scale = KEY_SCALE)
            .drawBehind { drawRoundRect(lerp(idle, active, progress.value), cornerRadius = CornerRadius(10.dp.toPx())) },
        contentAlignment = Alignment.Center,
    ) {
        val icon = key.icon
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = content, size = 20.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(key.label, style = TvTheme.type.bodyStrong, color = content, maxLines = 1)
        }
    }
}

/** Las teclas son pequeñas: crecen algo más que las tarjetas para distinguirse a 3 m. */
private const val KEY_SCALE = 1.12f

/**
 * Campo de la consulta (no enfocable: se escribe con el teclado). Solo este elemento lee la consulta. Una consulta
 * larga muestra su final, que es donde se está escribiendo.
 */
@Composable
internal fun TvQueryField(query: State<String>, modifier: Modifier = Modifier) {
    val colors = OndaraTheme.colors
    val text = query.value
    Row(
        modifier
            .background(colors.surface, RoundedCornerShape(14.dp))
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OndaraIcons.Search, contentDescription = null, tint = colors.onMuted, size = 24.dp)
        Spacer(Modifier.width(14.dp))
        if (text.isEmpty()) {
            Text("Canciones, artistas, álbumes…", style = TvTheme.type.headline, color = colors.onMuted, maxLines = 1)
        } else {
            Text(
                if (text.length > FIELD_CHARS) "…" + text.takeLast(FIELD_CHARS - 1) else text,
                style = TvTheme.type.headline,
                color = colors.onBackground,
                maxLines = 1,
                modifier = Modifier.semantics { contentDescription = "Búsqueda: $text" },
            )
        }
        // Cursor fijo (sin parpadeo: no redibuja cada medio segundo).
        Spacer(Modifier.width(3.dp))
        Box(Modifier.width(2.dp).fillMaxHeight(0.42f).background(colors.accent))
    }
}

private const val FIELD_CHARS = 26
