package app.ondara.playback.audio

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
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
 * [setDeviceVolume]/[increaseDeviceVolume] también con la pantalla apagada o la app en segundo plano, y la barra
 * del sistema muestra el volumen del DAC. Sin driver propio el reproductor es el local de siempre.
 */
@OptIn(UnstableApi::class)
internal class DacVolumePlayer(
    player: Player,
    private val volume: DacVolumeController,
    states: Flow<DacSessionVolume>,
    scope: CoroutineScope,
) : ForwardingPlayer(player) {
    private val listeners = CopyOnWriteArraySet<Player.Listener>()
    private val handler = Handler(player.applicationLooper)

    @Volatile
    private var current = DacSessionVolume(remote = false, step = 0, maxStep = 0, muted = false)

    init {
        states.distinctUntilChanged().onEach { next -> handler.post { publish(next) } }.launchIn(scope)
    }

    private fun publish(next: DacSessionVolume) {
        val previous = current
        if (next == previous) return
        current = next
        val modeChanged = previous.remote != next.remote || previous.maxStep != next.maxStep
        listeners.forEach { listener ->
            if (modeChanged) {
                listener.onDeviceInfoChanged(deviceInfo)
                listener.onAvailableCommandsChanged(availableCommands)
            }
            listener.onDeviceVolumeChanged(deviceVolume, isDeviceMuted)
        }
    }

    override fun addListener(listener: Player.Listener) {
        super.addListener(listener)
        listeners += listener
    }

    override fun removeListener(listener: Player.Listener) {
        super.removeListener(listener)
        listeners -= listener
    }

    override fun getDeviceInfo(): DeviceInfo {
        val state = current
        if (!state.remote) return super.getDeviceInfo()
        return DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).setMinVolume(0).setMaxVolume(state.maxStep).build()
    }

    override fun getAvailableCommands(): Player.Commands {
        val commands = super.getAvailableCommands()
        if (!current.remote) return commands
        return commands.buildUpon().apply { REMOTE_COMMANDS.forEach(::add) }.build()
    }

    override fun isCommandAvailable(command: Int): Boolean =
        (current.remote && command in REMOTE_COMMANDS) || super.isCommandAvailable(command)

    override fun getDeviceVolume(): Int = if (current.remote) current.step else super.getDeviceVolume()

    override fun isDeviceMuted(): Boolean = if (current.remote) current.muted else super.isDeviceMuted()

    override fun setDeviceVolume(volume: Int, flags: Int) {
        if (current.remote) this.volume.setStep(volume) else super.setDeviceVolume(volume, flags)
    }

    @Deprecated("Media3 recomienda la variante con flags")
    override fun setDeviceVolume(volume: Int) = setDeviceVolume(volume, 0)

    override fun increaseDeviceVolume(flags: Int) {
        if (current.remote) volume.adjust(1) else super.increaseDeviceVolume(flags)
    }

    @Deprecated("Media3 recomienda la variante con flags")
    override fun increaseDeviceVolume() = increaseDeviceVolume(0)

    override fun decreaseDeviceVolume(flags: Int) {
        if (current.remote) volume.adjust(-1) else super.decreaseDeviceVolume(flags)
    }

    @Deprecated("Media3 recomienda la variante con flags")
    override fun decreaseDeviceVolume() = decreaseDeviceVolume(0)

    override fun setDeviceMuted(muted: Boolean, flags: Int) {
        if (current.remote) volume.setMuted(muted) else super.setDeviceMuted(muted, flags)
    }

    @Deprecated("Media3 recomienda la variante con flags")
    override fun setDeviceMuted(muted: Boolean) = setDeviceMuted(muted, 0)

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
