package app.ondara.playback.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.core.content.ContextCompat
import app.ondara.core.domain.AudioRouteMonitor
import app.ondara.core.domain.UsbDirectState
import app.ondara.core.domain.audio.MixerRoute
import app.ondara.core.domain.audio.SoundMixerMeter
import app.ondara.core.domain.audio.engine.AudioEngineSettings
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.PreampTarget
import app.ondara.core.domain.audio.engine.RequestedMode
import app.ondara.core.domain.audio.engine.RouteDecision
import app.ondara.core.domain.audio.engine.SignalPathReport
import app.ondara.core.domain.audio.engine.SignalPathBuilder
import app.ondara.core.domain.audio.engine.VolumePreference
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
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
    private val engineSettings: AudioEngineSettings,
    mixerMeter: SoundMixerMeter,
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
    override val usbDirect = MutableStateFlow(UsbDirectState())
    override val routeDecision = MutableStateFlow<RouteDecision?>(null)
    private val baseSignalPath = MutableStateFlow<SignalPathReport?>(null)
    private enum class Overlap { OFF, PCM, OUTPUT }
    private val mixing = MutableStateFlow(Overlap.OFF)
    override val signalPath = combine(baseSignalPath, mixing, settings.state, mixerMeter.route) { report, overlap, prefs, mixerRoute ->
        report?.let {
            val mixed = SignalPathBuilder.withMixer(it, prefs.soundMixer.enabled && mixerRoute == MixerRoute.PCM,
                altersSamples = !prefs.soundMixer.layout.transparent)
            SignalPathBuilder.withOverlap(
                mixed, overlap != Overlap.OFF, outputMix = overlap == Overlap.OUTPUT,
            )
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    internal fun publishMixing(active: Boolean) { mixing.value = if (active) Overlap.PCM else Overlap.OFF }
    internal fun publishAutomaticFade(active: Boolean) { mixing.value = if (active) Overlap.OUTPUT else Overlap.OFF }
    private val directSession = AtomicReference<UsbDirectSession?>()

    /** Volumen por hardware del DAC (curva, arranque seguro, coalescencia). Lo usa también `DacVolumePlayer`. */
    internal val dacVolume = DacVolumeController(
        io = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        remembered = { engineSettings.dacVolumes.value[it] },
        safeDb = { engineSettings.configFor(it).safeStartVolumeDb },
        remember = engineSettings::rememberDacVolume,
    )

    internal val directTargets = dacAccess.directTarget
    internal val directTarget: UsbDirectTarget? get() = directTargets.value

    /**
     * v7: con un DAC con permiso se usa el controlador propio por defecto (`OutputConfig.autoUseDriver`), salvo que
     * se haya elegido el mezclador bit a bit de Android 14 para ese DAC. El interruptor antiguo lo sigue forzando.
     */
    val directRequested: Boolean
        get() {
            directTarget ?: return false
            val config = directEngineConfig() ?: return settings.value.usbDirect
            if (config.mode == RequestedMode.SYSTEM) return false
            return !config.useAndroidBitPerfectMixer && (settings.value.usbDirect || config.autoUseDriver)
        }
    val cleanAudioRequested: Boolean get() = bitPerfectRequested || directRequested

    /**
     * Lo llama el sink USB desde el hilo de Media3. Una sesión nueva recibe el volumen **antes** de sonar (arranque
     * seguro o el nivel actual si es el mismo DAC); los campos de volumen los mantiene [dacVolume].
     */
    internal fun publishDirect(session: UsbDirectSession?, state: UsbDirectState) {
        val previous = directSession.getAndSet(session)
        if (session != null && session !== previous) {
            dacVolume.attach(session)
            dacVolume.setOffset(hardwarePreampDb())
        }
        if (session == null && previous != null) dacVolume.detach(previous)
        usbDirect.value = state.withVolume(dacVolume.state.value.takeIf { session != null })
        refreshUsbPath()
    }

    /**
     * Preamp del DAC con el controlador propio: solo por hardware (Feature Unit), sumado al nivel del usuario y
     * recortado al máximo del DAC; así se conserva el bit a bit. Sin volumen por hardware, o con destino digital, no
     * se aplica (la pantalla lo avisa). O(1).
     */
    private fun hardwarePreampDb(): Double {
        val config = directEngineConfig() ?: return 0.0
        val preamp = config.preamp.normalized()
        val hardware = dacVolume.state.value.control != null && config.volume == VolumePreference.HARDWARE
        return if (hardware && preamp.target != PreampTarget.DIGITAL) preamp.gainDb else 0.0
    }

    /** Lo llama la ruta activa (sink USB o salida interna) al decidir cada pista; `null, null` al soltarla. */
    internal fun publishRoute(decision: RouteDecision?, path: SignalPathReport?) {
        routeDecision.value = decision
        baseSignalPath.value = path
    }

    @Volatile
    private var usbRoute: UsbRouteInfo? = null

    /**
     * Ruta de las salidas internas para el reproductor principal. Publica solo si el controlador USB no tiene la
     * ruta (sus datos mandan mientras tiene el DAC).
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    internal fun internalRoute(ownsOutput: () -> Boolean = { true }): InternalOutputRoute = InternalOutputRoute(audio, { route.value }, engineSettings) { result ->
        if (!ownsOutput() || usbRoute != null) false
        else {
            publishRoute(result?.decision, result?.report)
            true
        }
    }

    /** Configuración del motor por salida (para recrear la cadena si cambia la del DAC conectado). */
    internal val engineConfigs get() = engineSettings.configs

    @Volatile
    private var directKey: Pair<android.hardware.usb.UsbDevice, OutputKey>? = null

    /**
     * Configuración del motor del DAC que tiene el controlador propio (por VID:PID y número de serie). La clave se
     * guarda por dispositivo: leer el número de serie es una llamada al sistema. O(1).
     */
    internal fun directEngineConfig(): OutputConfig? {
        val device = directTarget?.device ?: return null
        val key = directKey?.takeIf { it.first == device }?.second ?: run {
            val serial = runCatching { device.serialNumber }.getOrNull()
            OutputKey.usb(device.vendorId, device.productId, serial).also { directKey = device to it }
        }
        return engineSettings.configFor(key)
    }

    /** El sink USB abrió (o soltó) el DAC para una pista. */
    internal fun publishUsbRoute(info: UsbRouteInfo?) {
        val previous = usbRoute
        usbRoute = info
        if (info != null) refreshUsbPath() else if (previous != null) publishRoute(null, null)
    }

    /** Recompone la ruta con el volumen por hardware y la verificación actuales. O(1). */
    private fun refreshUsbPath() {
        val info = usbRoute ?: return
        val state = usbDirect.value
        val hardwareDb = state.volumeDb.takeIf { state.volumeRange != null && state.muted != true }
        publishRoute(info.decision, info.report(usbDac.value?.name, hardwareDb, state.verification))
    }

    private fun UsbDirectState.withVolume(volume: DacVolumeState?): UsbDirectState {
        val range = volume?.control ?: return copy(volume = null, volumeDb = null, volumeRange = null, volumeStep = 0, volumeMaxStep = 0)
        val db = volume.appliedDb
        return copy(
            volume = db?.let { ((it - range.minDb) / (range.maxDb - range.minDb)).toFloat().coerceIn(0f, 1f) },
            muted = volume.muted,
            volumeDb = db,
            volumeRange = range,
            volumeStep = volume.step,
            volumeMaxStep = volume.maxStep,
        )
    }

    /** Fracción de la barra de Ajustes → paso de la curva perceptual. */
    override fun setUsbDirectVolume(volume: Float) {
        if (!volume.isFinite()) return
        dacVolume.setStep((volume.coerceIn(0f, 1f) * dacVolume.curve.maxStep).roundToInt())
    }

    override fun adjustUsbDirectVolume(steps: Int): Boolean {
        val state = usbDirect.value
        if (state.claimed) dacVolume.adjust(steps)
        return state.claimed
    }

    override fun setUsbDirectMute(muted: Boolean) = dacVolume.setMuted(muted)

    override fun refreshUsbAccess() {
        if (usbDac.value == null) usbDac.value = dacAccess.hostDac()
        dacAccess.refresh(usbDac.value)
    }

    override fun requestUsbAccess(routeId: Int) = dacAccess.request(usbDac.value, routeId)

    @Volatile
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
    val bitPerfectRequested: Boolean get() = bitPerfectSupported && settings.value.usbBitPerfect && !directRequested && usbDevice != null

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = refresh(announce = true)
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = refresh(announce = false)
    }

    private val usbCallback = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh(announce = true)
    }

    init {
        val usbChanges = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED) }
        ContextCompat.registerReceiver(context, usbCallback, usbChanges, ContextCompat.RECEIVER_NOT_EXPORTED)
        // registerAudioDeviceCallback llama enseguida a onAudioDevicesAdded con los dispositivos actuales.
        refresh(announce = false)
        audio?.registerAudioDeviceCallback(callback, handler)
        if (bitPerfectSupported) registerMixerListener()
        scope.launch {
            engineSettings.configs.collect { if (directSession.get() != null) dacVolume.setOffset(hardwarePreampDb()) }
        }
        scope.launch {
            dacVolume.state.collect { volume ->
                if (directSession.get() != null) {
                    usbDirect.update { it.withVolume(volume) }
                    refreshUsbPath()
                }
            }
        }
        scope.launch {
            combine(settings.state.map { it.usbBitPerfect to it.usbDirect }, directTargets) { preferences, target ->
                preferences to target?.device
            }.distinctUntilChanged().collect {
                if (!settings.value.usbDirect && !usbDirect.value.claimed) usbDirect.value = UsbDirectState()
                reconcileMixer()
            }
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
        val nextUsbDevice = devices.firstOrNull { UsbAudioLogic.kindOf(it.type) == AudioRouteKind.USB_DAC }
        if (usbDevice?.id != nextUsbDevice?.id) {
            // La confirmación pertenece a la salida de Android que la publicó.
            if (devices.any { it.id == usbDevice?.id }) clearMixer()
            requested = null
            confirmed = null
        }
        usbDevice = nextUsbDevice
        route.value = UsbAudioLogic.activeRoute(routes)
        // El kernel puede retirar su ruta mientras Ondara tiene reclamada la interfaz.
        val retained = previousDac?.takeIf { (usbDirect.value.claimed || dac == null) && dacAccess.stillAttached() }
        val selected = retained ?: dac ?: dacAccess.hostDac()
        usbDac.value = selected
        if (selected == null) dacVolume.forget()
        dacAccess.refresh(selected)
        if (announce && selected != null && previousDac?.id != selected.id) {
            Log.d("OndaraAudio", "DAC USB conectado: ${selected.name} ${selected.sampleRatesHz} ${selected.bitDepths}")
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
        if (!bitPerfectRequested || device == null || manager == null) {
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
            bitPerfectSupported, usbDevice != null, bitPerfectRequested, track, confirmed,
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
