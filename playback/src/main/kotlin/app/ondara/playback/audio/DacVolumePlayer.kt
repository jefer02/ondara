package app.ondara.playback.audio

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.common.util.UnstableApi
import app.ondara.core.domain.RemotePlayback
import app.ondara.core.domain.RemoteSession
import app.ondara.playback.PlayerControllerImpl
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * Decisión pura del modo de volumen para la sesión: remoto solo si el driver propio tiene el DAC **y** su Feature
 * Unit ofrece volumen. O(1).
 */
internal data class DacSessionVolume(val remote: Boolean, val step: Int, val maxStep: Int, val muted: Boolean) {
    companion object {
        fun from(state: DacVolumeState, claimed: Boolean) = DacSessionVolume(
            remote = claimed && state.control != null,
            step = state.step,
            maxStep = state.maxStep,
            muted = state.muted,
        )
    }
}

/**
 * Teclas de volumen del teléfono y barra del sistema → volumen por hardware del DAC (sección 3.3).
 *
 * Mientras el driver propio tiene el DAC con volumen por hardware, el reproductor de la sesión se presenta como
 * **remoto** (`DeviceInfo.PLAYBACK_TYPE_REMOTE`, 0..pasos de la curva) con `COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS` y
 * `COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS`. Media3 1.11 (`MediaSessionLegacyStub.createVolumeProviderCompat`, revisado
 * en el bytecode) crea entonces un `VolumeProviderCompat` `VOLUME_CONTROL_ABSOLUTE`: las teclas llegan a
 * [handleSetDeviceVolume]/[handleIncreaseDeviceVolume] también con la pantalla apagada o la app en segundo plano, y la barra
 * del sistema muestra el volumen del DAC. Sin driver propio el reproductor es el local de siempre.
 */
@OptIn(UnstableApi::class)
internal class DacVolumePlayer(
    context: Context,
    player: Player,
    private val controller: PlayerControllerImpl,
    private val volume: DacVolumeController,
    states: Flow<DacSessionVolume>,
    scope: CoroutineScope,
    artworkUrl: (String) -> String? = { null },
    /** Ondara Connect: con un televisor conectado la sesión muestra y controla lo que suena allí (decisión 172). */
    private val remote: RemotePlayback = RemotePlayback.None,
) : ForwardingSimpleBasePlayer(player) {
    private var current = DacSessionVolume(remote = false, step = 0, maxStep = 0, muted = false)
    private var tv: RemoteSession? = null
    private var shuffle = false
    private var canExtendQueue = false
    private var underlyingTimeline: Timeline? = null
    private var orderedTimeline = Timeline.EMPTY
    private val artwork = SessionArtwork(context, artworkUrl) { invalidateState() }

    init {
        val transport = controller.state
        combine(states, transport) { dac, playback -> Triple(dac, playback.shuffle, playback.canExtendQueue) }
            .distinctUntilChanged().onEach { (dac, shuffled, endless) ->
                current = dac
                shuffle = shuffled
                canExtendQueue = endless
                invalidateState()
            }.launchIn(scope)
        remote.session.onEach { session ->
            tv = session
            invalidateState()
        }.launchIn(scope)
    }

    override fun getState(): State {
        val base = super.getState()
        tv?.let { session -> return RemoteSessionState.build(base, session, remote::positionMs) }
        val commands = base.availableCommands.buildUpon()
        val delegate = getPlayer()
        if (!base.timeline.isEmpty && (canExtendQueue || delegate.hasNextMediaItem())) {
            commands.addAll(Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        if (delegate.hasPreviousMediaItem() || base.availableCommands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
            // «Anterior» también vuelve al comienzo de la canción, como en la pantalla.
            commands.addAll(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        val state = base.buildUpon().setShuffleModeEnabled(shuffle).setMaxSeekToPreviousPositionMs(4_000)
        var timeline = base.timeline
        if (shuffle && !base.timeline.isEmpty) {
            // La cola ya fue barajada físicamente por el controlador.
            if (underlyingTimeline !== base.timeline) {
                underlyingTimeline = base.timeline
                orderedTimeline = linearTimeline(base.timeline)
            }
            timeline = orderedTimeline
        }
        // Portada en bytes para el reloj (ver SessionArtwork).
        val metadata = artwork.withArtwork(base.currentMetadata)
        if (timeline !== base.timeline || metadata !== base.currentMetadata) {
            state.setPlaylist(timeline, base.currentTracks, metadata)
        }
        if (current.remote) {
            REMOTE_COMMANDS.forEach { commands.add(it) }
            state.setDeviceInfo(
                DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(current.maxStep).build(),
            ).setDeviceVolume(current.step).setIsDeviceMuted(current.muted)
        }
        return state.setAvailableCommands(commands.build()).build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        controller.setPlaying(playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        if (tv == null && controller.state.value.shuffle != shuffleModeEnabled) controller.toggleShuffle()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        if (tv == null) controller.setRepeatMode(repeatMode)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> controller.next()
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> controller.previous()
            Player.COMMAND_SEEK_BACK -> controller.seekBy(-seekBackIncrement)
            Player.COMMAND_SEEK_FORWARD -> controller.seekBy(seekForwardIncrement)
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM -> controller.seekTo(positionMs)
            // Con la TV la sesión tiene una sola fila (la de la TV): buscar en ella, no en la cola del teléfono.
            else -> if (tv != null) controller.seekTo(positionMs) else if (mediaItemIndex != C.INDEX_UNSET) controller.seekTo(mediaItemIndex, positionMs)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetDeviceVolume(volume: Int, flags: Int): ListenableFuture<*> {
        tv?.volume?.let {
            remote.setVolume(volume)
            return Futures.immediateVoidFuture()
        }
        if (!current.remote) return super.handleSetDeviceVolume(volume, flags)
        this.volume.setStep(volume)
        return Futures.immediateVoidFuture()
    }

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        tv?.volume?.let {
            remote.setVolume(it.level + 1)
            return Futures.immediateVoidFuture()
        }
        if (!current.remote) return super.handleIncreaseDeviceVolume(flags)
        volume.adjust(1)
        return Futures.immediateVoidFuture()
    }

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> {
        tv?.volume?.let {
            remote.setVolume(it.level - 1)
            return Futures.immediateVoidFuture()
        }
        if (!current.remote) return super.handleDecreaseDeviceVolume(flags)
        volume.adjust(-1)
        return Futures.immediateVoidFuture()
    }

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> {
        // La TV no tiene silencio propio en el protocolo: silenciar baja su volumen a 0.
        tv?.volume?.let {
            if (muted) remote.setVolume(0)
            return Futures.immediateVoidFuture()
        }
        if (!current.remote) return super.handleSetDeviceMuted(muted, flags)
        volume.setMuted(muted)
        return Futures.immediateVoidFuture()
    }

    private companion object {
        val REMOTE_COMMANDS = intArrayOf(
            Player.COMMAND_GET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME,
            Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
            Player.COMMAND_ADJUST_DEVICE_VOLUME,
            Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
        )
    }
}

/**
 * [source] recorrida en su orden físico aunque la sesión anuncie el aleatorio: la cola ya está barajada.
 * Delega en [source] y no en una variable reasignable: apuntar a sí misma recursaba sin fin y cerraba la app.
 */
@OptIn(UnstableApi::class)
internal fun linearTimeline(source: Timeline): Timeline = object : ForwardingTimeline(source) {
    override fun getFirstWindowIndex(shuffleModeEnabled: Boolean) = source.getFirstWindowIndex(false)
    override fun getLastWindowIndex(shuffleModeEnabled: Boolean) = source.getLastWindowIndex(false)
    override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean) =
        source.getNextWindowIndex(windowIndex, repeatMode, false)
    override fun getPreviousWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean) =
        source.getPreviousWindowIndex(windowIndex, repeatMode, false)
}
