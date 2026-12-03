package app.ondara.playback.audio

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import app.ondara.core.domain.UsbAccessStatus
import app.ondara.core.domain.UsbDacAccessState
import app.ondara.core.domain.UsbPcmCapabilities
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.usbaudio.UacDescriptors
import app.ondara.core.usbaudio.UsbAudioDevice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Acceso USB host al dispositivo hasta que se desconecta. Android puede concederlo con
 * [UsbManager.requestPermission] o al aceptar abrir la app desde `USB_DEVICE_ATTACHED`. El aviso de
 * grabación aparece si el dispositivo también ofrece captura y la app carece de `RECORD_AUDIO`.
 *
 * El permiso permite leer descriptores sin reclamar la interfaz. El controlador propio usa la misma
 * selección autorizada y reclama la interfaz en [UsbDirectOutput] solo al reproducir.
 *
 * La selección y el estado se actualizan en el hilo principal. La lectura USB se hace en IO.
 */
internal class UsbDacAccess(private val context: Context, private val scope: CoroutineScope) {
    private val manager = context.getSystemService(UsbManager::class.java)
    private val decisions = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
    private val action = "${context.packageName}.USB_DAC_PERMISSION"
    private val mutableState = MutableStateFlow(UsbDacAccessState())
    val state = mutableState.asStateFlow()
    private val mutableDirectTarget = MutableStateFlow<UsbDirectTarget?>(null)
    val directTarget = mutableDirectTarget.asStateFlow()

    private var route: AudioOutputRoute? = null
    private var device: UsbDevice? = null
    private var pending: UsbDevice? = null
    private var readJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != action) return
            val requested = pending ?: return
            val result = IntentCompat.getParcelableExtra(intent, UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            if (result != requested) return
            pending = null
            if (!intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) &&
                manager?.deviceList?.get(requested.deviceName) == requested
            ) {
                decisions.edit().putBoolean(requested.decisionKey, true).apply()
            }
            refresh(route)
        }
    }

    init {
        if (manager != null) {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    fun stillAttached(): Boolean {
        val selected = device ?: return false
        return manager?.deviceList?.get(selected.deviceName) == selected
    }

    /** Da acceso a un DAC unívoco aunque Android no publique un AudioDeviceInfo para él. O(d × i × e). */
    fun hostDac(): AudioOutputRoute? {
        val selected = manager?.deviceList?.values?.filter(UsbDevice::hasAudioOutput)?.singleOrNull() ?: return null
        return AudioOutputRoute(-selected.deviceId, AudioRouteKind.USB_DAC, selected.productName ?: "DAC USB")
    }

    fun refresh(dac: AudioOutputRoute?) {
        val previousRoute = route
        route = dac
        val devices = if (dac != null || pending != null) manager?.deviceList.orEmpty() else emptyMap()
        pending?.let { if (it.deviceName !in devices) pending = null }
        val selected = dac?.let {
            device?.takeIf { known -> previousRoute?.id == it.id && devices[known.deviceName] == known }
                ?: findDevice(it, devices.values)
        }
        val status = usbPermissionStatus(
            available = selected != null,
            granted = selected != null && manager?.hasPermission(selected) == true,
            requesting = pending != null,
            denied = selected != null && decisions.getBoolean(selected.decisionKey, false),
        )
        val next = UsbDacAccessState(dac?.id, status)
        if (next == state.value.copy(capabilities = null) && selected == device) return
        mutableDirectTarget.value = null
        device = selected
        readJob?.cancel()
        mutableState.value = next
        if (selected != null && status == UsbAccessStatus.GRANTED) {
            readJob = scope.launch {
                val descriptors = withContext(Dispatchers.IO) { readDescriptors(selected) }
                mutableDirectTarget.value = UsbDirectTarget(selected, descriptors)
                mutableState.value = next.copy(capabilities = descriptors?.capabilities())
            }
        }
    }

    fun request(dac: AudioOutputRoute?, routeId: Int) {
        val previous = device
        refresh(dac)
        val selected = device ?: return
        val usb = manager ?: return
        if (state.value.routeId != routeId || state.value.status != UsbAccessStatus.CAN_REQUEST || selected != previous) return

        val flags = PendingIntent.FLAG_ONE_SHOT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        val callback = PendingIntent.getBroadcast(context, selected.deviceId, Intent(action).setPackage(context.packageName), flags)
        pending = selected
        refresh(dac)
        runCatching { usb.requestPermission(selected, callback) }.onFailure {
            callback.cancel()
            pending = null
            refresh(dac)
            Log.w(TAG, "No se pudo solicitar acceso al DAC USB", it)
        }
    }

    private fun findDevice(dac: AudioOutputRoute, devices: Collection<UsbDevice>): UsbDevice? {
        val outputs = devices.filter(UsbDevice::hasAudioOutput)
        val named = outputs.filter { it.productName?.trim().equals(dac.name.trim(), ignoreCase = true) }
        // AudioDeviceInfo no expone VID/PID ni la ruta usbfs. No se elige un dispositivo ambiguo.
        return if (named.isEmpty()) outputs.singleOrNull() else named.singleOrNull()
    }

    private fun readDescriptors(device: UsbDevice): UsbAudioDevice? = runCatching {
        val connection = manager?.openDevice(device) ?: return null
        try {
            val config = connection.activeConfiguration(device) ?: return null
            val raw = connection.rawDescriptors ?: return null
            UacDescriptors.parse(raw, config.id)
        } finally {
            connection.close()
        }
    }.onFailure { Log.w(TAG, "No se pudieron leer los descriptores del DAC USB", it) }.getOrNull()

    private fun UsbAudioDevice.capabilities(): UsbPcmCapabilities? {
        val pcm = alts.filter { it.pcm }
        val bits = pcm.maxOfOrNull { it.bitResolution } ?: return null
        return UsbPcmCapabilities(bits, pcm.mapNotNull { it.maxSampleRateHz }.maxOrNull())
    }

    private companion object {
        const val TAG = "OndaraUsb"
        const val PREFERENCES = "usb_access_decisions"
    }
}

internal fun usbPermissionStatus(available: Boolean, granted: Boolean, requesting: Boolean, denied: Boolean): UsbAccessStatus = when {
    !available -> UsbAccessStatus.UNAVAILABLE
    granted -> UsbAccessStatus.GRANTED
    denied -> UsbAccessStatus.DENIED
    requesting -> UsbAccessStatus.REQUESTING
    else -> UsbAccessStatus.CAN_REQUEST
}

private const val AUDIO_STREAMING_SUBCLASS = 2
private const val ISO_ENDPOINT_USAGE_MASK = 0x30
private const val ISO_ENDPOINT_FEEDBACK = 0x10

private fun UsbDevice.hasAudioOutput(): Boolean = (0 until interfaceCount).any { index ->
    val audio = getInterface(index)
    audio.interfaceClass == UsbConstants.USB_CLASS_AUDIO &&
        audio.interfaceSubclass == AUDIO_STREAMING_SUBCLASS &&
        (0 until audio.endpointCount).any { endpoint ->
            val pipe = audio.getEndpoint(endpoint)
            pipe.direction == UsbConstants.USB_DIR_OUT && pipe.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                (pipe.attributes and ISO_ENDPOINT_USAGE_MASK) != ISO_ENDPOINT_FEEDBACK
        }
}

/** El número de serie puede exigir permiso. VID/PID identifica el modelo también tras desconectarlo. */
private val UsbDevice.decisionKey: String get() = "$vendorId:$productId"
