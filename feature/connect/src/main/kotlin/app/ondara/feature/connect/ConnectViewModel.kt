package app.ondara.feature.connect

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.ondara.connect.ConnectAutoResume
import app.ondara.connect.FoundTv
import app.ondara.connect.PhoneConnect
import app.ondara.connect.PhoneConnectState
import app.ondara.connect.PairedDevice
import app.ondara.connect.TvDevice
import app.ondara.connect.TvNowPlaying
import app.ondara.core.domain.RemoteSession
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Fila del selector: un televisor encontrado (marcado si ya está emparejado o conectado). [detail] distingue dos
 * televisores con el mismo nombre por el final de su dirección en la red de casa.
 */
data class TvRow(val device: TvDevice, val connected: Boolean, val connecting: Boolean, val detail: String? = null)

@HiltViewModel
class ConnectViewModel @Inject constructor(
    private val connect: PhoneConnect,
    private val autoResume: ConnectAutoResume,
) : ViewModel() {
    val state: StateFlow<PhoneConnectState> = connect.state
    val searching: StateFlow<Boolean> = connect.searching
    val notices: SharedFlow<String> = connect.notices

    /** Lo que suena en el televisor mientras la música va allí (`null`: suena en el teléfono). */
    val nowPlaying: StateFlow<TvNowPlaying?> = connect.nowPlaying

    /** Lo mismo que ve el reproductor de siempre: nombre, «Reconectando…» y volumen de la TV. */
    val session: StateFlow<RemoteSession?> = connect.remoteSession

    val tvs: StateFlow<List<TvRow>> = combine(connect.found, connect.pairedDevices, connect.state, ::rowsOf)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_MS), emptyList())

    private var discovering = false

    fun startDiscovery() {
        if (discovering) return
        discovering = true
        connect.acquireDiscovery()
    }

    fun stopDiscovery() {
        if (!discovering) return
        discovering = false
        connect.releaseDiscovery()
    }

    /** App a la vista / en segundo plano: recuperar la última TV (decisión 178). */
    fun onVisible() = autoResume.onVisible()
    fun onHidden() = autoResume.onHidden()

    /** Elegir un televisor: si ya está conectado no hace nada; si no, conecta (y empareja si hace falta). */
    fun choose(row: TvRow) {
        if (row.connected) return
        connect.connect(row.device)
    }

    /** «Este teléfono»: la música vuelve aquí (decisión 173). */
    fun takeBack() = connect.takeBack()

    fun repair(tv: TvDevice) = connect.connect(tv.copy(paired = false), forcePairing = true)
    fun submitCode(code: String) = connect.submitCode(code)
    fun cancel() = connect.cancel()

    /** Suelta la TV sin pararla (como Spotify al desconectar un altavoz). */
    fun disconnect() = connect.disconnect()
    fun dismissFailure() = connect.dismissFailure()
    fun forget(tv: TvDevice) = connect.forget(tv.id)
    fun setVolume(level: Int) = connect.setTvVolume(level)
    fun searchOnTv(text: String) = connect.searchOnTv(text)
    fun transferQueue() = connect.transferQueue()

    override fun onCleared() = stopDiscovery()

    companion object {
        private const val STOP_MS = 5_000L

        /** Filas del selector (lógica pura): el conectado sale siempre aunque la búsqueda nueva aún no lo vea. */
        fun rowsOf(found: List<FoundTv>, paired: List<PairedDevice>, state: PhoneConnectState): List<TvRow> {
            val connected = (state as? PhoneConnectState.Connected)?.tv
                ?: (state as? PhoneConnectState.Connecting)?.takeIf { it.reconnecting }?.tv
            val connecting = (state as? PhoneConnectState.Connecting)?.takeUnless { it.reconnecting }?.tv
            val repeated = found.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
            val rows = found.map { tv ->
                val device = TvDevice(tv.id, tv.name, tv.host, tv.port, paired.any { it.id == tv.id })
                TvRow(
                    device,
                    connected = connected?.id == tv.id,
                    connecting = connecting?.id == tv.id,
                    detail = if (tv.name in repeated) hostSuffix(tv.host) else null,
                )
            }
            return if (connected != null && rows.none { it.connected }) listOf(TvRow(connected, connected = true, connecting = false)) + rows else rows
        }

        /** «IP …23» (IPv4) o el último grupo (IPv6): basta para distinguirlos sin enseñar la dirección entera. */
        fun hostSuffix(host: String): String = "IP …" + host.substringAfterLast(if (':' in host) ':' else '.').take(HOST_CHARS)

        private const val HOST_CHARS = 4
    }
}
