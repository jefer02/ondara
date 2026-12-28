package app.ondara.tv

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import app.ondara.core.tvui.TvTheme
import kotlinx.coroutines.launch

/**
 * Para el primer elemento de una lista con cartel o cabecera arriba (Reproduciendo, Inicio, Videos, detalles): cuando
 * el foco entra en él, la lista vuelve al principio. Sin esto, el pivote del foco solo desplaza lo justo para ver el
 * botón enfocado y el cartel queda cortado por arriba (sin portada, sin título) al volver desde las filas de abajo.
 *
 * Se espera un fotograma para que este desplazamiento llegue después del del foco y lo sustituya en vez de pelear con
 * él. En el nivel MINIMAL (sin animaciones) salta directamente.
 */
@Composable
fun rememberRevealTopOnFocus(list: LazyListState): Modifier {
    val scope = rememberCoroutineScope()
    val animate = TvTheme.effects.screenMs != 0
    return remember(list, scope, animate) {
        Modifier.onFocusChanged { if (it.hasFocus) scope.launch { revealTop(list, animate) } }
    }
}

private suspend fun revealTop(list: LazyListState, animate: Boolean) {
    withFrameNanos { }
    if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) return
    if (animate) list.animateScrollToItem(0) else list.scrollToItem(0)
}
