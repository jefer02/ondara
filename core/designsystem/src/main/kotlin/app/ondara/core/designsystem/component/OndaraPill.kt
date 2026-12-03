// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/component/NavPill.kt y ui/component/AppNavigation.kt
package app.ondara.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val NavHighlightInset = 8.dp

private val NavHighlightGap = 4.dp

internal val NavRowPadding = NavHighlightInset - NavHighlightGap / 2

private val NavHighlightLead = spring<Float>(dampingRatio = 0.82f, stiffness = 700f)
private val NavHighlightTrail = spring<Float>(dampingRatio = 0.82f, stiffness = 320f)

private val PillRise = spring<Float>(dampingRatio = 0.55f, stiffness = 420f)
private val PillSettle = spring<Float>(dampingRatio = 0.7f, stiffness = 300f)

private const val TapSettleMs = 450L

@Stable
internal class NavPillState(initial: Int, val reduced: Boolean) {
    val start = Animatable(initial.coerceAtLeast(0).toFloat())
    val end = Animatable(initial.coerceAtLeast(0).toFloat())
    val shown = Animatable(if (initial >= 0) 1f else 0f)
    val lift = Animatable(0f)

    fun rect(rowSize: Size, tabCount: Int, density: Density): Rect? {
        if (tabCount == 0 || shown.value <= 0f) return null
        val slot = rowSize.width / tabCount
        val halfGap = with(density) { NavHighlightGap.toPx() } / 2f
        val inset = with(density) { NavHighlightInset.toPx() }
        return Rect(start.value * slot + halfGap, inset, (end.value + 1f) * slot - halfGap, rowSize.height - inset)
    }

    suspend fun moveTo(target: Float) = smoothFrames {
        if (reduced) {
            start.snapTo(target)
            end.snapTo(target)
            return@smoothFrames
        }
        val movingRight = target > (start.value + end.value) / 2f
        launch { start.animateTo(target, if (movingRight) NavHighlightTrail else NavHighlightLead) }
        end.animateTo(target, if (movingRight) NavHighlightLead else NavHighlightTrail)
    }
}

@Composable
internal fun rememberNavPill(selectedIndex: Int): NavPillState {
    val reduced = OndaraTheme.motion.reduced
    val pill = remember(reduced) { NavPillState(selectedIndex, reduced) }
    LaunchedEffect(selectedIndex, pill) {
        if (selectedIndex < 0) {
            smoothFrames { pill.shown.animateTo(0f, if (reduced) snap() else tween(200)) }
            return@LaunchedEffect
        }
        val target = selectedIndex.toFloat()
        if (pill.shown.value == 0f) {
            pill.start.snapTo(target)
            pill.end.snapTo(target)
        }
        launch { smoothFrames { pill.shown.animateTo(1f, if (reduced) snap() else tween(200)) } }
        pill.moveTo(target)
    }
    return pill
}

internal fun Modifier.navHighlight(pill: NavPillState, tabCount: Int, ink: Color): Modifier = drawBehind {
    val rect = pill.rect(size, tabCount, this) ?: return@drawBehind
    val lift = pill.lift.value
    val grow = lift * 3.dp.toPx()
    drawRoundRect(
        color = ink.copy(alpha = 0.1f * (1f + 0.7f * lift)),
        topLeft = Offset((if (layoutDirection == LayoutDirection.Rtl) size.width - rect.right else rect.left) - grow, rect.top - grow),
        size = Size(rect.width + grow * 2f, rect.height + grow * 2f),
        cornerRadius = CornerRadius(rect.height / 2f + grow),
        alpha = pill.shown.value,
    )
}

internal fun tabPosition(x: Float, slot: Float, tabCount: Int): Float =
    (x / slot - 0.5f).coerceIn(0f, tabCount - 1f)

private fun Modifier.navPillGesture(pill: NavPillState, tabCount: Int, rtl: Boolean, selectedIndex: () -> Int, onPick: (Int) -> Unit): Modifier =
    pointerInput(pill, tabCount, rtl) {
        if (tabCount == 0) return@pointerInput
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val slot = size.width.toFloat() / tabCount
                fun tabAt(x: Float) = tabPosition(if (rtl) size.width - x else x, slot, tabCount)
                if (!pill.reduced) launch { smoothFrames { pill.lift.animateTo(1f, PillRise) } }
                launch { pill.moveTo(tabAt(down.position.x)) }
                var dragging = false
                var travel = 0f
                var x = down.position.x
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    travel += change.positionChange().x
                    x = change.position.x
                    if (!dragging && abs(travel) > viewConfiguration.touchSlop) dragging = true
                    if (dragging) {
                        change.consume()
                        launch { pill.moveTo(tabAt(x)) }
                    }
                }
                if (!pill.reduced) launch { smoothFrames { pill.lift.animateTo(0f, PillSettle) } }
                val target = tabAt(x).roundToInt()
                launch { pill.moveTo(target.toFloat()) }
                if (dragging) {
                    onPick(target)
                } else {
                    launch {
                        delay(TapSettleMs)
                        val lit = selectedIndex()
                        if (lit >= 0 && lit != target) pill.moveTo(lit.toFloat())
                    }
                }
            }
        }
    }

@Composable
internal fun Modifier.navPillDrag(pill: NavPillState, tabCount: Int, selectedIndex: Int, onPick: (Int) -> Unit): Modifier {
    val lit by rememberUpdatedState(selectedIndex)
    val pick by rememberUpdatedState(onPick)
    return navPillGesture(pill, tabCount, LocalLayoutDirection.current == LayoutDirection.Rtl, { lit }) { pick(it) }
}

val OndaraPillHeight = 64.dp
val OndaraPillSide = 24.dp
val OndaraPillGap = 8.dp

@Composable
fun OndaraTabPill(items: List<NavItem>, selectedIndex: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val pill = rememberNavPill(selectedIndex)
    val ink = OndaraTheme.colors.onBackground
    GlassSurface(
        modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = OndaraPillSide)
            .padding(bottom = OndaraPillGap).height(OndaraPillHeight).pillTilt(!pill.reduced),
        shape = CircleShape,
        opaque = !OndaraTheme.blurEffects,
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = NavRowPadding)
            .navPillDrag(pill, items.size, selectedIndex, onPick).navHighlight(pill, items.size, ink)) {
            items.forEachIndexed { index, item ->
                val lit = index == selectedIndex
                val opacity = animateFloatAsState(if (lit) 1f else 0.7f,
                    if (pill.reduced) snap() else tween(200), label = "selección")
                OndaraIconButton(item.icon, item.label, { onPick(index) },
                    Modifier.weight(1f).fillMaxHeight().semantics { selected = lit }
                        .graphicsLayer { alpha = opacity.value },
                    size = if (index < 2) 22.dp else 24.dp, tint = ink, tab = true)
            }
        }
    }
}
