package app.ondara.playback

import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.ViewConfiguration
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.legacy.PlaybackStateCompat
import app.ondara.core.model.PlayerState
import app.ondara.playback.audio.DacSessionVolume
import app.ondara.playback.audio.DacVolumePlayer
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
class SessionTransportTest {
    @Test
    fun `los saltos remotos manejan el límite de la radio y la pista publicada cambia`() {
        val engine = FakePlayer()
        val state = MutableStateFlow(PlayerState(canExtendQueue = true))
        val controller = mockk<PlayerControllerImpl>()
        every { controller.state } returns state
        every { controller.next() } answers { engine.update(listOf("Uno", "Dos"), 1) }
        every { controller.previous() } answers { engine.update(listOf("Uno", "Dos"), 0) }
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        try {
            val context = RuntimeEnvironment.getApplication()
            val playback = DacVolumePlayer(context, engine, controller, mockk(), flowOf(DacSessionVolume(false, 0, 0, false)), scope)
            val looper = shadowOf(Looper.getMainLooper())
            val session = MediaSession.Builder(context, playback).build()
            val connection = MediaController.Builder(context, session.token).buildAsync()
            try {
                looper.idle()
                val remote = connection.get(1, TimeUnit.SECONDS)
                assertFalse(remote.hasNextMediaItem())
                assertTrue(remote.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
                assertTrue(remote.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
                assertTrue(remote.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
                val actions = legacyActions(session)
                assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_NEXT != 0L)
                assertTrue(actions and PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS != 0L)
                remote.seekToNext()
                looper.idle()
                assertEquals("Dos", remote.mediaMetadata.title)
                remote.seekToPreviousMediaItem()
                looper.idle()
                assertEquals("Uno", remote.mediaMetadata.title)

                // El cambio automático publica la nueva pista en el mismo reproductor de sesión.
                engine.update(listOf("Uno", "Dos"), 1)
                looper.idle()
                assertEquals("Dos", remote.mediaMetadata.title)
            } finally {
                MediaController.releaseFuture(connection)
                session.release()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `con el aleatorio la sesión publica la cola barajada en su orden sin recursión`() {
        val engine = FakePlayer()
        engine.update(listOf("Uno", "Dos", "Tres"), 0)
        val controller = mockk<PlayerControllerImpl>()
        every { controller.state } returns MutableStateFlow(PlayerState(shuffle = true))
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        try {
            val context = RuntimeEnvironment.getApplication()
            val playback = DacVolumePlayer(context, engine, controller, mockk(), flowOf(DacSessionVolume(false, 0, 0, false)), scope)
            val looper = shadowOf(Looper.getMainLooper())
            val session = MediaSession.Builder(context, playback).build()
            val connection = MediaController.Builder(context, session.token).buildAsync()
            try {
                looper.idle()
                val remote = connection.get(1, TimeUnit.SECONDS)
                assertTrue(playback.shuffleModeEnabled)
                val timeline = playback.currentTimeline
                assertEquals(0, timeline.getFirstWindowIndex(true))
                assertEquals(2, timeline.getLastWindowIndex(true))
                assertEquals(1, timeline.getNextWindowIndex(0, Player.REPEAT_MODE_OFF, true))
                assertEquals(0, timeline.getPreviousWindowIndex(1, Player.REPEAT_MODE_OFF, true))
                assertTrue(remote.hasNextMediaItem())
            } finally {
                MediaController.releaseFuture(connection)
                session.release()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `al renovar 403 o 410 prepara la misma pista en la posición vigente y respeta la pausa`() {
        for (status in listOf(403, 410)) {
            val failure = PlaybackException(
                "HTTP $status", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            )
            val player = mockk<Player>()
            every { player.playerError } returns failure
            every { player.currentMediaItem } returns MediaItem.Builder().setMediaId("vídeo").build()
            every { player.currentPosition } returns 54_321L
            every { player.playWhenReady } returns false
            every { player.prepare() } returns Unit
            PlaybackErrors.resumeAfterRefresh(player, failure, "vídeo")
            PlaybackErrors.resumeAfterRefresh(player, failure, "otra canción")
            verify(exactly = 1) { player.prepare() }
            verify(exactly = 0) { player.seekTo(any<Long>()) }
            verify(exactly = 0) { player.playWhenReady = any() }
            assertEquals(54_321L, player.currentPosition)
            assertFalse(player.playWhenReady)
        }
    }

    @Test
    fun `el auricular agrupa pulsaciones y maneja los botones dedicados de salto`() {
        val actions = mutableListOf<String>()
        val keys = HeadsetMediaButtons(
            { actions += "toggle" }, { actions += "next" }, { actions += "previous" },
            { actions += "play" }, { actions += "pause" },
        )
        val tap = Intent(Intent.ACTION_MEDIA_BUTTON)
            .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK))
        val looper = shadowOf(Looper.getMainLooper())
        for (count in 1..3) {
            repeat(count) { assertTrue(keys.handle(tap)) }
            looper.idleFor(ViewConfiguration.getDoubleTapTimeout().toLong(), TimeUnit.MILLISECONDS)
        }
        assertEquals(listOf("toggle", "next", "previous"), actions)
        for (key in listOf(KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS,
            KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD, KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD,
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE,
        )) {
            assertTrue(keys.handle(Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, key),
            )))
            assertTrue(keys.handle(Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(
                Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_UP, key),
            )))
        }
        assertEquals(listOf("toggle", "next", "previous", "next", "previous", "next", "previous", "play", "pause"), actions)
    }

    /** El controlador Android de Robolectric no lee el estado del token real. Leer la conversión de Media3. */
    private fun legacyActions(session: MediaSession): Long {
        val implementation = MediaSession::class.java.getDeclaredMethod("getImpl")
            .apply { isAccessible = true }.invoke(session)
        val legacy = implementation.javaClass.getDeclaredField("sessionLegacyStub")
            .apply { isAccessible = true }.get(implementation)
        val player = implementation.javaClass.getMethod("getPlayerWrapper")
            .apply { isAccessible = true }.invoke(implementation)
        val state = legacy.javaClass.getDeclaredMethod("createPlaybackStateCompat", player.javaClass)
            .apply { isAccessible = true }.invoke(legacy, player) as PlaybackStateCompat
        return state.actions
    }

    private class FakePlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var items = listOf("Uno")
        private var index = 0

        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAll(
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_PLAY_PAUSE,
            ).build())
            .setPlaylist(items.map { title ->
                val metadata = MediaMetadata.Builder().setTitle(title).build()
                MediaItemData.Builder(title).setMediaItem(MediaItem.Builder().setMediaId(title).setMediaMetadata(metadata).build())
                    .setMediaMetadata(metadata).setDurationUs(60_000_000).setIsSeekable(true).build()
            })
            .setCurrentMediaItemIndex(index)
            .setPlaybackState(Player.STATE_READY)
            .build()

        fun update(items: List<String>, index: Int) {
            this.items = items
            this.index = index
            invalidateState()
        }
    }
}
