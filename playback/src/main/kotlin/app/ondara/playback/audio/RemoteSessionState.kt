package app.ondara.playback.audio

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.RemoteSession
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Estado de la MediaSession mientras la música suena en un televisor (Ondara Connect, decisión 172): la notificación,
 * la pantalla de bloqueo, el reloj y el coche muestran la canción de la TV con «Sonando en …», sus botones siguen
 * llegando al controlador (que los manda a la TV) y, si la TV deja cambiar el volumen, la sesión es **remota** con el
 * volumen de la TV: las teclas del teléfono y la barra del sistema la mueven, también con la pantalla apagada.
 */
@OptIn(UnstableApi::class)
internal object RemoteSessionState {
    /** Mismas órdenes que la pantalla del teléfono durante la sesión (aleatorio y repetir no viajan). */
    private val TRANSPORT = listOf(
        Player.COMMAND_PLAY_PAUSE,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
        Player.COMMAND_GET_METADATA,
        Player.COMMAND_GET_TIMELINE,
        Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    )
    private val NEXT = listOf(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    private val VOLUME = listOf(
        Player.COMMAND_GET_DEVICE_VOLUME,
        Player.COMMAND_SET_DEVICE_VOLUME,
        Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
        Player.COMMAND_ADJUST_DEVICE_VOLUME,
        Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
    )

    fun build(base: SimpleBasePlayer.State, session: RemoteSession, positionMs: () -> Long): SimpleBasePlayer.State {
        val player = session.player
        val song = player?.current
        val commands = Player.Commands.Builder()
        // Ondara no tiene anuncios, pero la lista cambia por completo: que no quede ningún índice de la local.
        val state = base.buildUpon().setCurrentAd(C.INDEX_UNSET, C.INDEX_UNSET)
        if (song == null || player == null) {
            // Nada sonando en la TV: sesión vacía (Media3 exige reposo con la lista vacía).
            state.setPlaylist(emptyList()).setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                .setPlaybackState(Player.STATE_IDLE)
        } else {
            TRANSPORT.forEach(commands::add)
            if (player.canSkipNext) NEXT.forEach(commands::add)
            val metadata = MediaMetadata.Builder()
                .setTitle(song.title)
                .setArtist(listOf(song.artistLine, session.label).filter(String::isNotBlank).joinToString(" · "))
                .setSubtitle(session.label)
                .setArtworkUri(song.thumbnailUrl?.let(Uri::parse))
                .setIsPlayable(true)
                .build()
            val item = SimpleBasePlayer.MediaItemData.Builder("ondara-connect:${song.id}")
                .setMediaItem(MediaItem.Builder().setMediaId(song.id).setMediaMetadata(metadata).build())
                .setMediaMetadata(metadata)
                .setDurationUs(if (player.durationMs > 0) player.durationMs * US_PER_MS else C.TIME_UNSET)
                .setIsSeekable(player.durationMs > 0)
                .build()
            state.setPlaylist(listOf(item)).setCurrentMediaItemIndex(0)
                .setPlayWhenReady(player.isPlayingOrBuffering, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
                .setPlaybackState(if (player.isBuffering) Player.STATE_BUFFERING else Player.STATE_READY)
                .setIsLoading(false)
                .setContentPositionMs { positionMs() }
                .setContentBufferedPositionMs { positionMs() }
                .setTotalBufferedDurationMs(SimpleBasePlayer.PositionSupplier.ZERO)
                .setShuffleModeEnabled(false)
                .setRepeatMode(Player.REPEAT_MODE_OFF)
        }
        session.volume?.let { volume ->
            VOLUME.forEach(commands::add)
            state.setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(volume.max).build())
                .setDeviceVolume(volume.level)
                .setIsDeviceMuted(false)
        }
        return state.setAvailableCommands(commands.build()).build()
    }

    private const val US_PER_MS = 1_000L
}

/** El teléfono enlaza [RemotePlayback] (`:feature:connect`); la TV no, y la sesión queda la de siempre. */
@Module
@InstallIn(SingletonComponent::class)
internal interface RemotePlaybackBinding {
    @BindsOptionalOf
    fun remotePlayback(): RemotePlayback
}
