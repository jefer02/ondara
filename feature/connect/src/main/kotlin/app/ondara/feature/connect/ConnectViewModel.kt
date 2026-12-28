package app.ondara.feature.connect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.connect.PhoneConnect
import app.ondara.connect.PhoneConnectState
import app.ondara.connect.RemoteTv
import app.ondara.connect.TvDevice
import app.ondara.connect.TvNowPlaying
import app.ondara.core.domain.PlayerController
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Fila del selector: un televisor encontrado (marcado si ya está emparejado o conectado). */
data class TvRow(val device: TvDevice, val connected: Boolean, val connecting: Boolean)

@HiltViewModel
class ConnectViewModel @Inject constructor(
    private val connect: PhoneConnect,
    player: PlayerController,
) : ViewModel() {
    val state: StateFlow<PhoneConnectState> = connect.state
    val remote: StateFlow<RemoteTv?> = connect.remote
    val searching: StateFlow<Boolean> = connect.searching
    val notices: SharedFlow<String> = connect.notices

    /** Lo que suena en el televisor mientras la música va allí (`null`: suena en el teléfono). */
    val nowPlaying: StateFlow<TvNowPlaying?> = connect.nowPlaying

    /** El teléfono tiene algo que pasar al televisor. */
    val phoneHasQueue: StateFlow<Boolean> = player.state.map { it.current != null }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), false)

    val tvs: StateFlow<List<TvRow>> = combine(connect.found, connect.pairedDevices, connect.state) { found, paired, state ->
        val connected = (state as? PhoneConnectState.Connected)?.tv
        val rows = found.map { tv ->
            val device = TvDevice(tv.id, tv.name, tv.host, tv.port, paired.any { it.id == tv.id })
            TvRow(device, connected = connected?.id == tv.id, connecting = (state as? PhoneConnectState.Connecting)?.tv?.id == tv.id)
        }
        // El televisor conectado sale siempre, aunque la búsqueda nueva aún no lo haya vuelto a ver.
        if (connected != null && rows.none { it.connected }) listOf(TvRow(connected, connected = true, connecting = false)) + rows else rows
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    fun startDiscovery() = connect.startDiscovery()
    fun stopDiscovery() = connect.stopDiscovery()

    /** Elegir un televisor: si ya está conectado no hace nada; si no, conecta (y empareja si hace falta). */
    fun choose(row: TvRow) {
        if (row.connected) return
        connect.connect(row.device)
    }

    fun repair(tv: TvDevice) = connect.connect(tv.copy(paired = false), forcePairing = true)
    fun submitCode(code: String) = connect.submitCode(code)
    fun cancel() = connect.cancel()
    fun disconnect() = connect.disconnect()
    fun dismissFailure() = connect.dismissFailure()
    fun forget(tv: TvDevice) = connect.forget(tv.id)

    fun play() = connect.play()
    fun pause() = connect.pause()
    fun next() = connect.next()
    fun previous() = connect.previous()
    fun seek(positionMs: Long) = connect.seek(positionMs)
    fun skipTo(index: Int) = connect.skipTo(index)
    fun volume(level: Int) = connect.volume(level)
    fun searchOnTv(text: String) = connect.searchOnTv(text)
    fun transferQueue() = connect.transferQueue()

    override fun onCleared() = connect.stopDiscovery()

    private companion object {
        const val STOP_MS = 5_000L
    }
}
