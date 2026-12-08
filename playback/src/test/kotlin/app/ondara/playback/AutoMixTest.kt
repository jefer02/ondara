package app.ondara.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
@OptIn(ExperimentalCoroutinesApi::class)
class AutoMixTest {
    @Test
    fun conservaLaPistaPrincipalSiFaltaParteDelFinalEnElBuffer() = runTest {
        val main = mockk<Player>(relaxed = true)
        val tail = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("saliente").build()
        every { main.playbackParameters } returns PlaybackParameters.DEFAULT
        every { main.currentPosition } answers { 20_000L + testScheduler.currentTime }
        every { tail.currentPosition } answers { main.currentPosition }
        every { tail.bufferedPosition } returns 28_000L
        every { tail.isPlaying } returns true
        every { tail.playWhenReady } returns true
        every { tail.playbackState } returns Player.STATE_READY
        every { tail.playerError } returns null

        runAutoMix(main, tail, item, 30_000L, 26_000L, 1f,
            sameTransition = { true }, allowMix = { true }, revision = { 0L },
            setIncomingGain = { assertEquals(1f, it, 0f) })

        verify(exactly = 0) { main.seekToNextMediaItem() }
        verify { tail.clearMediaItems() }
    }

    @Test
    fun mezclaInclusoSiElDecodificadorLlegaTardeYLaSiguienteTardaEnSonar() = runTest {
        val main = mockk<Player>(relaxed = true)
        val tail = mockk<Player>(relaxed = true)
        val item = MediaItem.Builder().setMediaId("primera").build()
        var handoff = -1L
        var start = 0L
        var playingSince = -1L
        var tailGain = 0f
        var simultaneousMs = 0L
        var tailCoveredLoading = false
        val duration = 30_000L
        fun clock() = testScheduler.currentTime
        fun tailPosition() = start + if (playingSince >= 0) clock() - playingSince else 0

        every { main.currentPosition } answers {
            if (handoff < 0) 17_000 + clock() else (clock() - handoff - 1_200).coerceAtLeast(0)
        }
        every { main.playWhenReady } returns true
        every { main.playbackSuppressionReason } returns Player.PLAYBACK_SUPPRESSION_REASON_NONE
        every { main.playbackParameters } returns PlaybackParameters.DEFAULT
        every { main.seekToNextMediaItem() } answers { handoff = clock() }
        every { tail.setMediaItem(item, any<Long>()) } answers { start = secondArg() }
        every { tail.seekTo(any<Long>()) } answers { start = firstArg() }
        every { tail.play() } answers { playingSince = clock() }
        every { tail.pause() } answers { playingSince = -1L }
        every { tail.playWhenReady } answers { playingSince >= 0 }
        every { tail.isPlaying } answers { playingSince >= 0 && tailPosition() < duration }
        every { tail.bufferedPosition } returns duration
        every { tail.currentPosition } answers { tailPosition() }
        every { tail.playerError } returns null
        every { tail.playbackState } answers { if (clock() < 4200) Player.STATE_BUFFERING else Player.STATE_READY }
        every { tail.volume = any() } answers { tailGain = firstArg() }

        var lastGain = -1f
        runAutoMix(main, tail, item, duration, 22_000, 1f,
            sameTransition = { handoff < 0 && main.currentPosition < duration }, allowMix = { true }, revision = { 0L },
            setIncomingGain = { gain ->
                lastGain = gain
                if (handoff >= 0 && main.currentPosition == 0L && gain == 0f && tailGain == 1f && tail.isPlaying) {
                    tailCoveredLoading = true
                }
                if (main.currentPosition > 0 && gain > .05f && tailGain > .05f && tail.isPlaying) simultaneousMs += 16
            })
        assertTrue("El auxiliar debe reproducir el final completo", tailPosition() >= duration)
        assertTrue(tailCoveredLoading)
        assertTrue("Ambas pistas deben sonar juntas durante varios segundos", simultaneousMs > 3000)
        assertEquals(1f, lastGain, 0f)
        verify(exactly = 1) { main.seekToNextMediaItem() }
        verify { tail.clearMediaItems() }
    }
}
