package app.ondara.core.domain.audio.engine

/**
 * Ruta completa de la señal, de la fuente al dispositivo, tal como se muestra en «Ruta de la señal».
 * Solo contiene las etapas **activas**; las que están en bypass no aparecen.
 *
 * Ejemplo bit-perfect:
 * `FLAC 24 bits / 96 kHz → Driver USB de Ondara → USB 2.0 isócrono asíncrono → DAC 24/96 · Volumen por hardware
 * −18,5 dB · Bit-perfect verificado ✓`
 */
data class SignalPathReport(
    val stages: List<SignalStage>,
    val mode: OutputMode,
    val verification: BitPerfectVerification = BitPerfectVerification.NOT_CHECKED,
) {
    /** Primera etapa que altera las muestras, o `null` si la ruta es transparente. */
    val bitPerfectLostAt: SignalStage? get() = stages.firstOrNull { it.altersSamples }

    /** Bit-perfect solo si ninguna etapa altera muestras **y** el destino es exclusivo. Nunca por Bluetooth. */
    val isBitPerfect: Boolean get() = mode == OutputMode.BIT_PERFECT && bitPerfectLostAt == null
}

data class SignalStage(
    val kind: StageKind,
    /** Texto corto en español ("FLAC 24 bits / 96 kHz", "Preamp +6,0 dB"). */
    val label: String,
    val detail: String? = null,
    /** La etapa cambia el valor de alguna muestra (preamp digital, EQ, SRC, volumen por software, dither…). */
    val altersSamples: Boolean = false,
)

enum class StageKind {
    SOURCE,
    DECODER,
    REPLAY_GAIN,
    PREAMP,
    EQ,
    EFFECTS,
    SOUND_MIXER,
    RESAMPLER,
    SOFTWARE_VOLUME,
    LIMITER,
    DITHER,
    DSD,
    DRIVER,
    TRANSPORT,
    SYSTEM_MIXER,
    BLUETOOTH_CODEC,
    DEVICE,
    HARDWARE_VOLUME,
}
