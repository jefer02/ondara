package app.ondara.core.tvui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TvLogicTest {
    @Test fun lasPulsacionesSueltasNuncaSeFiltran() {
        val t = KeyRepeatThrottle(70)
        assertTrue(t.accept(22, 0, 0))
        assertTrue(t.accept(22, 0, 1))
        assertTrue(t.accept(21, 0, 2))
    }

    @Test fun mantenerUnaFlechaDejaPasarUnaRepeticionCada70Ms() {
        val t = KeyRepeatThrottle(70)
        assertTrue(t.accept(22, 0, 0))
        // Control a 25 repeticiones por segundo (cada 40 ms) durante 1 s.
        val accepted = (1..25).count { i -> t.accept(22, i, i * 40L) }
        assertEquals(12, accepted)
    }

    @Test fun cambiarDeFlechaPasaEnseguida() {
        val t = KeyRepeatThrottle(70)
        assertTrue(t.accept(22, 3, 0))
        assertFalse(t.accept(22, 4, 30))
        assertTrue(t.accept(20, 1, 40))
    }

    @Test fun elPivoteColocaElFocoEnLaFraccionPedida() {
        val spec = TvPivotSpec(parentFraction = 0.3f)
        // Elemento de 200 px en 1 000 px que empieza en 800: debe quedar a 300.
        assertEquals(500f, spec.calculateScrollDistance(800f, 200f, 1000f))
        // Ya en su sitio: no se mueve.
        assertEquals(0f, spec.calculateScrollDistance(300f, 200f, 1000f))
    }

    @Test fun enColumnasNoSeMueveSiYaSeVeEntero() {
        val spec = TvPivotSpec(parentFraction = 0.3f, onlyWhenHidden = true)
        assertEquals(0f, spec.calculateScrollDistance(500f, 400f, 1000f))
        assertEquals(800f, spec.calculateScrollDistance(1100f, 400f, 1000f))
    }

    @Test fun elPivoteHorizontalAlineaConElInicioDelContenido() {
        val spec = TvPivotSpec(parentFraction = 0f, leadingPx = 264f)
        assertEquals(736f, spec.calculateScrollDistance(1000f, 352f, 1920f))
        assertEquals(-264f, spec.calculateScrollDistance(0f, 352f, 1920f))
    }

    @Test fun losTiposDeTvRespetanLosMinimos() {
        assertTrue(TV_BODY_MIN_SP >= 18f)
        assertTrue(TV_SECONDARY_MIN_SP >= 14f)
    }

    @Test fun elLienzoDeTvMideSiempre960dpDeAncho() {
        assertEquals(2f, tvCanvasDensity(1920, 2f), 0.001f) // 1080p a 320 dpi: igual que el sistema
        assertEquals(1.3333f, tvCanvasDensity(1280, 1f), 0.001f) // 720p que declara 160 dpi (TX8)
        assertEquals(4f, tvCanvasDensity(3840, 2f), 0.001f) // 4K
        assertEquals(1.5f, tvCanvasDensity(0, 1.5f), 0.001f) // ancho desconocido: la del sistema
    }
}
