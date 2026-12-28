package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class TvPerformanceTest {
    private val mib = 1024L * 1024L

    /** Cifras de `totalMem` típicas: el sistema reporta menos que la memoria de catálogo. */
    private fun tv(reportedMib: Long, lowRam: Boolean = false) =
        TvHardware(reportedMib * mib, reportedMib * mib / 3, lowRam, cores = 4, sdk = 30, refreshHz = 60f)

    @ParameterizedTest(name = "{0} MiB reportados = {1} GB")
    @CsvSource(
        "760, 1", "1024, 1", "1180, 1.5", "1536, 1.5", "1490, 1.5", "1650, 2", "1900, 2", "2048, 2",
        "2600, 3", "2850, 3", "3700, 4", "5600, 6",
    )
    fun memoriaDeCatalogo(reportedMib: Long, expected: Float) {
        assertEquals(expected, nominalRamGb(reportedMib * mib))
    }

    /** Televisores de 1, 1,5, 2, 3 y 4 GB, con la prueba ya medida sin tirones. */
    @ParameterizedTest(name = "{0} MiB → {1}")
    @CsvSource(
        "900, MINIMAL", // 1 GB
        "1300, LIGHT", // 1,5 GB
        "1750, LIGHT", // 2 GB
        "2700, FULL", // 3 GB
        "3600, FULL", // 4 GB
    )
    fun clasificacionPorMemoria(reportedMib: Long, expected: PerformanceTier) {
        assertEquals(expected, tvCeiling(tv(reportedMib), probeSlowPercent = 2f))
    }

    @Test fun elTelefonoHabriaPuestoTodoEnMinimoOLigero() {
        // La misma TV de 2 GB con el perfil del teléfono caería en MINIMAL; con el de TV, LIGHT.
        val phone = HardwareProfile(1750 * mib, false, 4, 0, 60f, lowEnd = true)
        assertEquals(PerformanceTier.MINIMAL, initialTier(phone, null))
        assertEquals(PerformanceTier.LIGHT, tvInitialTier(tv(1750), null, 2f))
        // Y una de 4 GB con 4 núcleos: el teléfono la deja en ligero, la TV en alto.
        assertEquals(PerformanceTier.LIGHT, initialTier(phone.copy(ramBytes = 3600 * mib), null))
        assertEquals(PerformanceTier.FULL, tvInitialTier(tv(3600), null, 2f))
    }

    @Test fun lowRamYPruebaConTironesMandanAlNivelBajo() {
        assertEquals(PerformanceTier.MINIMAL, tvCeiling(tv(3600, lowRam = true), 0f))
        assertEquals(PerformanceTier.MINIMAL, tvCeiling(tv(3600), 35f))
        assertEquals(PerformanceTier.LIGHT, tvCeiling(tv(3600), 12f))
        assertEquals(PerformanceTier.FULL, tvCeiling(tv(3600), 8f))
    }

    @Test fun sinPruebaArrancaEnMedioAunqueSobreMemoria() {
        assertEquals(PerformanceTier.LIGHT, tvCeiling(tv(3600), -1f))
        assertEquals(PerformanceTier.MINIMAL, tvCeiling(tv(900), -1f))
    }

    @Test fun memoriaDesconocidaNoCastiga() {
        assertEquals(PerformanceTier.FULL, tvCeiling(tv(0), 1f))
    }

    @Test fun soloSubeUnEscalonEntreSesionesYNuncaSobreElTecho() {
        val stableLow = SessionPerformance(PerformanceTier.MINIMAL, 1f)
        assertEquals(PerformanceTier.LIGHT, tvInitialTier(tv(3600), stableLow, 2f))
        val jankyLow = SessionPerformance(PerformanceTier.MINIMAL, 9f)
        assertEquals(PerformanceTier.MINIMAL, tvInitialTier(tv(3600), jankyLow, 2f))
        // El techo de 2 GB es LIGHT: una sesión estable en LIGHT no sube a FULL.
        assertEquals(PerformanceTier.LIGHT, tvInitialTier(tv(1750), SessionPerformance(PerformanceTier.LIGHT, 0f), 2f))
    }

    private var now = 0L

    private fun policy(hardware: TvHardware, previous: SessionPerformance? = null, probe: Float = 2f) =
        GovernorPolicy(hardware.governorProfile(), previous, "AUTO", probe, tvTierStart(hardware)) { now }

    private fun badWindow(policy: GovernorPolicy, startSeconds: Int) {
        now = startSeconds * SECOND
        policy.interaction()
        repeat(100) { i ->
            now += 10_000_000L
            val slow = i < 50
            policy.frame((if (slow) 40 else 8) * 1_000_000L, slow, now)
        }
    }

    @Test fun enAutomaticoBajaPorTironesRepetidosYNoVuelveASubirEnLaSesion() {
        val p = policy(tv(3600))
        assertEquals(PerformanceTier.FULL, p.status.tier)
        badWindow(p, 5)
        badWindow(p, 10)
        now = 15 * SECOND
        p.interaction()
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
        assertEquals(PerformanceReason.JANK, p.status.reason)
        // Ventanas limpias después no lo suben: eso solo se prueba en la siguiente sesión.
        repeat(4) { k ->
            now = (15 + k * 5) * SECOND
            p.interaction()
            repeat(100) { now += 10_000_000L; p.frame(8_000_000L, false, now) }
        }
        now = 40 * SECOND
        p.interaction()
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
        // La sesión siguiente arranca donde terminó porque tuvo tirones.
        val session = p.session()!!
        assertTrue(session.jankPercent >= 5f)
        assertEquals(PerformanceTier.LIGHT, tvInitialTier(tv(3600), session, 2f))
    }

    @Test fun unaTvDe2GbReaccionaConUnaSolaVentanaGrave() {
        val p = policy(tv(1750))
        assertEquals(PerformanceTier.LIGHT, p.status.tier)
        badWindow(p, 5)
        now = 10 * SECOND
        p.interaction()
        assertEquals(PerformanceTier.MINIMAL, p.status.tier)
    }

    @Test fun losModosManualesSonFijos() {
        assertEquals(PerformanceTier.FULL, TvVisualMode.HIGH.fixedTier)
        assertEquals(PerformanceTier.LIGHT, TvVisualMode.MEDIUM.fixedTier)
        assertEquals(PerformanceTier.MINIMAL, TvVisualMode.LOW.fixedTier)
        assertEquals(null, TvVisualMode.AUTO.fixedTier)
        assertEquals(TvVisualMode.AUTO, TvVisualMode.from("raro"))
    }

    @Test fun efectosPorNivel() {
        val full = tvEffects(PerformanceTier.FULL)
        assertTrue(full.liveBlur && full.focusGlow && full.animatedBackground && full.backgroundClip && full.sharedTransition)
        val light = tvEffects(PerformanceTier.LIGHT)
        assertFalse(light.liveBlur || light.focusGlow || light.animatedBackground)
        assertTrue(light.artworkTint && light.backgroundClip)
        assertFalse(tvEffects(PerformanceTier.LIGHT, clipHardware = false).backgroundClip)
        val minimal = tvEffects(PerformanceTier.MINIMAL)
        assertFalse(minimal.artworkTint || minimal.backgroundClip)
        assertTrue(full.focusMs in 120..180 && minimal.focusMs in 120..180)
        assertTrue(full.screenMs in 250..350 && minimal.screenMs in 250..350)
    }

    @Test fun conVideoSeApaganTodosLosEfectos() {
        val e = tvEffects(PerformanceTier.FULL, videoPlaying = true)
        assertFalse(e.liveBlur || e.focusGlow || e.animatedBackground || e.backgroundClip || e.artworkTint || e.sharedTransition)
    }

    @Test fun reducirAnimacionesQuitaElMovimiento() {
        val e = tvEffects(PerformanceTier.FULL, reducedMotion = true)
        assertFalse(e.animatedBackground || e.sharedTransition || e.backgroundClip)
        assertEquals(0, e.focusMs)
        assertEquals(0, e.screenMs)
    }

    @Test fun techoDeVideoSegunDecodificadores() {
        val avc = HardwareDecoder(VideoCodec.H264, "c2.hw.avc", 1920, 1088, 60, 60)
        val vp9 = HardwareDecoder(VideoCodec.VP9, "c2.hw.vp9", 4096, 2176, 30, 60)
        val av1 = HardwareDecoder(VideoCodec.AV1, "c2.hw.av1", 1280, 720, 0, 30)
        val both = tvVideoCeiling(listOf(avc, vp9, av1))
        assertEquals(listOf(VideoCodec.VP9, VideoCodec.H264), both.codecs)
        assertEquals(1080, both.maxHeight)
        assertEquals(60, both.maxFps)
        val only720 = tvVideoCeiling(listOf(av1, avc.copy(maxHeight = 720, fps1080 = 0)))
        assertEquals(720, only720.maxHeight)
        assertEquals(listOf(VideoCodec.AV1, VideoCodec.H264), only720.codecs)
        assertFalse(tvVideoCeiling(emptyList()).canPlayVideo)
        assertFalse(tvVideoCeiling(listOf(HardwareDecoder(VideoCodec.HEVC, "hevc", 3840, 2160, 60, 60))).canPlayVideo)
    }

    @Test fun formatoDeMemoria() {
        assertEquals("2 GB", formatRamGb(2f))
        assertEquals("1,5 GB", formatRamGb(1.5f))
    }

    private companion object { const val SECOND = 1_000_000_000L }
}
