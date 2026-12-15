// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/component/NavPill.kt y ui/component/AppNavigation.kt
package app.ondara.core.designsystem.component

import androidx.compose.animation.core.Animatable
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
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.OndaraMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private val NavHighlightInset = 8.dp

private val NavHighlightGap = 4.dp

internal val NavRowPadding = NavHighlightInset - NavHighlightGap / 2

@Stable
internal class NavPillState(initial: Int, val motion: OndaraMotion, val lite: Boolean) {
    val reduced get() = motion.reduced
    val liftEnabled get() = !reduced && !lite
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

    suspend fun moveTo(target: Float) = coroutineScope {
        if (reduced) {
            start.snapTo(target)
            end.snapTo(target)
            return@coroutineScope
        }
        val movingRight = target > (start.value + end.value) / 2f
        launch { start.animateTo(target, motion.tabSelection(leading = lite || !movingRight)) }
        end.animateTo(target, motion.tabSelection(leading = lite || movingRight))
    }
}

@Composable
internal fun rememberNavPill(selectedIndex: Int): NavPillState {
    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    val pill = remember(motion, lite) { NavPillState(selectedIndex, motion, lite) }
    LaunchedEffect(selectedIndex, pill) {
        if (selectedIndex < 0) {
            pill.shown.animateTo(0f, motion.navigationFade())
            return@LaunchedEffect
        }
        val target = selectedIndex.toFloat()
        if (pill.shown.value == 0f) {
            pill.start.snapTo(target)
            pill.end.snapTo(target)
        }
        launch { pill.shown.animateTo(1f, motion.navigationFade()) }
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

private fun Modifier.navPillGesture(pill: NavPillState, tabCount: Int, rtl: Boolean, onPick: (Int) -> Unit): Modifier =
    pointerInput(pill, tabCount, rtl) {
        if (tabCount == 0) return@pointerInput
        coroutineScope {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val slot = size.width.toFloat() / tabCount
                fun tabAt(x: Float) = tabPosition(if (rtl) size.width - x else x, slot, tabCount)
                if (pill.liftEnabled) launch { pill.lift.animateTo(1f, pill.motion.pillLift(pressed = true)) }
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
                        val finger = tabAt(x)
                        if (!pill.reduced) launch { pill.start.snapTo(finger); pill.end.snapTo(finger) }
                    }
                }
                if (pill.liftEnabled) launch { pill.lift.animateTo(0f, pill.motion.pillLift(pressed = false)) }
                val target = tabAt(x).roundToInt()
                if (dragging) {
                    launch { pill.moveTo(target.toFloat()) }
                    onPick(target)
                }
            }
        }
    }

@Composable
internal fun Modifier.navPillDrag(pill: NavPillState, tabCount: Int, onPick: (Int) -> Unit): Modifier {
    val pick by rememberUpdatedState(onPick)
    return navPillGesture(pill, tabCount, LocalLayoutDirection.current == LayoutDirection.Rtl) { pick(it) }
}

val OndaraPillHeight = 64.dp
val OndaraPillSide = 24.dp
val OndaraPillGap = 8.dp

@Composable
fun OndaraTabPill(items: List<NavItem>, selectedIndex: Int, onPick: (Int) -> Unit, modifier: Modifier = Modifier) {
    val pill = rememberNavPill(selectedIndex)
    val ink = OndaraTheme.colors.chromeInk
    OndaraChromeSurface(
        modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = OndaraPillSide)
            .padding(bottom = OndaraPillGap).height(OndaraPillHeight).pillTilt(pill.liftEnabled),
        shape = CircleShape,
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = NavRowPadding)
            .navPillDrag(pill, items.size, onPick).navHighlight(pill, items.size, ink)) {
            items.forEachIndexed { index, item ->
                val lit = index == selectedIndex
                val opacity = animateFloatAsState(if (lit) 1f else 0.7f,
                    pill.motion.navigationFade(), label = "selección")
                OndaraIconButton(item.icon, item.label, { onPick(index) },
                    Modifier.weight(1f).fillMaxHeight().semantics { selected = lit }
                        .graphicsLayer {
                            alpha = opacity.value
                            if (pill.liftEnabled) {
                                val center = (pill.start.value + pill.end.value) / 2f
                                val focus = (1f - abs(center - index)).coerceIn(0f, 1f) * pill.shown.value
                                translationY = -2.dp.toPx() * focus
                                scaleX = 1f + .09f * focus
                                scaleY = scaleX
                            }
                        },
                    size = if (index < 2) 22.dp else 24.dp, tint = ink, tab = true)
            }
        }
    }
}
