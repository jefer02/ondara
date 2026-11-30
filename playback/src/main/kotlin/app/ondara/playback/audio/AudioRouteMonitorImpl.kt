package app.ondara.playback.audio

import android.content.Context
import android.hardware.usb.UsbManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.RequiresApi
import app.ondara.core.data.SettingsCache
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.model.AudioOutputRoute
import app.ondara.core.model.AudioRouteKind
import app.ondara.core.model.BitPerfectState
import app.ondara.playback.audio.UsbAudioLogic.MixerOption
import app.ondara.playback.audio.UsbAudioLogic.PcmFormat
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.CopyOnWriteArrayList
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Salidas de audio, DAC USB y ruta bit a bit oficial de Android 14 (v6 `usb-dac`). Confinado al hilo principal.
 *
 * Es el **único** `AudioDeviceCallback` de la app: los perfiles de EQ por salida se suscriben con [addListener].
 *
 * Bit a bit: cuando Media3 abre un `AudioTrack` ([onTrackFormat] con su formato real), se busca en
 * `getSupportedMixerAttributes(dac)` un mezclador `MIXER_BEHAVIOR_BIT_PERFECT` con **ese** formato. Si existe y no
 * es el que ya está pedido, se pide con `setPreferredMixerAttributes` y se recrea el `AudioTrack` ([onMixerChanged]):
 * el sistema solo aplica el mezclador a pistas nuevas (≈100 ms de silencio al cambiar de formato, p. ej. 44,1 → 96
 * kHz). El estado solo pasa a `BIT_PERFECT` cuando `OnPreferredMixerAttributesChangedListener` lo confirma.
 */
@Singleton
class AudioRouteMonitorImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SettingsCache,
) : AudioRouteMonitor {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    override val route = MutableStateFlow<AudioOutputRoute?>(null)
    override val usbDac = MutableStateFlow<AudioOutputRoute?>(null)
    override val bitPerfect = MutableStateFlow(BitPerfectState.UNVERIFIABLE)
    override val bitPerfectNote = MutableStateFlow<String?>(null)
    override val outputSampleRateHz = MutableStateFlow<Int?>(null)
    override val bitPerfectSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    private val dacAccess = UsbDacAccess(context, scope)
    override val usbAccess = dacAccess.state

    override fun refreshUsbAccess() = dacAccess.refresh(usbDac.value)

    override fun requestUsbAccess(routeId: Int) = dacAccess.request(usbDac.value, routeId)

    private var usbDevice: AudioDeviceInfo? = null
    private var track: PcmFormat? = null
    private var requested: MixerOption? = null
    private var confirmed: MixerOption? = null

    /** Lo fija `PlayerControllerImpl`: recrea el `AudioTrack` para que use el mezclador pedido. */
    var onMixerChanged: (() -> Unit)? = null

    /**
     * La cadena debe ser limpia (sin EQ, normalización, velocidad, crossfade, espacialidad ni saltar silencios):
     * interruptor encendido, Android 14+ y DAC USB conectado. Se pide aunque aún no haya confirmación.
     */
    val bitPerfectRequested: Boolean get() = bitPerfectSupported && settings.value.usbBitPerfect && usbDevice != null

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refresh(announce = true)
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refresh(announce = false)
    }

    init {
        // registerAudioDeviceCallback llama enseguida a onAudioDevicesAdded con los dispositivos actuales.
        refresh(announce = false)
        audio?.registerAudioDeviceCallback(callback, handler)
        if (bitPerfectSupported) registerMixerListener()
        scope.launch {
            settings.state.map { it.usbBitPerfect }.distinctUntilChanged().collect { reconcileMixer() }
        }
    }

    /** Suscribe [listener] a los cambios de salida (se llama en el hilo principal). */
    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    /** Media3 abrió un `AudioTrack` con este formato (codificación, frecuencia y máscara de canales). */
    fun onTrackFormat(encoding: Int, sampleRateHz: Int, channelMask: Int) {
        val next = PcmFormat(encoding, sampleRateHz, channelMask)
        if (next == track) return
        track = next
        reconcileMixer()
    }

    /** Al liberar el reproductor: el mezclador preferido no debe sobrevivir a la reproducción. */
    fun release() {
        clearMixer()
        publish()
    }

    private fun refresh(announce: Boolean) {
        val manager = audio ?: return
        val devices = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val routes = devices.mapNotNull(::toRoute)
        val previousDac = usbDac.value
        val dac = routes.firstOrNull { it.kind == AudioRouteKind.USB_DAC }
        if (previousDac?.id != dac?.id) {
            // La confirmación pertenece al DAC anterior, incluso si el nuevo admite el mismo formato.
            if (devices.any { it.id == previousDac?.id }) clearMixer()
            requested = null
            confirmed = null
        }
        usbDevice = devices.firstOrNull { UsbAudioLogic.kindOf(it.type) == AudioRouteKind.USB_DAC }
        route.value = UsbAudioLogic.activeRoute(routes)
        usbDac.value = dac
        refreshUsbAccess()
        if (announce && dac != null && previousDac?.id != dac.id) {
            Log.d("OndaraAudio", "DAC USB conectado: ${dac.name} ${dac.sampleRatesHz} ${dac.bitDepths}")
        }
        listeners.forEach { it() }
        reconcileMixer()
    }

    private fun toRoute(device: AudioDeviceInfo): AudioOutputRoute? {
        val usb = UsbAudioLogic.kindOf(device.type) == AudioRouteKind.USB_DAC
        return UsbAudioLogic.routeOf(
            id = device.id, type = device.type, productName = device.productName?.toString(),
            sampleRates = device.sampleRates, encodings = device.encodings, channelCounts = device.channelCounts,
            phoneModel = Build.MODEL,
            manufacturer = if (usb) manufacturerOf(device.productName?.toString()) else null,
            supportsBitPerfect = usb && bitPerfectSupported && supportedMixers(device).any { it.first.bitPerfect },
        )
    }

    /**
     * Fabricante desde `UsbManager.deviceList` emparejando por nombre de producto. Leer la lista no exige permiso;
     * `manufacturerName` sí lo exige en algunas versiones (lanza `SecurityException`): entonces se omite. O(u).
     */
    private fun manufacturerOf(product: String?): String? = runCatching {
        val usb = context.getSystemService(UsbManager::class.java) ?: return null
        usb.deviceList.values.firstOrNull { product != null && it.productName == product }?.manufacturerName
    }.getOrNull()

    private fun supportedMixers(device: AudioDeviceInfo): List<Pair<MixerOption, Any>> {
        if (!bitPerfectSupported) return emptyList()
        return runCatching { Api34.supported(audio ?: return emptyList(), device) }.getOrDefault(emptyList())
    }

    private fun reconcileMixer() {
        if (!bitPerfectSupported) {
            bitPerfectNote.value = "Tu versión de Android no permite bit-perfect oficial"
            return publish()
        }
        val device = usbDevice
        val manager = audio
        if (!settings.value.usbBitPerfect || device == null || manager == null) {
            clearMixer()
            bitPerfectNote.value = if (device == null) "Conecta un DAC USB" else null
            return publish()
        }
        val format = track ?: run {
            bitPerfectNote.value = "Se configurará al reproducir"
            return publish()
        }
        val options = supportedMixers(device)
        val pick = UsbAudioLogic.pickBitPerfectMixer(options.map { it.first }, format)
        if (pick == null) {
            clearMixer()
            bitPerfectNote.value = "El DAC no ofrece bit-perfect para ${describe(format)}"
            return publish()
        }
        bitPerfectNote.value = null
        if (pick != requested) {
            val native = options.first { it.first == pick }.second
            val ok = runCatching { Api34.prefer(manager, device, native) }.getOrDefault(false)
            Log.d("OndaraAudio", "Mezclador bit a bit ${describe(format)}: ${if (ok) "pedido" else "rechazado"}")
            if (ok) {
                requested = pick
                confirmed = null
                onMixerChanged?.invoke()
            } else {
                bitPerfectNote.value = "El sistema rechazó el mezclador bit a bit"
            }
        }
        publish()
    }

    private fun clearMixer() {
        val device = usbDevice
        val manager = audio
        if (requested != null && device != null && manager != null && bitPerfectSupported) {
            runCatching { Api34.clear(manager, device) }
            Log.d("OndaraAudio", "Mezclador bit a bit liberado")
        }
        requested = null
        confirmed = null
    }

    private fun publish() {
        bitPerfect.value = UsbAudioLogic.bitPerfectState(
            bitPerfectSupported, usbDevice != null, settings.value.usbBitPerfect, track, confirmed,
        )
        outputSampleRateHz.value = confirmed?.format?.sampleRateHz
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun registerMixerListener() {
        audio?.addOnPreferredMixerAttributesChangedListener({ handler.post(it) }) { attributes, device, mixer ->
            if (attributes.usage != AudioAttributes.USAGE_MEDIA || device.id != usbDevice?.id) return@addOnPreferredMixerAttributesChangedListener
            confirmed = mixer?.let(Api34::option)
            Log.d("OndaraAudio", "Mezclador confirmado por el sistema: ${confirmed?.let { describe(it.format) + if (it.bitPerfect) " bit a bit" else "" }}")
            publish()
        }
    }

    private fun describe(format: PcmFormat): String {
        val bits = when (val b = UsbAudioLogic.encodingBits(format.encoding)) { null -> "PCM"; -32 -> "PCM float"; else -> "PCM $b bits" }
        return "$bits · ${app.ondara.core.model.QualityBadge.formatKhz(format.sampleRateHz)} kHz"
    }

    /** Llamadas de Android 14 aisladas para no cargar clases inexistentes en versiones anteriores. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private object Api34 {
        val media: AudioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()

        fun option(mixer: AudioMixerAttributes) = MixerOption(
            PcmFormat(mixer.format.encoding, mixer.format.sampleRate, mixer.format.channelMask),
            mixer.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT,
        )

        fun supported(audio: AudioManager, device: AudioDeviceInfo): List<Pair<MixerOption, Any>> =
            audio.getSupportedMixerAttributes(device).map { option(it) to it }

        fun prefer(audio: AudioManager, device: AudioDeviceInfo, mixer: Any): Boolean =
            audio.setPreferredMixerAttributes(media, device, mixer as AudioMixerAttributes)

        fun clear(audio: AudioManager, device: AudioDeviceInfo) {
            audio.clearPreferredMixerAttributes(media, device)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AudioRouteModule {
    @Binds abstract fun monitor(impl: AudioRouteMonitorImpl): AudioRouteMonitor
}
