package app.ondara.feature.player

import app.ondara.core.ui.Nav
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PlayerTutorialTest {
    @Test
    fun `tres paginas con las tareas de cada una`() {
        assertEquals(listOf(TutorialTask.HOLD_COVER), tutorialTasks(0))
        assertEquals(listOf(TutorialTask.SWIPE_COVER, TutorialTask.OPEN_LYRICS, TutorialTask.CLOSE_LYRICS), tutorialTasks(1))
        assertEquals(listOf(TutorialTask.TAP_CHEVRON, TutorialTask.TAP_CODEC), tutorialTasks(2))
    }

    @Test
    fun `cada gesto real completa su tarea`() {
        assertEquals(TutorialTask.HOLD_COVER, tutorialSignal(nav = Nav.PlayerSettings))
        assertEquals(TutorialTask.TAP_CODEC, tutorialSignal(nav = Nav.SignalPath))
        assertEquals(TutorialTask.SWIPE_COVER, tutorialSignal(event = PlayerEvent.Next))
        assertEquals(TutorialTask.SWIPE_COVER, tutorialSignal(event = PlayerEvent.Previous))
        assertEquals(TutorialTask.OPEN_LYRICS, tutorialSignal(panel = "Letra"))
        assertEquals(TutorialTask.CLOSE_LYRICS, tutorialSignal(panel = "", previousPanel = "Letra"))
        assertEquals(TutorialTask.TAP_CHEVRON, tutorialSignal(panel = "Menú"))
        assertNull(tutorialSignal(panel = "", previousPanel = "Menú"))
        assertNull(tutorialSignal(event = PlayerEvent.TogglePlay))
    }

    @Test
    fun `solo cuenta la tarea que toca y en orden`() {
        // Cerrar la letra antes de abrirla no avanza.
        assertEquals(0, tutorialAdvance(1, 0, TutorialTask.CLOSE_LYRICS))
        assertEquals(1, tutorialAdvance(1, 0, TutorialTask.SWIPE_COVER))
        assertEquals(2, tutorialAdvance(1, 1, TutorialTask.OPEN_LYRICS))
        assertEquals(3, tutorialAdvance(1, 2, TutorialTask.CLOSE_LYRICS))
        // Con la página terminada ya no cambia.
        assertEquals(3, tutorialAdvance(1, 3, TutorialTask.SWIPE_COVER))
        assertEquals(1, tutorialAdvance(0, 0, TutorialTask.HOLD_COVER))
        assertEquals(0, tutorialAdvance(0, 0, null))
    }

    @Test
    fun `cada tarea tiene su nota y la pagina terminada la suya`() {
        tutorialTasks(0).plus(tutorialTasks(1)).plus(tutorialTasks(2)).forEach { assert(noteText(0, it).isNotBlank()) }
        assertEquals(3, (0 until TUTORIAL_PAGES).map { noteText(it, null) }.toSet().size)
    }
}
