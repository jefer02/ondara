package app.ondara.playback.audio

import android.content.Context
import android.hardware.usb.UsbConfiguration
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.util.Log
import app.ondara.core.domain.audio.engine.OutputKey
import app.ondara.core.domain.audio.engine.VolumeControl
import app.ondara.core.usbaudio.IsoStream
import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.IsoStreamFactory
import app.ondara.core.usbaudio.StreamingAlt
import app.ondara.core.usbaudio.UacDescriptors
import app.ondara.core.usbaudio.UacVersion
import app.ondara.core.usbaudio.UsbAudioDevice
import app.ondara.core.usbaudio.UsbQuirk
import app.ondara.core.usbaudio.UsbQuirks
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File

internal data class UsbDirectTarget(val device: UsbDevice, val descriptors: UsbAudioDevice?)

internal sealed interface UsbDirectOpenResult {
    data class Started(val session: UsbDirectSession) : UsbDirectOpenResult

    /** El DAC no admite la frecuencia pedida; [rates] son las que sí declara (vacío si no se pudieron leer). */
    data class RateUnsupported(val rates: Set<Int>) : UsbDirectOpenResult {
        val message: String get() = Failure.UNSUPPORTED.message
    }

    enum class Failure(val message: String) : UsbDirectOpenResult {
        UAC3("Solo UAC3, no compatible"),
        UNSUPPORTED("El DAC no admite el formato exacto de la pista"),
        START("No se pudo iniciar el controlador USB con este formato"),
    }
}

/** Formato con el que se arrancó el flujo de una sesión (frecuencia, canales y bits pedidos al DAC). */
internal data class UsbStreamFormat(val rate: Int, val channels: Int, val bits: Int)

/** Cambia el formato de una sesión abierta sin soltar la conexión ni las interfaces (ver [UsbDirectSession.retune]). */
internal fun interface UsbRetuner {
    fun retune(rate: Int, channels: Int, bits: Int): UsbDirectOpenResult
}

internal class UsbDirectSession(
    val stream: IsoStream,
    val alt: StreamingAlt,
    private val closeUsb: () -> Unit,
    private val controls: UsbFeatureControls? = null,
    val rateVerified: Boolean = false,
    /** Identidad del DAC para recordar su volumen (`usb:VVVV:PPPP[:serie]`). */
    override val deviceKey: OutputKey? = null,
    /** El hilo USB hashea lo que sale por el bus: se puede verificar bit a bit (ver [BitPerfectVerifier]). */
    val hashesOutput: Boolean = false,
    /** Enlace USB 2.0 high-speed (para la ruta de la señal). */
    val highSpeed: Boolean = false,
    val format: UsbStreamFormat? = null,
    private val retuner: UsbRetuner? = null,
) : AutoCloseable, DacVolumeTarget {
    private var closed = false

    /** Rango del volumen por hardware, o `null` si el DAC no lo tiene. */
    override val volumeControl: VolumeControl.Hardware? get() = controls?.hardware

    @Synchronized
    fun volumeDb(): Double? = controls?.takeUnless { closed }?.volumeDb()

    @Synchronized
    fun muted(): Boolean? = controls?.takeUnless { closed }?.muted()

    /** Bloquea (transferencia de control): llamar fuera del hilo principal. Devuelve el valor releído. */
    @Synchronized
    override fun setVolumeDb(db: Double): Double? = controls?.takeUnless { closed }?.setVolumeDb(db)

    @Synchronized
    override fun setMute(value: Boolean): Boolean? = controls?.takeUnless { closed }?.let {
        if (it.setMute(value)) it.muted() else null
    }

    /**
     * La misma sesión con otro flujo delante (el re-muestreador de la ruta PROCESSED). El envolvente cierra el flujo
     * real; la sesión devuelta libera el USB. Esta instancia deja de usarse. O(1).
     */
    fun wrap(stream: IsoStream): UsbDirectSession =
        UsbDirectSession(stream, alt, closeUsb, controls, rateVerified, deviceKey, hashesOutput = false, highSpeed = highSpeed)

    /** El flujo ya está en este formato: un seek o la pista siguiente solo necesitan vaciarlo (`flush`). O(1). */
    fun matches(rate: Int, channels: Int, bits: Int): Boolean = format == UsbStreamFormat(rate, channels, bits)

    /**
     * Otra frecuencia o profundidad **sin soltar la conexión**: detiene el flujo, vuelve al ajuste alternativo 0,
     * activa el nuevo, configura el reloj, espera lo que pida el quirk del DAC y arranca otro flujo. Ahorra abrir el
     * dispositivo, reclamar interfaces y releer descriptores. La sesión devuelta hereda la liberación del USB; esta
     * deja de usarse. Si no se puede, el USB se libera y devuelve el motivo (o `null` sin reajustador: se reabre).
     * Bloquea (transferencias de control): hilo de Media3, nunca el principal ni el USB.
     */
    @Synchronized
    fun retune(rate: Int, channels: Int, bits: Int): UsbDirectOpenResult? {
        val next = retuner?.takeUnless { closed } ?: return null
        closed = true
        try {
            stream.close()
        } catch (failure: RuntimeException) {
            closeUsb()
            throw failure
        }
        val result = runCatching { next.retune(rate, channels, bits) }.getOrElse { UsbDirectOpenResult.Failure.START }
        if (result !is UsbDirectOpenResult.Started) closeUsb()
        return result
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            stream.close()
        } finally {
            closeUsb()
        }
    }

    companion object {
        @Suppress("LongParameterList") // todo lo que la sesión conserva entre pistas
        fun start(
            factory: IsoStreamFactory, config: IsoStreamConfig, alt: StreamingAlt,
            closeUsb: () -> Unit, controls: UsbFeatureControls? = null, rateVerified: Boolean = false,
            deviceKey: OutputKey? = null, format: UsbStreamFormat? = null, retuner: UsbRetuner? = null,
        ): UsbDirectSession? {
            val stream = factory.create()
            var started = false
            try {
                started = stream.start(config)
                return if (started) {
                    UsbDirectSession(
                        stream, alt, closeUsb, controls, rateVerified, deviceKey, config.hashValidBits != 0, config.highSpeed,
                        format, retuner,
                    )
                } else {
                    null
                }
            } finally {
                if (!started) stream.close()
            }
        }
    }
}

/** Reclama la interfaz durante la sesión y devuelve el DAC a Android en todos los caminos de salida. */
internal class UsbDirectOutput(
    context: Context,
    private val factory: IsoStreamFactory,
    /** Hash canónico en el hilo USB (xxHash64, O(n) sin asignaciones) para la verificación bit-perfect. */
    private val verifyHash: Boolean = true,
) {
    private val manager = context.getSystemService(UsbManager::class.java)

    /** [bufferMs]: búfer elegido en «Motor de audio» para este DAC (`null` = el del motor); un quirk puede bajarlo. */
    fun open(target: UsbDirectTarget, rate: Int, channels: Int, bits: Int, bufferMs: Int? = null): UsbDirectOpenResult {
        val device = target.device
        val usb = manager?.takeIf { it.hasPermission(device) } ?: return UsbDirectOpenResult.Failure.START
        val connection = usb.openDevice(device) ?: return UsbDirectOpenResult.Failure.START
        var result: UsbDirectOpenResult? = null
        try {
            result = openCompatibleAlt(connection, device, rate, channels, bits, bufferMs)
            return result
        } finally {
            if (result !is UsbDirectOpenResult.Started) connection.close()
        }
    }

    private fun openCompatibleAlt(
        connection: UsbDeviceConnection, device: UsbDevice, rate: Int, channels: Int, bits: Int, bufferMs: Int?,
    ): UsbDirectOpenResult {
        val raw = connection.rawDescriptors ?: return UsbDirectOpenResult.Failure.START
        val configuration = when (val choice = compatibleConfiguration(connection, device, raw)) {
            is ConfigurationChoice.Rejected -> return choice.failure
            is ConfigurationChoice.Selected -> choice.configuration
        }
        val descriptors = UacDescriptors.parse(raw, configuration.id)
        val speed = linkSpeed(connection, device, raw, descriptors) ?: return UsbDirectOpenResult.Failure.START
        val quirk = UsbQuirks.bundled[device.vendorId, device.productId]
        if (quirk?.ignoreRates?.contains(rate) == true) return UsbDirectOpenResult.Failure.UNSUPPORTED
        // El número de serie exige permiso (lo hay: se abrió el dispositivo); si el sistema lo niega se omite.
        val key = OutputKey.usb(device.vendorId, device.productId, runCatching { device.serialNumber }.getOrNull())
        return startCompatibleAlt(connection, configuration, descriptors, StreamRequest(rate, channels, bits, speed, key, bufferMs), quirk)
    }

    private data class StreamRequest(
        val rate: Int, val channels: Int, val bits: Int, val highSpeed: Boolean, val key: OutputKey, val bufferMs: Int?,
    )

    private sealed interface ConfigurationChoice {
        data class Selected(val configuration: UsbConfiguration) : ConfigurationChoice
        data class Rejected(val failure: UsbDirectOpenResult.Failure) : ConfigurationChoice
    }

    /**
     * Configuración con AudioStreaming UAC2 (o UAC1). Un DAC solo UAC3 se rechaza. Si no es la activa se cambia:
     * `USBDEVFS_SETCONFIGURATION` devuelve EBUSY sin tocar el dispositivo si Android tiene interfaces reclamadas.
     */
    private fun compatibleConfiguration(connection: UsbDeviceConnection, device: UsbDevice, raw: ByteArray): ConfigurationChoice {
        val active = connection.activeConfiguration(device) ?: return ConfigurationChoice.Rejected(UsbDirectOpenResult.Failure.START)
        val selected = UacDescriptors.selectConfiguration(raw)
        val configuration = (0 until device.configurationCount).asSequence().map(device::getConfiguration).firstOrNull { it.id == selected }
        val uac3 = UacDescriptors.parse(raw, active.id).version == UacVersion.UAC3
        return when {
            selected == null && !uac3 -> ConfigurationChoice.Rejected(UsbDirectOpenResult.Failure.UNSUPPORTED)
            configuration == null -> ConfigurationChoice.Rejected(UsbDirectOpenResult.Failure.UAC3)
            active.id != selected && !connection.setConfiguration(configuration) -> ConfigurationChoice.Rejected(UsbDirectOpenResult.Failure.UAC3)
            else -> ConfigurationChoice.Selected(configuration)
        }
    }

    private fun startCompatibleAlt(
        connection: UsbDeviceConnection, configuration: UsbConfiguration, descriptors: UsbAudioDevice,
        request: StreamRequest, quirk: UsbQuirk?,
    ): UsbDirectOpenResult {
        val rate = request.rate
        val bits = request.bits
        val compatible = descriptors.directAlts(rate, request.channels, bits).mapNotNull { alt ->
            if (quirk?.forceAltSetting != null && alt.altSetting != quirk.forceAltSetting) return@mapNotNull null
            alt.streamConfig(connection.fileDescriptor, rate, request.highSpeed)?.let { alt to it }
        }
        if (compatible.isEmpty()) {
            // UAC1: las frecuencias están en los descriptores; si el formato existe a otra frecuencia, se ofrece.
            val usable = descriptors.alts.flatMap { it.declaredRates() }
                .filter { descriptors.directAlts(it, request.channels, bits).isNotEmpty() }
                .toSet()
            return if (usable.isNotEmpty()) UsbDirectOpenResult.RateUnsupported(usable) else UsbDirectOpenResult.Failure.UNSUPPORTED
        }
        var rejectedRate = false
        var acceptedRate = false
        val offered = sortedSetOf<Int>()
        val session = compatible.firstNotNullOfOrNull { (alt, config) ->
            openAlt(connection, configuration, alt) { transfer, closeUsb ->
                val clock = transfer.setRate(alt, rate)
                if (clock == null) {
                    rejectedRate = true
                    offered += transfer.clockRates(alt)
                    return@openAlt null
                }
                acceptedRate = true
                if (quirk != null && quirk.rateChangeDelayMs > 0) Thread.sleep(quirk.rateChangeDelayMs)
                val controls = if (quirk?.ignoreVolume == true) null else UsbFeatureControls.open(transfer, alt)
                Claimed(connection, configuration, descriptors, request, quirk, transfer, closeUsb, controls, alt.interfaceNumber)
                    .startStream(alt, config, UsbStreamFormat(rate, request.channels, bits), clock.verified)
            }
        }
        return when {
            session != null -> UsbDirectOpenResult.Started(session)
            rejectedRate && !acceptedRate -> UsbDirectOpenResult.RateUnsupported(offered - rate)
            else -> UsbDirectOpenResult.Failure.START
        }
    }

    /**
     * Lo que se conserva mientras la sesión tiene el DAC: conexión, configuración, interfaz de streaming reclamada,
     * transferencias de control y controles de volumen. Permite cambiar de formato sin soltar nada ([retune]).
     */
    @Suppress("LongParameterList")
    private inner class Claimed(
        private val connection: UsbDeviceConnection,
        private val configuration: UsbConfiguration,
        private val descriptors: UsbAudioDevice,
        private val request: StreamRequest,
        private val quirk: UsbQuirk?,
        private val transfer: UsbControlTransfer,
        private val closeUsb: () -> Unit,
        private val controls: UsbFeatureControls?,
        private val interfaceNumber: Int,
    ) : UsbRetuner {
        fun startStream(alt: StreamingAlt, config: IsoStreamConfig, format: UsbStreamFormat, verified: Boolean): UsbDirectSession? {
            val settings = config.copy(
                bufferMs = (request.bufferMs ?: config.bufferMs).let { minOf(it, quirk?.maxBufferMs ?: it) },
                feedbackBytes = quirk?.feedbackBytes ?: 0,
                containerBytes = alt.subslotBytes,
                hashValidBits = if (verifyHash) format.bits else 0,
            )
            return UsbDirectSession.start(factory, settings, alt, closeUsb, controls, verified, request.key, format, this)
        }

        /** O(a) en los ajustes alternativos. Solo en la misma interfaz de streaming (la que está reclamada). */
        override fun retune(rate: Int, channels: Int, bits: Int): UsbDirectOpenResult {
            val zero = configuration.interfaceAt(interfaceNumber, 0) ?: return UsbDirectOpenResult.Failure.START
            // Alt 0 primero: el DAC deja de esperar datos antes de cambiar el reloj.
            connection.setInterface(zero)
            if (quirk?.ignoreRates?.contains(rate) == true) return UsbDirectOpenResult.Failure.UNSUPPORTED
            val candidates = descriptors.directAlts(rate, channels, bits)
                .filter { it.interfaceNumber == interfaceNumber && (quirk?.forceAltSetting == null || it.altSetting == quirk.forceAltSetting) }
                .mapNotNull { alt -> alt.streamConfig(connection.fileDescriptor, rate, request.highSpeed)?.let { alt to it } }
            val offered = sortedSetOf<Int>()
            for ((alt, config) in candidates) {
                val setting = configuration.interfaceAt(interfaceNumber, alt.altSetting) ?: continue
                if (!connection.setInterface(setting)) continue
                val clock = transfer.setRate(alt, rate)
                if (clock == null) {
                    offered += transfer.clockRates(alt)
                    connection.setInterface(zero)
                    continue
                }
                if (quirk != null && quirk.rateChangeDelayMs > 0) Thread.sleep(quirk.rateChangeDelayMs)
                startStream(alt, config, UsbStreamFormat(rate, channels, bits), clock.verified)?.let { return UsbDirectOpenResult.Started(it) }
                connection.setInterface(zero)
            }
            return if (offered.isNotEmpty()) UsbDirectOpenResult.RateUnsupported(offered - rate) else UsbDirectOpenResult.Failure.START
        }
    }

    private fun openAlt(
        connection: UsbDeviceConnection, configuration: UsbConfiguration, alt: StreamingAlt,
        start: (UsbControlTransfer, () -> Unit) -> UsbDirectSession?,
    ): UsbDirectSession? {
        val zero = configuration.interfaceAt(alt.interfaceNumber, 0) ?: return null
        val setting = configuration.interfaceAt(alt.interfaceNumber, alt.altSetting) ?: return null
        val ac = alt.control?.interfaceNumber?.let { configuration.interfaceAt(it, 0) }
        val controlRequired = alt.version == UacVersion.UAC2
        if (!connection.claimInterface(zero, true)) return null
        var claimedControl: UsbInterface? = null
        var session: UsbDirectSession? = null
        val release = {
            cleanup("ajuste alternativo 0") { connection.setInterface(zero) }
            cleanup("interfaz de audio") { connection.releaseInterface(zero) }
            claimedControl?.let { cleanup("interfaz de control") { connection.releaseInterface(it) } }
        }
        try {
            if (ac != null && (controlRequired || alt.control?.feature != null) && connection.claimInterface(ac, true)) {
                claimedControl = ac
            }
            if ((controlRequired && claimedControl == null) || !connection.setInterface(setting)) return null
            val transfer = UsbControlTransfer { request, data ->
                if (request.type and RECIPIENT_MASK == INTERFACE_RECIPIENT && claimedControl == null) {
                    -1
                } else {
                    connection.controlTransfer(request.type, request.request, request.value, request.index, data, data.size, CONTROL_TIMEOUT_MS)
                }
            }
            session = start(transfer) {
                try {
                    release()
                } finally {
                    connection.close()
                }
            }
            return session
        } finally {
            if (session == null) release()
        }
    }

    private fun cleanup(operation: String, block: () -> Boolean) {
        if (!runCatching(block).getOrDefault(false)) Log.d(TAG, "No se pudo liberar: $operation")
    }

    private companion object {
        const val CONTROL_TIMEOUT_MS = 200
        const val RECIPIENT_MASK = 0x1f
        const val INTERFACE_RECIPIENT = 1
        const val TAG = "OndaraUsb"
    }
}

private fun UsbConfiguration.interfaceAt(number: Int, alt: Int): UsbInterface? =
    (0 until interfaceCount).asSequence().map(::getInterface).firstOrNull { it.id == number && it.alternateSetting == alt }

internal fun UsbDeviceConnection.activeConfiguration(device: UsbDevice): UsbConfiguration? {
    if (device.configurationCount == 1) return device.getConfiguration(0)
    val id = ByteArray(1)
    if (controlTransfer(STANDARD_DEVICE_IN, GET_CONFIGURATION, 0, 0, id, id.size, USB_PROBE_TIMEOUT_MS) != id.size) return null
    return (0 until device.configurationCount).asSequence().map(device::getConfiguration).firstOrNull { it.id == (id[0].toInt() and 0xff) }
}

/** Prioriza la velocidad negociada del bus y después contrasta los descriptores de velocidad. */
private fun linkSpeed(connection: UsbDeviceConnection, device: UsbDevice, raw: ByteArray, descriptors: UsbAudioDevice): Boolean? {
    val speed = sysfsSpeed(device)
    return when {
        speed == FULL_SPEED_MBPS -> false
        speed == HIGH_SPEED_MBPS -> true
        speed != null -> null
        raw.size >= DEVICE_DESCRIPTOR_SIZE && raw[USB_VERSION_HIGH_BYTE].toInt() == USB_1 -> false
        raw.size >= DEVICE_DESCRIPTOR_SIZE && raw[USB_VERSION_HIGH_BYTE].toInt() >= USB_3 -> null
        descriptors.alts.any { it.endpoint.extraTransactions > 0 || it.endpoint.maxPacketBytes > FS_MAX_PACKET_BYTES } -> true
        else -> descriptorSpeed(connection, descriptors)
    }
}

private fun descriptorSpeed(connection: UsbDeviceConnection, descriptors: UsbAudioDevice): Boolean? {
    val feedbackBytes = descriptors.alts.mapNotNull { it.feedback?.maxPacketBytes }.distinct().singleOrNull()
    if (feedbackBytes == HS_FEEDBACK_BYTES) return true
    val qualifier = ByteArray(DEVICE_QUALIFIER_BYTES)
    val bytes = connection.controlTransfer(
        STANDARD_DEVICE_IN, GET_DESCRIPTOR, DEVICE_QUALIFIER shl Byte.SIZE_BITS, 0, qualifier, qualifier.size, USB_PROBE_TIMEOUT_MS,
    )
    // Un dispositivo USB 2.0 que solo funciona en full-speed rechaza Device Qualifier con STALL.
    val fullSpeedProfile = descriptors.alts.isNotEmpty() && descriptors.alts.all { it.endpoint.interval == 1 }
    return false.takeIf { bytes < 0 && fullSpeedProfile }
}

/** Busca la velocidad del dispositivo por bus y dirección, O(d) sobre los dispositivos USB en sysfs. */
private fun sysfsSpeed(device: UsbDevice): Int? = runCatching {
    val parts = device.deviceName.split('/')
    val bus = parts.getOrNull(parts.lastIndex - 1)?.toIntOrNull() ?: return null
    val address = parts.last().toIntOrNull() ?: return null
    File("/sys/bus/usb/devices").listFiles().orEmpty().firstNotNullOfOrNull { path ->
        val busNumber = path.readUsbInt("busnum")
        val deviceNumber = path.readUsbInt("devnum")
        if (busNumber == bus && deviceNumber == address) path.readUsbInt("speed") else null
    }
}.getOrNull()

private fun File.readUsbInt(attribute: String): Int? =
    runCatching { resolve(attribute).readText().trim().toIntOrNull() }.getOrNull()

private const val STANDARD_DEVICE_IN = 0x80
private const val GET_DESCRIPTOR = 0x06
private const val GET_CONFIGURATION = 0x08
private const val DEVICE_QUALIFIER = 0x06
private const val DEVICE_QUALIFIER_BYTES = 10
private const val USB_PROBE_TIMEOUT_MS = 200
private const val DEVICE_DESCRIPTOR_SIZE = 18
private const val USB_VERSION_HIGH_BYTE = 3
private const val USB_1 = 1
private const val USB_3 = 3
private const val FULL_SPEED_MBPS = 12
private const val HIGH_SPEED_MBPS = 480
private const val HS_FEEDBACK_BYTES = 4

@Module
@InstallIn(SingletonComponent::class)
internal interface UsbDirectFactoryBinding {
    @BindsOptionalOf
    fun isoStreamFactory(): IsoStreamFactory
}
