// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · FxCardStack.kt, LabHeaderCard.kt
package app.ondara.feature.settings

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PerformanceTier
import kotlinx.coroutines.delay

private const val ShownCards = 3
private const val FrontSeconds = 3_200L

/** the plain card shown while no effect is on */
private const val IdleKey = "idle"

/** one card in the stack, it stays after its effect goes off until it has slid away */
private class StackCard(val key: String, val label: String?) {
    var leaving by mutableStateOf(false)

    /** where it last stood in the fan, so it slides out from there */
    var lastDepth = 0
}

@Composable
internal fun FxCardStack(effects: List<String>) {
    val animate = !OndaraTheme.motion.reduced && OndaraTheme.tier != PerformanceTier.MINIMAL
    val cards = remember { mutableStateListOf<StackCard>() }
    val wanted = if (effects.isEmpty()) listOf(IdleKey) else effects
    LaunchedEffect(wanted) {
        val labels = effects.associateWith { it }
        val staying = wanted.map { key ->
            cards.firstOrNull { it.key == key }?.also { it.leaving = false } ?: StackCard(key, labels[key])
        }
        val going = cards.filter { it.key !in wanted }.onEach { it.leaving = true }
        cards.clear()
        cards.addAll(staying + going)
    }

    val staying = cards.filterNot { it.leaving }
    val count = staying.size
    var front by remember { mutableIntStateOf(0) }
    LaunchedEffect(count, animate) {
        while (count > 1 && animate) {
            delay(FrontSeconds)
            // not while the sheet covers it: nobody would see it turn

            front++
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth().height(220.dp).clipToBounds()
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = count > 1) { front++ },
    ) {
        cards.forEach { card ->
            key(card.key) {
                val index = staying.indexOf(card)
                val depth = if (index >= 0) (index - front).mod(count) else card.lastDepth
                card.lastDepth = depth
                StackedCard(
                    card = card,
                    depth = depth,
                    position = index + 1,
                    count = count,
                    animate = animate,
                    onGone = { cards.remove(card) },
                )
            }
        }
    }
}

@Composable
private fun BoxScope.StackedCard(
    card: StackCard,
    depth: Int,
    position: Int,
    count: Int,
    animate: Boolean,
    onGone: () -> Unit,
) {
    // where it stands in the fan, sprung, so a turn reads as a shuffle
    val place by animateFloatAsState(depth.toFloat(), if (animate) spring(dampingRatio = 0.82f, stiffness = 170f) else snap(), label = "fan")
    // 1 is down behind the sheet: a card rises from there when its effect goes on, and goes back
    val rise = remember { Animatable(1f) }
    LaunchedEffect(card.leaving) {
        rise.animateTo(if (card.leaving) 1f else 0f, if (animate) spring(dampingRatio = 0.86f, stiffness = 120f) else snap())
        if (card.leaving) onGone()
    }

    Box(
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = 22.dp, bottom = 18.dp).size(128.dp, 186.dp)
            .zIndex(-place)
            .graphicsLayer {
                translationX = 20.dp.toPx() * place
                translationY = -10.dp.toPx() * place + rise.value * (186.dp + 80.dp).toPx()
                rotationZ = -10f + 5f * place
                val scale = 1f - 0.04f * place
                scaleX = scale
                scaleY = scale
                // past the third it slips away behind the others
                alpha = (ShownCards - place).coerceIn(0f, 1f)
            }.clip(RoundedCornerShape(26.dp)).background(Color(0xFF1C1C1F))
                .border(1.5.dp, Color(0xFF36363C), RoundedCornerShape(26.dp)),
    ) {
        if (depth < ShownCards) {
            Column(Modifier.fillMaxSize().padding(12.dp)) {
                card.label?.let {
                    Text("Activo · $position/$count", style = OndaraTheme.type.caption, color = Color(0xFF9A9AA0))
                    Text(it, style = OndaraTheme.type.bodyStrong, color = Color.White)
                }
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Color(0xFF141416)).padding(10.dp)) {
                    if (depth == 0) LabVisualizer()
                }
            }
        }
    }
}
