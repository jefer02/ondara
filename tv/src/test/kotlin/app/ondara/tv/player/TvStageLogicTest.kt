package app.ondara.tv.player

import app.ondara.core.domain.VideoModeState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TvStageLogicTest {
    @Test fun conLaPantallaVisibleSePideElVideoSiLaCancionPuedeTenerlo() {
        assertEquals(VideoAction.TOGGLE, videoAction(want = true, VideoModeState.Off, available = true, songId = "a"))
        assertEquals(VideoAction.NONE, videoAction(want = true, VideoModeState.Off, available = false, songId = "a"))
    }

    @Test fun mientrasCargaNoSeTocaYAlSalirSeApagaEnCuantoTermina() {
        assertEquals(VideoAction.NONE, videoAction(want = false, VideoModeState.Loading("a"), available = true, songId = "a"))
        assertEquals(VideoAction.TOGGLE, videoAction(want = false, VideoModeState.Playing("a"), available = true, songId = "a"))
        assertEquals(VideoAction.TOGGLE, videoAction(want = false, VideoModeState.Unavailable("a"), available = false, songId = "a"))
        assertEquals(VideoAction.NONE, videoAction(want = false, VideoModeState.Off, available = true, songId = "a"))
    }

    @Test fun unFalloSeReintentaUnaVezYLuegoSoloConLaSiguienteCancion() {
        val error = VideoModeState.Error("a", "403")
        assertEquals(VideoAction.TOGGLE, videoAction(want = true, error, available = true, songId = "a", retried = false))
        assertEquals(VideoAction.NONE, videoAction(want = true, error, available = true, songId = "a", retried = true))
        assertEquals(VideoAction.TOGGLE, videoAction(want = true, error, available = true, songId = "b", retried = true))
        assertEquals(VideoAction.NONE, videoAction(want = false, error, available = true, songId = "b"))
    }

    @Test fun sonandoOSinVideoConLaPantallaVisibleNoHayNadaQueHacer() {
        assertEquals(VideoAction.NONE, videoAction(want = true, VideoModeState.Playing("a"), available = true, songId = "a"))
        assertEquals(VideoAction.NONE, videoAction(want = true, VideoModeState.Unavailable("a"), available = false, songId = "a"))
    }

    @Test fun elVideoCubreLaPantallaSinDeformarse() {
        // 16:9 en 16:9: igual que la pantalla.
        assertEquals(960f to 540f, coverSize(960f, 540f, 1280, 720))
        // 4:3: se agranda hasta cubrir el ancho y sobra por arriba y por abajo.
        val (w, h) = coverSize(960f, 540f, 640, 480)
        assertEquals(960f, w, 0.01f)
        assertEquals(720f, h, 0.01f)
        // Vertical: cubre el ancho.
        assertEquals(960f, coverSize(960f, 540f, 1080, 1920).first, 0.01f)
        // Tamaño desconocido: el del contenedor.
        assertEquals(960f to 540f, coverSize(960f, 540f, 0, 0))
    }

    @Test fun laPildoraDelVideoSoloCuentaAlgoUtil() {
        assertEquals("VIDEO OFICIAL", videoBadge(TvStage(video = VideoModeState.Playing("a"))))
        assertEquals("BUSCANDO VIDEO", videoBadge(TvStage(video = VideoModeState.Loading("a"))))
        assertNull(videoBadge(TvStage(video = VideoModeState.Unavailable("a"))))
        assertNull(videoBadge(TvStage(video = VideoModeState.Playing("a"), videoEnabled = false)))
    }
}
