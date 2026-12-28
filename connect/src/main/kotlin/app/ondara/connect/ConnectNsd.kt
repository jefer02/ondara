package app.ondara.connect

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import app.ondara.core.connect.protocol.Protocol
import app.ondara.core.connect.protocol.PublicIds
import app.ondara.core.connect.protocol.cleanDeviceName
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.Inet4Address
import java.net.InetAddress
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Televisor encontrado en la red. [id] viene del registro TXT y se comprueba otra vez en el saludo. */
data class FoundTv(val id: String, val name: String, val host: String, val port: Int, val version: Int)

/**
 * Descubrimiento con NSD (mDNS/DNS-SD del sistema). No hace falta `MulticastLock` ni permisos más allá de INTERNET:
 * el demonio mDNS del sistema escucha por la app. Con targetSdk 37 (Android 17) la red local pasa a exigir
 * `ACCESS_LOCAL_NETWORK` (ver docs/connect/PROTOCOLO.md §Permisos): hoy, con targetSdk 36, no se pide.
 *
 * TV: anuncia `_ondara._tcp` con TXT `v` (versión), `id` (aleatorio). El nombre del servicio es el del televisor.
 * Teléfono: busca, resuelve de uno en uno (antes de Android 14 NsdManager no admite resoluciones simultáneas).
 */
@Singleton
class ConnectNsd @Inject constructor(@ApplicationContext context: Context) {
    private val nsd: NsdManager? = context.getSystemService(NsdManager::class.java)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private val _found = MutableStateFlow<List<FoundTv>>(emptyList())
    private val _searching = MutableStateFlow(false)

    /** Televisores vistos en esta búsqueda (se vacía al empezar otra). */
    val found: StateFlow<List<FoundTv>> = _found.asStateFlow()
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    // ---- TV ----

    @Synchronized
    fun advertise(name: String, tvId: String, port: Int) {
        val manager = nsd ?: return
        if (registration != null) return
        val info = NsdServiceInfo().apply {
            serviceName = cleanDeviceName(name, "Ondara TV")
            serviceType = Protocol.SERVICE_TYPE
            setPort(port)
            setAttribute("v", Protocol.VERSION.toString())
            setAttribute("id", tvId)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, error: Int) = clearRegistration(this)
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, error: Int) = Unit
        }
        registration = listener
        runCatching { manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener) }.onFailure { registration = null }
    }

    @Synchronized
    fun stopAdvertising() {
        val listener = registration ?: return
        registration = null
        runCatching { nsd?.unregisterService(listener) }
    }

    @Synchronized
    private fun clearRegistration(listener: NsdManager.RegistrationListener) {
        if (registration === listener) registration = null
    }

    // ---- Teléfono ----

    @Synchronized
    fun startDiscovery() {
        val manager = nsd ?: return
        if (discovery != null) return
        _found.value = emptyList()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                _searching.value = true
            }
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = discoveryEnded(this)
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = discoveryEnded(this)
            override fun onDiscoveryStopped(serviceType: String) = discoveryEnded(this)
            override fun onServiceFound(info: NsdServiceInfo) = enqueue(info)
            override fun onServiceLost(info: NsdServiceInfo) = lost(info.serviceName)
        }
        discovery = listener
        runCatching { manager.discoverServices(Protocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { discoveryEnded(listener) }
    }

    @Synchronized
    fun stopDiscovery() {
        val listener = discovery ?: return
        discovery = null
        pending.clear()
        _searching.value = false
        runCatching { nsd?.stopServiceDiscovery(listener) }
    }

    @Synchronized
    private fun discoveryEnded(listener: NsdManager.DiscoveryListener) {
        if (discovery === listener) discovery = null
        _searching.value = false
    }

    @Synchronized
    private fun enqueue(info: NsdServiceInfo) {
        if (discovery == null || pending.size >= MAX_PENDING) return
        pending.addLast(info)
        resolveNext()
    }

    @Synchronized
    private fun lost(serviceName: String) {
        val name = cleanDeviceName(serviceName, "Televisor")
        _found.value = _found.value.filterNot { it.name == name }
    }

    @Suppress("DEPRECATION") // resolveService sigue funcionando en Android 14+ y es lo único que hay en 8–13.
    @Synchronized
    private fun resolveNext() {
        val manager = nsd ?: return
        if (resolving) return
        val next = pending.removeFirstOrNull() ?: return
        resolving = true
        val listener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = resolved(null)
            override fun onServiceResolved(info: NsdServiceInfo) = resolved(info)
        }
        runCatching { manager.resolveService(next, listener) }.onFailure { resolved(null) }
    }

    @Synchronized
    private fun resolved(info: NsdServiceInfo?) {
        resolving = false
        info?.let(::toFoundTv)?.let { tv -> _found.value = (_found.value.filterNot { it.id == tv.id } + tv).sortedBy { it.name.lowercase() } }
        if (discovery != null) resolveNext()
    }

    private fun toFoundTv(info: NsdServiceInfo): FoundTv? {
        val attributes = info.attributes ?: return null
        val id = attributes["id"]?.toString(Charsets.US_ASCII)?.takeIf(PublicIds::isDeviceId)
        val version = attributes["v"]?.toString(Charsets.US_ASCII)?.toIntOrNull()
        val host = address(info)
        if (id == null || version == null || host == null || info.port !in 1..MAX_PORT) return null
        return FoundTv(id, cleanDeviceName(info.serviceName.orEmpty(), "Televisor"), host, info.port, version)
    }

    @Suppress("DEPRECATION")
    private fun address(info: NsdServiceInfo): String? {
        val addresses: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) info.hostAddresses else listOfNotNull(info.host)
        // IPv4 primero: en casa es lo que siempre funciona; las IPv6 de enlace local necesitan la interfaz.
        return (addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull())?.hostAddress
    }

    private companion object {
        const val MAX_PENDING = 16
        const val MAX_PORT = 65_535
    }
}
