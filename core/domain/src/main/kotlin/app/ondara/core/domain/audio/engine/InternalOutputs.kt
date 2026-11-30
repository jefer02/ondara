package app.ondara.core.domain.audio.engine

/**
 * Lo que Android dice de una salida interna (altavoz, cable o Bluetooth) para el formato que se va a entregar.
 * Todo lo que el sistema no da queda vacío o `null`: no se inventa.
 *
 * @property deviceRatesHz `AudioDeviceInfo.sampleRates` (vacío = el sistema no lo dice).
 * @property mixerRateHz `AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE` (frecuencia del mezclador principal).
 * @property directForSource `getDirectPlaybackSupport` (API 33+) o `AudioTrack.isDirectPlaybackSupported` (29–32)
 *   confirmaron salida directa para la frecuencia, canales y codificación que se entregan.
 * @property bluetoothCodec solo si una API pública sin permisos de sistema lo devolvió (hoy ninguna: `null`).
 */
data class InternalProbe(
    val kind: OutputKind,
    val deviceName: String? = null,
    val deviceRatesHz: Set<Int> = emptySet(),
    val mixerRateHz: Int? = null,
    val directForSource: Boolean = false,
    val bluetoothCodec: String? = null,
)

/**
 * Ruta de una pista en una salida interna. [dsp] es `true` solo si la cadena de Ondara tiene algo que hacer
 * (re-muestreo o ganancia digital): con todo neutro no se arma y la pista va por la ruta de v6 (bypass real).
 */
data class InternalRoute(val decision: RouteDecision, val gain: GainPlan, val dsp: Boolean, val probe: InternalProbe)

/**
 * Salidas internas de v7. Puro, O(r) en las frecuencias del dispositivo.
 *
 * Límites reales: altavoz, jack y Bluetooth solo se alcanzan a través de Android (sin root no hay controlador
 * propio). Bluetooth siempre vuelve a comprimir: nunca es directo ni bit a bit. Lo que Ondara sí controla es que,
 * si hay que re-muestrear, lo haga **una vez** su SRC (libsoxr VHQ) hacia la frecuencia del mezclador o del enlace, de
 * modo que el SRC de Android no actúe; y que la ganancia positiva nunca recorte (limitador true-peak).
 */
object InternalOutputs {
    /**
     * Capacidades para [source]. En Bluetooth la frecuencia del enlace solo se conoce si el dispositivo declara
     * **una** sola; si declara varias o ninguna, no se fuerza un SRC propio (sería un segundo SRC si Android
     * re-muestrea de todos modos hacia el enlace).
     */
    fun capabilities(probe: InternalProbe, source: PcmFormat): OutputCapabilities {
        val bluetooth = probe.kind == OutputKind.BLUETOOTH
        val direct = !bluetooth && probe.directForSource
        val rates = when {
            direct -> probe.deviceRatesHz + source.sampleRateHz
            bluetooth -> probe.deviceRatesHz.ifEmpty { setOf(source.sampleRateHz) }
            else -> probe.deviceRatesHz
        }
        return OutputCapabilities(
            sampleRatesHz = rates,
            maxIntegerBits = if (direct) maxOf(STANDARD_BITS, source.validBits) else STANDARD_BITS,
            acceptsFloat = true,
            maxChannels = source.channels,
            volume = VolumeControl.System,
            exclusive = direct,
            nativeSampleRateHz = if (bluetooth) probe.deviceRatesHz.singleOrNull() else probe.mixerRateHz,
            deviceName = probe.deviceName,
        )
    }

    /**
     * Decide la ruta. [effectsActive]: EQ, efectos o «saltar silencios» de v5 están en la cadena de Media3; entonces
     * la etapa de Ondara no se arma (la ruta de v5 sigue igual) y la ruta lo dice. El volumen es el del sistema.
     */
    fun route(probe: InternalProbe, source: PcmFormat, config: OutputConfig, effectsActive: Boolean, dspAvailable: Boolean = true): InternalRoute {
        val gain = planGain(config.mode, VolumeControl.System, 0.0, config.preamp, null)
        val request = ProcessingRequest(eqOrEffects = effectsActive, digitalGainDb = gain.digitalGainDb)
        val decided = OutputPolicy.decide(probe.kind, source, capabilities(probe, source), config, request)
        val wantsChain = decided.usesOndaraChain && (decided.resampleToHz != null || gain.digitalGainDb != 0.0)
        if (wantsChain && !effectsActive && dspAvailable) {
            return InternalRoute(decided, gain.copy(limiter = gain.limiter || decided.resampleToHz != null), dsp = true, probe = probe)
        }
        // Sin etapa propia: el formato sale tal cual hacia Android, que mezcla (y re-muestrea si su frecuencia difiere).
        val fallback = when {
            decided.mode == OutputMode.DIRECT || decided.mode == OutputMode.SYSTEM -> decided
            else -> RouteDecision(
                OutputMode.SYSTEM,
                source.copy(encoding = if (source.validBits > STANDARD_BITS) SampleEncoding.FLOAT32 else SampleEncoding.INT16),
                loss = if (probe.kind == OutputKind.BLUETOOTH) LossReason.BLUETOOTH else decided.loss ?: LossReason.SYSTEM_MIXER,
            )
        }
        return InternalRoute(fallback, GainPlan(null, 0.0, 0.0, limiter = false), dsp = false, probe = probe)
    }

    /** Ruta de la señal de [route]. O(1). */
    fun report(route: InternalRoute, codec: String?, source: PcmFormat, effectsActive: Boolean): SignalPathReport =
        SignalPathBuilder.build(
            SignalPathInput(
                kind = route.probe.kind,
                codec = codec,
                source = source,
                decision = route.decision,
                gain = route.gain,
                eqOrEffects = effectsActive,
                deviceName = route.probe.deviceName,
                ondaraDriver = false,
                bluetoothCodec = route.probe.bluetoothCodec,
            ),
        )

    private const val STANDARD_BITS = 16
}

/**
 * Botón «Opciones de Bluetooth». El códec y la calidad de LDAC no los puede elegir una app: Android los expone solo a
 * apps de sistema (`BluetoothA2dp.getCodecStatus`/`setCodecConfigPreference` son API de sistema).
 */
object BluetoothOptions {
    const val SETTINGS_ACTION = "android.settings.BLUETOOTH_SETTINGS"
    const val EXPLANATION =
        "Bluetooth siempre vuelve a comprimir el audio con su códec (SBC, AAC, aptX, LDAC o LC3): nunca es bit a bit. " +
            "Ondara entrega al códec la señal más limpia que puede, a la frecuencia del enlace cuando el sistema la da. " +
            "El códec y la calidad de LDAC se eligen en Ajustes › Sistema › Opciones de desarrollador del teléfono."
}
