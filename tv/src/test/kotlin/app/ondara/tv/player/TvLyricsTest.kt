package app.ondara.tv.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TvLyricsTest {
    private val eps = 1e-4f

    @Test fun laLineaActivaBrillaYLaSiguienteSeAnticipa() {
        assertEquals(1f, lyricLineAlpha(index = 5, active = 5), eps)
        assertEquals(0.55f, lyricLineAlpha(index = 6, active = 5), eps)
        assertEquals(0.42f, lyricLineAlpha(index = 7, active = 5), eps)
    }

    @Test fun lasProximasSeApaganConLaDistanciaHastaElSuelo() {
        val upcoming = (7..30).map { lyricLineAlpha(it, active = 5) }
        upcoming.zipWithNext().forEach { (near, far) -> assertTrue(far <= near) }
        assertEquals(0.18f, upcoming.last(), eps)
        assertTrue(upcoming.all { it >= 0.18f - eps })
    }

    @Test fun lasPasadasEmpiezanEn024YBajanHasta012() {
        assertEquals(0.24f, lyricLineAlpha(index = 4, active = 5), eps)
        val past = (4 downTo 0).map { lyricLineAlpha(it, active = 5) }
        past.zipWithNext().forEach { (near, far) -> assertTrue(far <= near) }
        assertEquals(0.12f, lyricLineAlpha(index = 0, active = 40), eps)
        assertTrue(past.all { it >= 0.12f - eps })
    }

    @Test fun lasPasadasQuedanPorDebajoDeLasProximas() {
        assertTrue(lyricLineAlpha(index = 4, active = 5) < lyricLineAlpha(index = 7, active = 5))
    }

    @Test fun antesDeLaPrimeraLineaLaPrimeraSeVeComoSiguiente() {
        assertEquals(0.55f, lyricLineAlpha(index = 0, active = -1), eps)
        assertEquals(0.42f, lyricLineAlpha(index = 1, active = -1), eps)
    }

    @Test fun laFraccionSinSincronizarSigueLaPosicion() {
        assertEquals(0f, unsyncedScrollFraction(0, 200_000), eps)
        assertEquals(0.5f, unsyncedScrollFraction(100_000, 200_000), eps)
        assertEquals(1f, unsyncedScrollFraction(200_000, 200_000), eps)
    }

    @Test fun laFraccionSeLimitaA0y1() {
        assertEquals(1f, unsyncedScrollFraction(250_000, 200_000), eps)
        assertEquals(0f, unsyncedScrollFraction(-5_000, 200_000), eps)
    }

    @Test fun sinDuracionConocidaNoSeDesplaza() {
        assertEquals(0f, unsyncedScrollFraction(30_000, 0), eps)
        assertEquals(0f, unsyncedScrollFraction(30_000, -1), eps)
    }
}
