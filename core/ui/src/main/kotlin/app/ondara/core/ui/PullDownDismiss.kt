package app.ondara.core.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp

/** Cierra al soltar un arrastre hacia abajo que la lista ya no puede consumir en su inicio. */
@Composable
fun Modifier.dismissOnPullDown(onDismiss: (() -> Unit)?): Modifier {
    if (onDismiss == null) return this
    val dismiss by rememberUpdatedState(onDismiss)
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    val connection = remember(threshold) {
        object : NestedScrollConnection {
            private var pull = 0f

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    pull = (pull + available.y + minOf(consumed.y, 0f)).coerceAtLeast(0f)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val close = pull >= threshold
                pull = 0f
                if (close) dismiss()
                return if (close) Velocity(0f, available.y) else Velocity.Zero
            }
        }
    }
    return nestedScroll(connection)
}
