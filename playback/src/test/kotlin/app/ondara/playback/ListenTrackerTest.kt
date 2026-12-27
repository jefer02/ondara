package app.ondara.playback

import app.ondara.core.model.Song
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Test

/** B3: solo cuentan las escuchas reales (30 s sonando o media canción, lo que llegue antes). */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenTrackerTest {
    private val scope = TestScope()
    private val counted = mutableListOf<String>()
    private val tracker = ListenTracker(scope, now = { scope.testScheduler.currentTime }) { counted += it.id }
    private val song = Song("a", "Larga", durationSec = 240)

    private fun elapse(ms: Long) {
        scope.advanceTimeBy(ms)
        scope.runCurrent()
    }

    @Test fun `cuenta a los 30 s de sonar y solo una vez`() {
        tracker.start(song, 240_000, playing = true)
        elapse(29_999)
        assertEquals(emptyList<String>(), counted)
        elapse(1)
        assertEquals(listOf("a"), counted)
        elapse(120_000)
        assertEquals(listOf("a"), counted)
    }

    @Test fun `una canción corta cuenta a la mitad`() {
        tracker.start(Song("c", "Corta", durationSec = 40), 0, playing = true)
        elapse(19_999)
        assertEquals(emptyList<String>(), counted)
        elapse(1)
        assertEquals(listOf("c"), counted)
    }

    @Test fun `la duración real puede bajar el umbral`() {
        tracker.start(Song("x", "Sin duración"), 0, playing = true)
        elapse(5_000)
        tracker.durationKnown(16_000)
        elapse(3_000)
        assertEquals(listOf("x"), counted)
    }

    @Test fun `las pausas y la carga no cuentan`() {
        tracker.start(song, 240_000, playing = true)
        elapse(20_000)
        tracker.playing(false)
        elapse(600_000)
        assertEquals(emptyList<String>(), counted)
        tracker.playing(true)
        elapse(9_999)
        assertEquals(emptyList<String>(), counted)
        elapse(1)
        assertEquals(listOf("a"), counted)
    }

    @Test fun `buscar hacia delante no suma tiempo`() {
        // Saltar al minuto 3 no es escuchar 3 minutos: solo cuenta lo que suena después.
        tracker.start(song, 240_000, playing = true)
        elapse(2_000)
        tracker.playing(false) // el reproductor carga tras la búsqueda
        tracker.playing(true)
        elapse(27_999)
        assertEquals(emptyList<String>(), counted)
        elapse(1)
        assertEquals(listOf("a"), counted)
    }

    @Test fun `los saltos rápidos no cuentan`() {
        tracker.start(song, 240_000, playing = true)
        elapse(5_000)
        tracker.start(Song("b", "B", durationSec = 200), 200_000, playing = true)
        elapse(4_000)
        tracker.start(Song("d", "D", durationSec = 200), 200_000, playing = true)
        elapse(29_000)
        assertEquals(emptyList<String>(), counted)
        elapse(1_000)
        assertEquals(listOf("d"), counted)
    }

    @Test fun `repetir una canción o el fundido automático cuentan de nuevo`() {
        tracker.start(song, 240_000, playing = true)
        elapse(30_000)
        // Repetir una: Media3 avisa de una transición a la misma canción.
        tracker.start(song, 240_000, playing = true)
        elapse(30_000)
        // Fundido automático: la siguiente ya suena cuando el controlador la promociona.
        tracker.start(Song("e", "E", durationSec = 180), 180_000, playing = true)
        elapse(30_000)
        assertEquals(listOf("a", "a", "e"), counted)
    }

    @Test fun `una cola restaurada en pausa no cuenta hasta que suena`() {
        tracker.start(song, 0, playing = false)
        elapse(600_000)
        assertEquals(emptyList<String>(), counted)
        tracker.playing(true)
        elapse(30_000)
        assertEquals(listOf("a"), counted)
    }
}
