package app.ondara.playback

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.UserSettings
import app.ondara.playback.NetworkClass.FAST
import app.ondara.playback.NetworkClass.NORMAL
import app.ondara.playback.NetworkClass.OFFLINE
import app.ondara.playback.NetworkClass.SLOW
import app.ondara.playback.NetworkClass.UNSTABLE
import app.ondara.playback.NetworkClass.VERY_SLOW
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.SinglePeriodTimeline
import androidx.media3.exoplayer.source.TrackGroupArray
import java.lang.reflect.Modifier
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.Test

class PlaybackNetworkTest {
    private var time = 0L
    private val estimator = NetworkEstimator { time }
    private val state get() = estimator.state.value
    private fun profile(kind: NetworkClass, metered: Boolean = false, saver: Boolean = false) = NetworkProfile(kind, metered, saver)

    @Test
    fun `dos muestras malas bajan y una muestra buena aislada no eleva el perfil`() {
        repeat(3) { estimator.onBandwidthSample(10, 1024, 10_000) }
        assertEquals(NORMAL, state.kind)
        estimator.onBandwidthSample(2_000, 25_000, 100_000)
        assertEquals(NORMAL, state.kind)
        estimator.onBandwidthSample(2_000, 25_000, 100_000)
        assertEquals(VERY_SLOW, state.kind)
        estimator.sample(12_000_000, 40)
        assertEquals(VERY_SLOW, state.kind)
        repeat(2) { estimator.sample(12_000_000, 40) }
        assertEquals(FAST, state.kind)
        // El suavizado impide que una caída breve y aislada cambie el perfil.
        estimator.sample(90_000, 200)
        assertEquals(FAST, state.kind)
    }

    @Test
    fun `clasifica por primer byte y reinicia el historial al cambiar la red`() {
        repeat(2) { estimator.sample(5_000_000, 850) }
        assertEquals(SLOW, state.kind)
        estimator.connection(online = false, metered = true, saver = false, reset = true)
        estimator.sample(6_000_000, 20)
        assertEquals(OFFLINE, state.kind)
        estimator.connection(online = true, metered = true, saver = true, reset = true)
        assertEquals(profile(NORMAL, metered = true, saver = true), state)
        repeat(2) { estimator.sample(300_000, 100) }
        assertEquals(SLOW, state.kind)
    }

    @Test
    fun `los errores se olvidan con el reloj monotónico`() {
        estimator.failure()
        time += 31_000
        estimator.failure()
        assertEquals(NORMAL, state.kind)
        time += 5_000
        estimator.failure()
        assertEquals(UNSTABLE, state.kind)
        time += 29_999
        estimator.sample(900_000, 30)
        assertEquals(UNSTABLE, state.kind)
        time++
        estimator.sample(900_000, 30)
        assertEquals(NORMAL, state.kind)
    }

    @Test
    fun `Automático es optativo e independiente por red y protege servidor DAC y salida limpia`() {
        val slow = profile(VERY_SLOW)
        val mobile = profile(VERY_SLOW, metered = true)
        val defaults = UserSettings()
        assertFalse(defaults.automaticStreamQuality)
        assertFalse(defaults.automaticStreamQualityMobile)
        for (quality in AudioQuality.entries) {
            val fixed = defaults.copy(streamQuality = quality, streamQualityMobile = quality)
            assertEquals(quality, slow.quality(fixed, false))
            assertEquals(quality, mobile.quality(fixed, false))
        }
        val auto = defaults.copy(automaticStreamQuality = true, streamQuality = AudioQuality.ALTA)
        assertEquals(AudioQuality.LOW, slow.quality(auto, false))
        assertEquals(AudioQuality.NORMAL, mobile.quality(auto, false))
        assertEquals(AudioQuality.LOW, mobile.quality(auto.copy(automaticStreamQualityMobile = true), false))
        assertEquals(AudioQuality.NORMAL, profile(SLOW).quality(auto, false))
        assertEquals(AudioQuality.HIGH, profile(FAST).quality(auto, false))
        assertEquals(AudioQuality.ALTA, slow.quality(auto, true))
        assertEquals(AudioQuality.ALTA, slow.quality(auto.copy(usbDirect = true), false))
        assertEquals(AudioQuality.ALTA, slow.quality(auto.copy(usbBitPerfect = true), false))
        assertEquals(AudioQuality.LOSSLESS, slow.quality(auto.copy(streamQuality = AudioQuality.LOSSLESS), false, server = true))
        assertEquals(defaults.downloadQuality, auto.downloadQuality)
    }

    @Test
    fun `el búfer de recuperación crece en red lenta y acota la carga en memoria`() {
        for (kind in NetworkClass.entries) {
            val buffer = profile(kind).buffer
            assertTrue(buffer.startMs in 400..1_200)
            assertTrue(buffer.startMs < buffer.resumeMs && buffer.resumeMs < buffer.minimumMs)
            assertTrue(buffer.minimumMs <= buffer.maximumMs)
        }
        assertTrue(profile(FAST).buffer.startMs < profile(NORMAL).buffer.startMs)
        assertTrue(profile(UNSTABLE).buffer.resumeMs > profile(SLOW).buffer.resumeMs)
    }

    @Test
    fun `la precarga respeta el orden real de mezcla y las ampliaciones de Flow`() {
        val effective = mutableMapOf(3 to 1, 1 to 4)
        fun ids(policy: AudioPrefetch) = policy.indices(3, 0) { effective[it] ?: -1 }
        val full = profile(NORMAL).prefetch
        assertEquals(AudioPrefetch(2, true, 256 * 1024L), full)
        assertEquals(listOf(1, 4, 0), ids(full))
        effective[1] = 8
        assertEquals(listOf(1, 8, 0), ids(full))
        assertEquals(AudioPrefetch(1, false, 96 * 1024L), profile(NORMAL, metered = true).prefetch)
        assertEquals(AudioPrefetch(1, false, 48 * 1024L), profile(SLOW).prefetch)
        for (p in listOf(profile(VERY_SLOW), profile(UNSTABLE), profile(FAST, true, true))) {
            assertEquals(listOf(1), ids(p.prefetch))
            assertEquals(0L, p.prefetch.bytes)
        }
        assertTrue(ids(profile(OFFLINE).prefetch).isEmpty())
        assertEquals(listOf(1), full.indices(0, 1) { 1 - it })
    }

    @Test
    fun `backoff exponencial con jitter respeta segundos y fechas HTTP sin desbordar`() {
        val retry = NetworkRetry({ Instant.parse("2026-12-18T12:00:00Z").toEpochMilli() }) { it / 2 }
        assertEquals(listOf(625L, 1_250L, 2_500L, null), (1..4).map { retry.delayMs(it) })
        assertEquals(9_000L, retry.delayMs(1, " 9 "))
        assertEquals(12_000L, retry.delayMs(2, "Fri, 18 Dec 2026 12:00:12 GMT"))
        assertEquals(1_250L, retry.delayMs(2, "Fri, 18 Dec 2026 11:59:59 GMT"))
        assertEquals(625L, retry.delayMs(1, "ilegible"))
        assertNull(retry.delayMs(1, Long.MAX_VALUE.toString()))
        assertNull(retry.delayMs(4, "1"))
    }

    @Test
    fun `el control de carga delega el ciclo de vida del reproductor sin lanzar`() {
        val control = NetworkLoadControl(estimator.state)
        val player = PlayerId.UNSET
        val timeline = SinglePeriodTimeline(C.TIME_UNSET, true, false, false, null, MediaItem.EMPTY)
        val period = MediaSource.MediaPeriodId(timeline.getUidOfPeriod(0))
        val parameters = LoadControl.Parameters(player, timeline, period, 0, 0, 1f, true, false, C.TIME_UNSET, C.TIME_UNSET)
        assertDoesNotThrow {
            control.onPrepared(player)
            control.onTracksSelected(parameters, TrackGroupArray.EMPTY, emptyArray())
            control.getBackBufferDurationUs(player)
            control.retainBackBufferFromKeyframe(player)
            control.onStopped(player)
            control.onReleased(player)
        }
    }

    @Test
    fun `el control de carga implementa cada variante que implementa DefaultLoadControl`() {
        val missing = LoadControl::class.java.methods
            .filterNot { Modifier.isStatic(it.modifiers) }
            .filter { DefaultLoadControl::class.java.getMethod(it.name, *it.parameterTypes).declaringClass != LoadControl::class.java }
            .filter { NetworkLoadControl::class.java.getMethod(it.name, *it.parameterTypes).declaringClass == LoadControl::class.java }
            .map { "${it.name}(${it.parameterTypes.joinToString { type -> type.simpleName }})" }
        assertEquals(emptyList<String>(), missing)
    }
}
