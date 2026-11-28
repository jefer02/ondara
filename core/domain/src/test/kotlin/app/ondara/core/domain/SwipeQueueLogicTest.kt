package app.ondara.core.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SwipeQueueLogicTest {
    private val width = 1000f

    @Test
    fun `el umbral es el 30 por ciento del ancho`() {
        assertFalse(SwipeQueueLogic.crossed(299f, width))
        assertTrue(SwipeQueueLogic.crossed(300f, width))
        assertTrue(SwipeQueueLogic.crossed(500f, width))
        assertFalse(SwipeQueueLogic.crossed(300f, 0f))
    }

    @Test
    fun `el umbral posicional coincide con el 30 por ciento sobre el recorrido maximo`() {
        assertEquals(SwipeQueueLogic.THRESHOLD, SwipeQueueLogic.POSITIONAL * SwipeQueueLogic.MAX_REVEAL, 1e-6f)
    }

    @Test
    fun `los arrastres verticales no disparan`() {
        assertFalse(SwipeQueueLogic.triggers(dx = 400f, dy = 600f, widthPx = width))
        assertFalse(SwipeQueueLogic.triggers(dx = 400f, dy = 250f, widthPx = width))
        assertFalse(SwipeQueueLogic.triggers(dx = 0f, dy = 900f, widthPx = width))
        assertTrue(SwipeQueueLogic.triggers(dx = 400f, dy = 40f, widthPx = width))
    }

    @Test
    fun `hacia la izquierda no dispara`() {
        assertFalse(SwipeQueueLogic.triggers(dx = -500f, dy = 0f, widthPx = width))
    }

    @Test
    fun `se inserta en actual mas uno`() {
        assertEquals(4, SwipeQueueLogic.insertIndex(3))
        assertEquals(0, SwipeQueueLogic.insertIndex(-1))
    }

    @Test
    fun `deshacer quita actual mas uno si es la misma cancion`() {
        val queue = listOf("a", "b", "nueva", "c")
        assertEquals(2, SwipeQueueLogic.undoIndex(queue, currentIndex = 1, songId = "nueva"))
    }

    @Test
    fun `deshacer no toca nada si la cola cambio`() {
        assertNull(SwipeQueueLogic.undoIndex(listOf("a", "nueva", "b"), currentIndex = 1, songId = "nueva"))
        assertNull(SwipeQueueLogic.undoIndex(listOf("a"), currentIndex = 0, songId = "nueva"))
    }

    @Test
    fun `en la cola se mueve detras de la actual`() {
        // cola a b [c] d e: deslizar "e" (4) → a b c e d
        assertEquals(3, SwipeQueueLogic.moveTarget(from = 4, currentIndex = 2))
        // deslizar "a" (0): al sacarla la actual pasa a 1, así que "a" queda en 2 → b c a d e
        assertEquals(2, SwipeQueueLogic.moveTarget(from = 0, currentIndex = 2))
        assertNull(SwipeQueueLogic.moveTarget(from = 2, currentIndex = 2))
        assertNull(SwipeQueueLogic.moveTarget(from = 3, currentIndex = 2))
    }

    @Test
    fun `mover y deshacer deja la cola como estaba`() {
        val original = listOf("a", "b", "c", "d", "e")
        for (from in original.indices) {
            val target = SwipeQueueLogic.moveTarget(from, currentIndex = 2) ?: continue
            val moved = original.toMutableList().apply { add(target, removeAt(from)) }
            assertEquals(original[from], moved[target])
            assertEquals(moved.indexOf("c") + 1, target)
            val restored = moved.toMutableList().apply { add(from, removeAt(target)) }
            assertEquals(original, restored)
        }
    }
}
