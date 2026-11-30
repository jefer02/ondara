package app.ondara.core.data.audio

import android.content.Context
import app.ondara.core.domain.audio.engine.AudioEngineSettings
import app.ondara.core.domain.audio.engine.OutputConfig
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.PreampConfig
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `files/audio_engine.json`: configuración del motor por salida y volumen recordado por DAC. Se lee una vez al
 * arrancar (el estado inicial es el de [OutputConfig.defaultFor], que es seguro) y se escribe entero en cada cambio,
 * serializado con un mutex: O(s) en el número de salidas guardadas.
 */
@Singleton
class AudioEngineSettingsStore @Inject constructor(
    @ApplicationContext context: Context,
) : AudioEngineSettings {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val file = File(context.filesDir, "audio_engine.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val mutex = Mutex()
    private val _configs = MutableStateFlow<Map<OutputKey, OutputConfig>>(emptyMap())
    private val _volumes = MutableStateFlow<Map<OutputKey, Double>>(emptyMap())
    override val configs: StateFlow<Map<OutputKey, OutputConfig>> = _configs.asStateFlow()
    override val dacVolumes: StateFlow<Map<OutputKey, Double>> = _volumes.asStateFlow()

    init {
        scope.launch {
            val saved = runCatching { json.decodeFromString(EngineFile.serializer(), file.readText()) }.getOrNull() ?: return@launch
            _configs.value = saved.outputs.mapNotNull { (k, v) -> OutputKey.parse(k)?.let { it to v.toDomain(it) } }.toMap()
            _volumes.value = saved.dacVolumes.mapNotNull { (k, v) -> OutputKey.parse(k)?.let { it to v } }.toMap()
        }
    }

    override fun update(key: OutputKey, transform: (OutputConfig) -> OutputConfig) {
        _configs.update { it + (key to transform(it[key] ?: OutputConfig.defaultFor(key.kind))) }
        persist()
    }

    override fun rememberDacVolume(key: OutputKey, db: Double) {
        if (!db.isFinite()) return
        _volumes.update { it + (key to db) }
        persist()
    }

    private fun persist() {
        scope.launch {
            mutex.withLock {
                val data = EngineFile(
                    outputs = _configs.value.entries.associate { (k, v) -> k.value to OutputDto.from(v) },
                    dacVolumes = _volumes.value.entries.associate { (k, v) -> k.value to v },
                )
                val tmp = File(file.parentFile, "${file.name}.tmp")
                tmp.writeText(json.encodeToString(EngineFile.serializer(), data))
                tmp.renameTo(file)
            }
        }
    }
}

@Serializable
private data class EngineFile(val outputs: Map<String, OutputDto> = emptyMap(), val dacVolumes: Map<String, Double> = emptyMap())

/** Copia serializable de [OutputConfig]; los enums se guardan por nombre y un valor desconocido vuelve al de fábrica. */
@Serializable
private data class OutputDto(
    val mode: String? = null,
    val volume: String? = null,
    val preampDb: Double? = null,
    val preampTarget: String? = null,
    val ceilingDbtp: Double? = null,
    val autoPreamp: Boolean? = null,
    val replayGain: String? = null,
    val replayGainPreampDb: Double? = null,
    val srcQuality: String? = null,
    val fixedRateHz: Int? = null,
    val dither: String? = null,
    val dsd: String? = null,
    val bufferMs: Int? = null,
    val urbs: Int? = null,
    val urbMs: Int? = null,
    val androidBitPerfect: Boolean? = null,
    val aaudioExclusive: Boolean? = null,
    val autoUseDriver: Boolean? = null,
    val safeStartDb: Double? = null,
) {
    fun toDomain(key: OutputKey): OutputConfig {
        val d = OutputConfig.defaultFor(key.kind)
        return OutputConfig(
            mode = enumOr(mode, d.mode),
            volume = enumOr(volume, d.volume),
            preamp = PreampConfig(
                gainDb = preampDb ?: d.preamp.gainDb,
                target = enumOr(preampTarget, d.preamp.target),
                limiterCeilingDbtp = ceilingDbtp ?: d.preamp.limiterCeilingDbtp,
                autoFromEq = autoPreamp ?: d.preamp.autoFromEq,
            ).normalized(),
            replayGain = enumOr(replayGain, d.replayGain),
            replayGainPreampDb = replayGainPreampDb ?: d.replayGainPreampDb,
            srcQuality = enumOr(srcQuality, d.srcQuality),
            fixedSampleRateHz = fixedRateHz,
            dither = enumOr(dither, d.dither),
            dsd = enumOr(dsd, d.dsd),
            bufferMs = (bufferMs ?: d.bufferMs).coerceIn(MIN_BUFFER_MS, MAX_BUFFER_MS),
            urbsInFlight = (urbs ?: d.urbsInFlight).coerceIn(2, MAX_URBS),
            urbDurationMs = (urbMs ?: d.urbDurationMs).coerceIn(1, MAX_URB_MS),
            useAndroidBitPerfectMixer = androidBitPerfect ?: d.useAndroidBitPerfectMixer,
            aaudioExclusive = aaudioExclusive ?: d.aaudioExclusive,
            autoUseDriver = autoUseDriver ?: d.autoUseDriver,
            safeStartVolumeDb = (safeStartDb ?: d.safeStartVolumeDb).coerceIn(MIN_SAFE_DB, 0.0),
        )
    }

    companion object {
        fun from(c: OutputConfig) = OutputDto(
            mode = c.mode.name, volume = c.volume.name, preampDb = c.preamp.gainDb, preampTarget = c.preamp.target.name,
            ceilingDbtp = c.preamp.limiterCeilingDbtp, autoPreamp = c.preamp.autoFromEq, replayGain = c.replayGain.name,
            replayGainPreampDb = c.replayGainPreampDb, srcQuality = c.srcQuality.name, fixedRateHz = c.fixedSampleRateHz,
            dither = c.dither.name, dsd = c.dsd.name, bufferMs = c.bufferMs, urbs = c.urbsInFlight, urbMs = c.urbDurationMs,
            androidBitPerfect = c.useAndroidBitPerfectMixer, aaudioExclusive = c.aaudioExclusive,
            autoUseDriver = c.autoUseDriver, safeStartDb = c.safeStartVolumeDb,
        )

        private const val MIN_BUFFER_MS = 40
        private const val MAX_BUFFER_MS = 1000
        private const val MAX_URBS = 16
        private const val MAX_URB_MS = 16
        private const val MIN_SAFE_DB = -60.0
    }
}

private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
    name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default

@Module
@InstallIn(SingletonComponent::class)
internal interface AudioEngineSettingsModule {
    @Binds
    fun bind(impl: AudioEngineSettingsStore): AudioEngineSettings
}
