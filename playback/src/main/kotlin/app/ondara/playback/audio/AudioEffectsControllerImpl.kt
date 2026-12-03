package app.ondara.playback.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.Spatializer
import android.media.audiofx.AudioEffect
import android.os.Build
import androidx.core.content.ContextCompat
import app.ondara.core.domain.AudioEffectsController
import app.ondara.core.domain.audio.AutoEq
import app.ondara.core.domain.audio.BuiltInPresets
import app.ondara.core.domain.audio.EffectsConfig
import app.ondara.core.domain.audio.EqCurve
import app.ondara.core.model.AudioEffectsState
import app.ondara.core.model.AudioOutput
import app.ondara.core.model.AutoEqEntry
import app.ondara.core.model.EqMode
import app.ondara.core.model.EqProfile
import app.ondara.core.model.OutputKind
import app.ondara.core.model.SpatialEffects
import app.ondara.core.model.SystemSpatializerState
import app.ondara.core.model.ToneEffects
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Lo que se guarda en `files/audio-effects.json`. */
@Serializable
internal data class StoredEffects(
    val enabled: Boolean = false,
    val tone: ToneEffects = ToneEffects(),
    val spatial: SpatialEffects = SpatialEffects(),
    /** Curva por salida (`AudioOutput.id`): altavoz, cable, USB y cada dispositivo Bluetooth por nombre. */
    val profiles: Map<String, EqProfile> = emptyMap(),
    val custom: List<EqProfile> = emptyList(),
)

/**
 * Implementación de [AudioEffectsController]: perfiles por salida, presets, AutoEq, espacializador del
 * sistema y volumen para el loudness. Publica la [EffectsConfig] en el [EffectsHub] que leen los
 * procesadores de audio. Cada cambio se guarda de forma atómica (archivo temporal + rename).
 */
@Singleton
class AudioEffectsControllerImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val hub: EffectsHub,
    private val okHttp: OkHttpClient,
    routes: AudioRouteMonitorImpl,
    private val settings: app.ondara.core.data.SettingsCache,
) : AudioEffectsController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val audio = context.getSystemService(AudioManager::class.java)
    private val file = File(context.filesDir, "audio-effects.json")
    private val indexFile = File(context.cacheDir, "autoeq-index.md")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val ioLock = Mutex()
    private var stored = runCatching { json.decodeFromString(StoredEffects.serializer(), file.readText()) }.getOrDefault(StoredEffects())
    private var autoEqIndex: List<AutoEqEntry>? = null

    private val _state = MutableStateFlow(AudioEffectsState())
    override val state: StateFlow<AudioEffectsState> = _state.asStateFlow()

    /** Lo escucha `PlayerControllerImpl` para reconstruir la cadena cuando cambia el interruptor general. */
    private val _chainEnabled = MutableStateFlow(stored.enabled)
    val chainEnabled: StateFlow<Boolean> = _chainEnabled.asStateFlow()

    init {
        val output = currentOutput()
        _state.value = AudioEffectsState(
            enabled = stored.enabled, profile = profileFor(output), tone = stored.tone, spatial = stored.spatial,
            output = output, presets = BuiltInPresets.all + stored.custom, system = spatializerState(),
            systemPanelAvailable = systemPanelAvailable(),
        )
        push()
        scope.launch { settings.state.map { it.audioLab }.distinctUntilChanged().collect { push() } }
        // Un único AudioDeviceCallback en la app: el del monitor de salidas (v6).
        routes.addListener(::onRouteChanged)
        registerSpatializerListener()
        ContextCompat.registerReceiver(
            context,
            object : BroadcastReceiver() {
                override fun onReceive(c: Context?, intent: Intent?) {
                    if (_state.value.tone.loudness) push()
                }
            },
            IntentFilter(VOLUME_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun setEnabled(enabled: Boolean) = edit { copy(enabled = enabled) }

    override fun setMode(mode: EqMode) = updateProfile { it.copy(mode = mode) }

    override fun updateProfile(transform: (EqProfile) -> EqProfile) {
        val current = _state.value.profile
        val next = transform(current).let { if (it != current && it.builtIn) it.copy(id = "personal", name = "Personal", builtIn = false) else it }
        saveProfile(next)
    }

    override fun applyPreset(id: String) {
        val preset = _state.value.presets.firstOrNull { it.id == id } ?: return
        saveProfile(preset)
    }

    override fun savePreset(name: String): String {
        val id = "custom:" + UUID.randomUUID().toString().take(8)
        val preset = _state.value.profile.copy(id = id, name = name.trim().ifBlank { "Mi preset" }, builtIn = false)
        stored = stored.copy(custom = stored.custom + preset)
        saveProfile(preset)
        return id
    }

    override fun renamePreset(id: String, name: String) {
        stored = stored.copy(custom = stored.custom.map { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it })
        val profile = _state.value.profile.let { if (it.id == id) it.copy(name = name.trim().ifBlank { it.name }) else it }
        saveProfile(profile)
    }

    override fun deletePreset(id: String) {
        stored = stored.copy(custom = stored.custom.filterNot { it.id == id })
        saveProfile(_state.value.profile.let { if (it.id == id) it.copy(id = "personal", builtIn = false) else it })
    }

    override fun setTone(tone: ToneEffects) = edit { copy(tone = tone) }

    override fun setSpatial(spatial: SpatialEffects) = edit { copy(spatial = spatial) }

    override fun setBypass(bypass: Boolean) {
        _state.update { it.copy(bypass = bypass) }
        push()
    }

    override suspend fun searchAutoEq(query: String): List<AutoEqEntry> = withContext(Dispatchers.IO) {
        val entries = autoEqIndex ?: loadIndex().also { autoEqIndex = it }
        AutoEq.search(entries, query)
    }

    override suspend fun applyAutoEq(entry: AutoEqEntry): Result<EqProfile> = withContext(Dispatchers.IO) {
        runCatching {
            val text = fetch(AutoEq.parametricUrl(entry))
            AutoEq.parseParametric(text, entry)
        }
    }.onSuccess { saveProfile(it) }

    override fun responseDb(frequenciesHz: FloatArray, profile: EqProfile): FloatArray =
        EqCurve.responseDb(frequenciesHz, EqCurve.bands(profile) + EqCurve.toneBands(_state.value.tone, volume01()))

    /** Sesión de audio del reproductor principal; abre/cierra la sesión para los efectos del sistema. */
    fun onAudioSession(sessionId: Int, playing: Boolean) {
        val previous = _state.value.audioSessionId
        if (playing && sessionId > 0 && sessionId != previous) {
            if (previous > 0) broadcastSession(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, previous)
            broadcastSession(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION, sessionId)
            _state.update { it.copy(audioSessionId = sessionId) }
        } else if (!playing && previous > 0) {
            broadcastSession(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION, previous)
            _state.update { it.copy(audioSessionId = 0) }
        }
    }

    private fun broadcastSession(action: String, sessionId: Int) {
        context.sendBroadcast(
            Intent(action)
                .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC),
        )
    }

    private fun edit(transform: StoredEffects.() -> StoredEffects) {
        stored = stored.transform()
        _state.update { it.copy(enabled = stored.enabled, tone = stored.tone, spatial = stored.spatial) }
        _chainEnabled.value = stored.enabled
        push()
        persist()
    }

    override fun mixerPeaks() = hub.mixerPeaks()
    override fun monitorMixer(active: Boolean) = hub.monitorMixer(active)

    private fun saveProfile(profile: EqProfile) {
        val output = _state.value.output
        stored = stored.copy(profiles = stored.profiles + (output.id to profile))
        _state.update { it.copy(profile = profile, presets = BuiltInPresets.all + stored.custom) }
        push()
        persist()
    }

    private fun profileFor(output: AudioOutput): EqProfile = stored.profiles[output.id] ?: BuiltInPresets.flat

    private fun onRouteChanged() {
        val output = currentOutput()
        if (output == _state.value.output) return
        _state.update { it.copy(output = output, profile = profileFor(output), system = spatializerState()) }
        push()
    }

    /** Calcula y publica la configuración del hilo de audio. O(128 · b) por la preamplificación. */
    private fun push() {
        val s = _state.value
        val bands = EqCurve.bands(s.profile) + EqCurve.toneBands(s.tone, volume01())
        val systemSpatializing = s.system.enabled && s.system.available && s.spatial.systemSpatializer
        hub.update(
            EffectsConfig(
                enabled = s.enabled, bypass = s.bypass, bands = bands, preampDb = EqCurve.autoPreampDb(bands),
                spatial = s.spatial, spatialAllowed = !systemSpatializing,
                lab = settings.value.audioLab,
            ),
        )
    }

    private fun persist() {
        val snapshot = stored
        scope.launch(Dispatchers.IO) {
            ioLock.withLock {
                runCatching {
                    val temporary = File(file.parentFile, "${file.name}.tmp")
                    temporary.writeText(json.encodeToString(StoredEffects.serializer(), snapshot))
                    check(temporary.renameTo(file))
                }
            }
        }
    }

    private fun volume01(): Float {
        val manager = audio ?: return 1f
        val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / max
    }

    /** Salida activa con prioridad Bluetooth > USB > cable > altavoz. O(d) dispositivos. */
    private fun currentOutput(): AudioOutput {
        val devices = audio?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        val ranked = devices.mapNotNull { device -> outputOf(device)?.let { it to rank(it.kind) } }.minByOrNull { it.second }
        return ranked?.first ?: AudioOutput("speaker", "Altavoz", OutputKind.SPEAKER)
    }

    private fun outputOf(device: AudioDeviceInfo): AudioOutput? {
        val name = device.productName?.toString()?.takeIf { it.isNotBlank() && it != Build.MODEL }
        return when (device.type) {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER ->
                AudioOutput("bt:${name ?: "bluetooth"}", name ?: "Bluetooth", OutputKind.BLUETOOTH)
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE ->
                AudioOutput("usb:${name ?: "usb"}", name ?: "USB", OutputKind.USB)
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET ->
                AudioOutput("wired", "Audífonos con cable", OutputKind.WIRED)
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioOutput("speaker", "Altavoz", OutputKind.SPEAKER)
            else -> null
        }
    }

    private fun rank(kind: OutputKind) = when (kind) {
        OutputKind.BLUETOOTH -> 0
        OutputKind.USB -> 1
        OutputKind.WIRED -> 2
        OutputKind.SPEAKER -> 3
        OutputKind.OTHER -> 4
    }

    private fun spatializerState(): SystemSpatializerState {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return SystemSpatializerState()
        val spatializer = audio?.spatializer ?: return SystemSpatializerState()
        val supported = spatializer.immersiveAudioLevel != Spatializer.SPATIALIZER_IMMERSIVE_LEVEL_NONE
        return SystemSpatializerState(
            supported = supported,
            available = spatializer.isAvailable,
            enabled = spatializer.isEnabled,
            headTracking = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && spatializer.isHeadTrackerAvailable) true else null,
        )
    }

    private fun registerSpatializerListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return
        val spatializer = audio?.spatializer ?: return
        val refresh = {
            _state.update { it.copy(system = spatializerState()) }
            push()
        }
        spatializer.addOnSpatializerStateChangedListener(ContextCompat.getMainExecutor(context), object : Spatializer.OnSpatializerStateChangedListener {
            override fun onSpatializerEnabledChanged(spat: Spatializer, enabled: Boolean) = refresh()
            override fun onSpatializerAvailableChanged(spat: Spatializer, available: Boolean) = refresh()
        })
    }

    private fun systemPanelAvailable(): Boolean = runCatching {
        Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).resolveActivity(context.packageManager) != null
    }.getOrDefault(false)

    private fun loadIndex(): List<AutoEqEntry> {
        val fresh = indexFile.exists() && System.currentTimeMillis() - indexFile.lastModified() < INDEX_TTL_MS
        val text = if (fresh) indexFile.readText() else fetch(AutoEq.INDEX_URL).also { runCatching { indexFile.writeText(it) } }
        return AutoEq.parseIndex(text)
    }

    private fun fetch(url: String): String = okHttp.newCall(Request.Builder().url(url).build()).execute().use { response ->
        check(response.isSuccessful) { "HTTP ${response.code}" }
        response.body.string()
    }

    private companion object {
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val INDEX_TTL_MS = 7L * 24 * 60 * 60 * 1000
    }
}
