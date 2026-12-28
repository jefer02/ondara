package app.ondara.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.RemoteSession
import app.ondara.core.domain.RemoteVolume
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.playback.audio.DacSessionVolume
import app.ondara.playback.audio.DacVolumePlayer
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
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

/**
 * Notificación, pantalla de bloqueo y teclas de volumen con un televisor conectado (decisiones 172 y 174): la sesión
 * del sistema enseña la canción de la TV, sus botones llegan al controlador y el volumen es el de la TV.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = android.app.Application::class)
class RemoteSessionPlayerTest {
    private class FakeRemote(session: RemoteSession?) : RemotePlayback {
        override val session = MutableStateFlow(session)
        val volumes = mutableListOf<Int>()
        override fun positionMs() = 61_000L
        override fun skipTo(queueIndex: Int) = Unit
        override fun setVolume(level: Int) {
            volumes += level
        }
    }

    private val tvSong = Song(id = "abcdefghi01", title = "En la TV", artists = listOf(ArtistRef(null, "Artista")), durationSec = 180)
    private val tvPlayer = PlayerState(queue = listOf(tvSong), currentIndex = 0, isPlaying = true, durationMs = 180_000, canExtendQueue = true)

    @Test
    fun `con la TV la sesión enseña su canción, sus botones van al controlador y el volumen es el suyo`() {
        val remote = FakeRemote(RemoteSession("TV del dormitorio", player = tvPlayer, volume = RemoteVolume(12, 30)))
        val controller = mockk<PlayerControllerImpl>()
        every { controller.state } returns MutableStateFlow(PlayerState())
        every { controller.setPlaying(any()) } just runs
        every { controller.next() } just runs
        every { controller.seekTo(any<Long>()) } just runs
        withSession(remote, controller) { playback, session, looper ->
            assertEquals("En la TV", session.mediaMetadata.title)
            assertEquals("Artista · Sonando en TV del dormitorio", session.mediaMetadata.artist.toString())
            assertEquals(61_000L, session.currentPosition)
            assertTrue(session.playWhenReady)
            assertEquals(DeviceInfo.PLAYBACK_TYPE_REMOTE, session.deviceInfo.playbackType)
            assertEquals(30, session.deviceInfo.maxVolume)
            assertEquals(12, session.deviceVolume)
            assertFalse(session.isCommandAvailable(Player.COMMAND_SET_SHUFFLE_MODE))

            session.pause()
            session.seekToNext()
            session.seekTo(90_000)
            session.setDeviceVolume(20, 0)
            session.increaseDeviceVolume(0)
            looper.idle()
            verify { controller.setPlaying(false) }
            verify { controller.next() }
            verify { controller.seekTo(90_000L) }
            assertEquals(listOf(20, 13), remote.volumes)

            // Al terminar la sesión vuelve la del teléfono tal cual.
            remote.session.value = null
            looper.idle()
            assertEquals("Local", session.mediaMetadata.title)
            assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, playback.deviceInfo.playbackType)
        }
    }

    @Test
    fun `una TV con volumen fijo no vuelve remota la sesión`() {
        val remote = FakeRemote(RemoteSession("TV", player = tvPlayer, volume = null))
        val controller = mockk<PlayerControllerImpl>()
        every { controller.state } returns MutableStateFlow(PlayerState())
        withSession(remote, controller) { _, session, _ ->
            assertEquals("En la TV", session.mediaMetadata.title)
            assertEquals(DeviceInfo.PLAYBACK_TYPE_LOCAL, session.deviceInfo.playbackType)
            assertFalse(session.isCommandAvailable(Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS))
        }
    }

    @Test
    fun `con la TV sin nada sonando la sesión queda vacía`() {
        val remote = FakeRemote(RemoteSession("TV", player = PlayerState()))
        val controller = mockk<PlayerControllerImpl>()
        every { controller.state } returns MutableStateFlow(PlayerState())
        withSession(remote, controller) { _, session, _ ->
            assertEquals(0, session.mediaItemCount)
            assertEquals(Player.STATE_IDLE, session.playbackState)
        }
    }

    private fun withSession(
        remote: RemotePlayback,
        controller: PlayerControllerImpl,
        block: (DacVolumePlayer, MediaController, org.robolectric.shadows.ShadowLooper) -> Unit,
    ) {
        val scope = CoroutineScope(Dispatchers.Main.immediate)
        try {
            val context = RuntimeEnvironment.getApplication()
            val playback = DacVolumePlayer(
                context, LocalPlayer(), controller, mockk(), flowOf(DacSessionVolume(false, 0, 0, false)), scope, remote = remote,
            )
            val looper = shadowOf(Looper.getMainLooper())
            val session = MediaSession.Builder(context, playback).build()
            val connection = MediaController.Builder(context, session.token).buildAsync()
            try {
                looper.idle()
                block(playback, connection.get(1, TimeUnit.SECONDS), looper)
            } finally {
                MediaController.releaseFuture(connection)
                session.release()
            }
        } finally {
            scope.cancel()
        }
    }

    private class LocalPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        override fun getState(): State = State.Builder()
            .setAvailableCommands(Player.Commands.Builder().addAll(
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_PLAY_PAUSE,
            ).build())
            .setPlaylist(listOf(
                MediaItemData.Builder("Local").setMediaItem(
                    MediaItem.Builder().setMediaId("Local").setMediaMetadata(MediaMetadata.Builder().setTitle("Local").build()).build(),
                ).setMediaMetadata(MediaMetadata.Builder().setTitle("Local").build()).setDurationUs(60_000_000).build(),
            ))
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(Player.STATE_READY)
            .build()
    }
}
