package app.ondara.core.domain

import app.ondara.core.domain.VideoModeEffect.Load
import app.ondara.core.domain.VideoModeEffect.Notify
import app.ondara.core.domain.VideoModeEffect.Release
import app.ondara.core.domain.VideoModeEvent.Failed
import app.ondara.core.domain.VideoModeEvent.FirstFrame
import app.ondara.core.domain.VideoModeEvent.SongChanged
import app.ondara.core.domain.VideoModeEvent.Toggle
import app.ondara.core.domain.VideoModeState.Error
import app.ondara.core.domain.VideoModeState.Loading
import app.ondara.core.domain.VideoModeState.Off
import app.ondara.core.domain.VideoModeState.Playing
import app.ondara.core.domain.VideoModeState.Unavailable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VideoModeTest {
    private fun reduce(state: VideoModeState, event: VideoModeEvent) = VideoModeMachine.reduce(state, event)

    @Test
    fun `activar con video carga y el primer fotograma pasa a reproduciendo`() {
        val t1 = reduce(Off, Toggle("a", hasVideo = true))
        assertEquals(Loading("a"), t1.state)
        assertEquals(listOf(Load("a")), t1.effects)
        assertEquals(Playing("a"), reduce(t1.state, FirstFrame("a")).state)
    }

    @Test
    fun `sin video el selector no hace nada`() {
        assertEquals(VideoModeTransition(Off), reduce(Off, Toggle("a", hasVideo = false)))
        assertEquals(VideoModeTransition(Off), reduce(Off, Toggle(null, hasVideo = true)))
    }

    @Test
    fun `los toques repetidos mientras carga se ignoran`() {
        val loading = Loading("a")
        repeat(3) { assertEquals(VideoModeTransition(loading), reduce(loading, Toggle("a", true))) }
    }

    @Test
    fun `desactivar libera`() {
        assertEquals(VideoModeTransition(Off, listOf(Release)), reduce(Playing("a"), Toggle("a", true)))
        assertEquals(VideoModeTransition(Off, listOf(Release)), reduce(Unavailable("a"), Toggle("a", false)))
        assertEquals(VideoModeTransition(Off, listOf(Release)), reduce(Error("a", "x"), Toggle("a", true)))
    }

    @Test
    fun `cambiar de cancion sigue en modo video o vuelve al fondo sin aviso`() {
        val next = reduce(Playing("a"), SongChanged("b", hasVideo = true))
        assertEquals(Loading("b"), next.state)
        assertEquals(listOf(Release, Load("b")), next.effects)
        val none = reduce(Playing("b"), SongChanged("c", hasVideo = false))
        assertEquals(Unavailable("c"), none.state)
        assertEquals(listOf(Release), none.effects)
        assertEquals(none, reduce(Playing("c"), SongChanged("c", hasVideo = false)))
        // Sigue pedido: la siguiente con vídeo vuelve a cargar.
        assertEquals(Loading("d"), reduce(none.state, SongChanged("d", hasVideo = true)).state)
        // Apagado, cambiar de canción no hace nada.
        assertEquals(VideoModeTransition(Off), reduce(Off, SongChanged("x", true)))
    }

    @Test
    fun `fotogramas y errores de otra cancion se ignoran`() {
        assertEquals(Loading("b"), reduce(Loading("b"), FirstFrame("a")).state)
        assertEquals(Playing("b"), reduce(Playing("b"), Failed("a", "403")).state)
    }

    @Test
    fun `si el video falla vuelve al fondo normal`() {
        val failed = reduce(Playing("a"), Failed("a", "403"))
        assertEquals(Error("a", "403"), failed.state)
        assertTrue(Release in failed.effects)
        // Y la siguiente canción con vídeo lo vuelve a intentar.
        assertEquals(Loading("b"), reduce(failed.state, SongChanged("b", true)).state)
    }

    @Test
    fun `cinco saltos seguidos no dejan reproductores huerfanos ni el video de otra cancion`() {
        var state: VideoModeState = reduce(Off, Toggle("s0", true)).state
        var live = 1 // cargas vivas: cada Load suma una, cada Release cancela todas
        for (i in 1..5) {
            val t = reduce(state, SongChanged("s$i", true))
            t.effects.forEach { if (it == Release) live = 0 else if (it is Load) live++ }
            state = t.state
            // Llega tarde el primer fotograma de la canción anterior: se ignora.
            state = reduce(state, FirstFrame("s${i - 1}")).state
        }
        assertEquals(1, live)
        assertEquals(Loading("s5"), state)
        assertEquals(Playing("s5"), reduce(state, FirstFrame("s5")).state)
    }

    @Test
    fun `la deriva pequena se corrige con velocidad y la grande con seek adelantado`() {
        assertEquals(DriftCorrector.Action.Speed(1f), DriftCorrector.correct(10_000, 10_030))
        val behind = DriftCorrector.correct(10_000, 9_800) as DriftCorrector.Action.Speed
        assertTrue(behind.speed in 1.01f..1.06f, "detrás: ${behind.speed}")
        val ahead = DriftCorrector.correct(10_000, 10_250) as DriftCorrector.Action.Speed
        assertTrue(ahead.speed in 0.94f..0.99f, "delante: ${ahead.speed}")
        // Más desfase = corrección más fuerte.
        val far = DriftCorrector.correct(10_000, 9_710) as DriftCorrector.Action.Speed
        assertTrue(far.speed > behind.speed)
        assertEquals(DriftCorrector.Action.Seek(10_400), DriftCorrector.correct(10_000, 9_000, leadMs = 400))
        assertEquals(DriftCorrector.Action.Seek(10_000), DriftCorrector.correct(10_000, 13_000))
    }

    @Test
    fun `el adelanto aprende el retraso de los seeks`() {
        // El vídeo quedó listo 500 ms por detrás: el próximo seek apunta más adelante.
        assertEquals(750L, DriftCorrector.updateLead(400, residualMs = -500))
        // Quedó 200 ms por delante: se reduce.
        assertEquals(260L, DriftCorrector.updateLead(400, residualMs = 200))
        assertEquals(0L, DriftCorrector.updateLead(100, residualMs = 5_000))
        assertEquals(DriftCorrector.MAX_LEAD_MS, DriftCorrector.updateLead(2_000, residualMs = -9_000))
    }
}
