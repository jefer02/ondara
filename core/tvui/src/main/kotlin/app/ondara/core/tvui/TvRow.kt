package app.ondara.core.tvui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlin.math.abs

/**
 * Desplazamiento "con pivote" para el control remoto: el elemento con foco se coloca en una fracción fija del contenedor
 * ([parentFraction]) en lugar de asomarse por el borde. Así el foco siempre está donde el ojo lo espera y mantener una
 * flecha pulsada desplaza la lista a ritmo constante. O(1) por petición.
 */
@OptIn(ExperimentalFoundationApi::class)
class TvPivotSpec(
    private val parentFraction: Float,
    private val leadingPx: Float = 0f,
    private val stiffness: Float = 900f,
    /** Columnas: si el elemento ya se ve entero no se mueve nada (el destacado y la primera fila caben juntos). */
    private val onlyWhenHidden: Boolean = false,
) : BringIntoViewSpec {
    @Deprecated("Lo define la interfaz por compatibilidad")
    override val scrollAnimationSpec: AnimationSpec<Float> get() = spring(dampingRatio = 1f, stiffness = stiffness)

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        if (onlyWhenHidden && offset >= 0f && offset + size <= containerSize) return 0f
        val target = maxOf(leadingPx, parentFraction * containerSize)
        val fits = abs(size) <= containerSize
        val available = containerSize - target
        val leadingTarget = if (fits && available < size) containerSize - size else target
        return offset - leadingTarget
    }
}

/** Proveedor del pivote para filas horizontales: el foco queda alineado con el inicio del contenido. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideRowPivot(leading: Dp, content: @Composable () -> Unit) {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { leading.toPx() }
    val spec = remember(px) { TvPivotSpec(parentFraction = 0f, leadingPx = px) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Proveedor del pivote para columnas de filas: si la fila con foco no se ve entera, queda a [fraction] de la altura;
 * si ya se ve, no se desplaza.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProvideColumnPivot(fraction: Float = 0.3f, content: @Composable () -> Unit) {
    val spec = remember(fraction) { TvPivotSpec(parentFraction = fraction, onlyWhenHidden = true) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec, content = content)
}

/**
 * Fila de TV: título y lista horizontal con claves estables.
 *
 * - Izquierda y derecha se resuelven **por índice** dentro de la fila, no con la búsqueda geométrica de foco: el
 *   resultado es siempre la tarjeta vecina (nunca la barra lateral que queda encima de las tarjetas desplazadas) y
 *   cada pulsación cuesta O(1), lo que mantiene fluido el recorrido con la flecha pulsada. Izquierda en la primera
 *   tarjeta sí sale de la fila (hacia la barra lateral).
 * - `focusRestorer` devuelve el foco a la tarjeta en la que estaba al volver a la fila desde arriba o abajo.
 *
 * [itemContent] recibe el modificador que debe aplicar al elemento enfocable de cada tarjeta.
 */
@Composable
fun <T : Any> TvRow(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    state: LazyListState = rememberLazyListState(),
    itemContent: @Composable (item: T, focusModifier: Modifier) -> Unit,
) {
    val focus = remember { RowFocus() }
    val scope = rememberCoroutineScope()
    val currentItems by rememberUpdatedState(items)
    val currentKey by rememberUpdatedState(key)
    fun move(target: Int) {
        val item = currentItems.getOrNull(target) ?: return
        val requester = focus.requester(currentKey(item))
        if (!tryFocus(requester)) {
            scope.launch {
                state.scrollToItem(target)
                withFrameNanos { }
                tryFocus(requester)
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        RowTitle(title, subtitle)
        ProvideRowPivot(TvSpacing.contentStart) {
            LazyRow(
                state = state,
                modifier = Modifier
                    .fillMaxWidth()
                    .onPreviewKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                        val index = focus.index
                        when (event.key) {
                            Key.DirectionLeft -> if (index > 0) {
                                move(index - 1)
                                true
                            } else {
                                false
                            }
                            // Al final de la fila la flecha derecha no hace nada (no salta a otra fila).
                            Key.DirectionRight -> {
                                if (index in 0 until currentItems.lastIndex) move(index + 1)
                                index >= 0
                            }
                            else -> false
                        }
                    }
                    .focusRestorer()
                    .focusGroup(),
                contentPadding = PaddingValues(
                    start = TvSpacing.contentStart,
                    end = TvSpacing.safeHorizontal,
                    top = TvSpacing.focusBleed,
                    bottom = TvSpacing.focusBleed,
                ),
                horizontalArrangement = Arrangement.spacedBy(TvSpacing.cardGap),
            ) {
                itemsIndexed(items, key = { _, item -> key(item) }) { index, item ->
                    val itemKey = key(item)
                    itemContent(
                        item,
                        Modifier
                            .focusRequester(focus.requester(itemKey))
                            .onFocusChanged { if (it.isFocused) focus.index = index else if (focus.index == index) focus.index = -1 },
                    )
                }
            }
        }
    }
}

/** Índice con foco y peticionarios por clave. No es estado de Compose: cambiarlo no recompone. */
private class RowFocus {
    var index = -1
    private val requesters = HashMap<Any, FocusRequester>()
    fun requester(key: Any): FocusRequester = requesters.getOrPut(key) { FocusRequester() }
}

@Composable
private fun RowTitle(title: String, subtitle: String?) {
    Row(Modifier.padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal)) {
        Text(title, style = TvTheme.type.headline, color = OndaraTheme.colors.onBackground, maxLines = 1)
        if (subtitle != null) {
            Spacer(Modifier.size(12.dp))
            Text(subtitle, style = TvTheme.type.secondary, color = OndaraTheme.colors.onMuted, maxLines = 1)
        }
    }
}

/** Fila en carga: siluetas del tamaño exacto de las tarjetas (nunca un círculo giratorio). No es enfocable. */
@Composable
fun TvSkeletonRow(
    modifier: Modifier = Modifier,
    cardWidth: Dp = TvCardSize.Square.width,
    count: Int = 6,
    cardHeight: Dp = cardWidth,
) {
    Column(modifier.fillMaxWidth()) {
        Skeleton(
            Modifier.padding(start = TvSpacing.contentStart).size(width = 220.dp, height = 24.dp),
            shape = OndaraTheme.shapes.small,
        )
        Row(
            Modifier.padding(start = TvSpacing.contentStart, top = TvSpacing.focusBleed, bottom = TvSpacing.focusBleed),
            horizontalArrangement = Arrangement.spacedBy(TvSpacing.cardGap),
        ) {
            repeat(count) {
                Column {
                    Skeleton(Modifier.size(cardWidth, cardHeight), shape = OndaraTheme.shapes.medium)
                    Spacer(Modifier.height(12.dp))
                    Skeleton(Modifier.size(width = cardWidth * 0.8f, height = 18.dp))
                    Spacer(Modifier.height(8.dp))
                    Skeleton(Modifier.size(width = cardWidth * 0.5f, height = 14.dp))
                }
            }
        }
    }
}
