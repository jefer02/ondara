package app.ondara.core.designsystem

import app.ondara.core.designsystem.component.tabPosition
import kotlin.math.roundToInt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class PillDragTest {
    @Test
    fun indicadorContinuoYSeleccionAlSoltar() {
        assertEquals(0f, tabPosition(-50f, 100f, 4))
        assertEquals(0.75f, tabPosition(125f, 100f, 4))
        assertEquals(1, tabPosition(199f, 100f, 4).roundToInt())
        assertEquals(2, tabPosition(200f, 100f, 4).roundToInt())
        assertEquals(3f, tabPosition(500f, 100f, 4))
    }
}
