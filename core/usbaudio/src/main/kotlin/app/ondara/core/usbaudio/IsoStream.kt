package app.ondara.core.usbaudio

import java.nio.ByteBuffer

/**
 * Contrato del motor isócrono del controlador USB propio (v6 `usb-driver-propio`).
 *
 * La parte Kotlin (elección de alt setting, frecuencia, volumen del DAC, `AudioSink` de Media3) programa contra esta
 * interfaz; la implementación real es nativa (`:core:usbdriver`, usbfs + JNI) y en los tests se usa un doble.
 *
 * El motor solo transporta PCM ya en el formato exacto del DAC (frecuencia, canales y tamaño de muestra del alt
 * setting elegido): no convierte, no mezcla, no re-muestrea ni aplica volumen. Así lo que se escribe es lo que llega
 * al DAC, bit a bit.
 */
interface IsoStream : AutoCloseable {
    /**
     * Arranca el envío isócrono. La interfaz ya debe estar reclamada y con su alt setting activo (lo hace la parte
     * Kotlin con `UsbDeviceConnection`); el motor solo usa el descriptor de archivo para enviar URB.
     * @return `false` si el sistema rechaza el envío (se vuelve a la salida de Android).
     */
    fun start(config: IsoStreamConfig): Boolean

    /**
     * Copia PCM al búfer circular sin bloquear. [data] es un `ByteBuffer` directo; se consumen como mucho
     * `data.remaining()` bytes, siempre múltiplos de `frameBytes`, y se avanza su posición.
     * @return bytes aceptados (0 si el búfer está lleno).
     */
    fun write(data: ByteBuffer): Int

    /** Bytes en el búfer circular pendientes de enviar. */
    fun bufferedBytes(): Int

    /** Fotogramas de PCM entregados al bus desde [start] o [flush], sin contar el silencio insertado por el motor. */
    fun playedFrames(): Long

    /** Deja de consumir el búfer y envía silencio digital (cero) para no desincronizar el DAC. */
    fun pause()

    fun resume()

    /** Vacía el búfer circular y reinicia [playedFrames] (salto o cambio de pista). */
    fun flush()

    /** Indica un fallo terminal del envío. Los errores recuperables se reflejan en [stats]. */
    fun isFailed(): Boolean = false

    fun hashValue(): Long = stats().hashValue

    /**
     * Pide al motor el hash exacto de los primeros [frames] fotogramas que salgan por USB. El resultado aparece en
     * [IsoStreamStats.checkpointFrames]/[IsoStreamStats.checkpointHash] cuando ese fotograma sale. Uno a la vez: un
     * nuevo pedido reemplaza al pendiente.
     */
    fun requestCheckpoint(frames: Long) = Unit

    fun hashedFrames(): Long = stats().hashedFrames

    fun stats(): IsoStreamStats

    /** Detiene el envío, espera a las URB en vuelo y libera los recursos nativos. Idempotente. */
    override fun close()
}

/**
 * Parámetros del flujo isócrono, sacados de los descriptores UAC ([UacDescriptors]) y del alt setting elegido.
 *
 * @param fd descriptor de archivo de `UsbDeviceConnection.getFileDescriptor()` (no se cierra aquí).
 * @param endpoint dirección del endpoint de salida isócrono (bit 7 = 0).
 * @param maxPacketBytes `wMaxPacketSize` efectivo (en high-speed incluye las transacciones adicionales).
 * @param interval `bInterval` del endpoint (ver [IsoPacketizer]).
 * @param frameBytes canales × tamaño de submuestra en bytes.
 * @param feedbackEndpoint endpoint de realimentación asíncrona (bit 7 = 1) o `null` (adaptativo/síncrono o implícita).
 * @param bufferMs latencia objetivo del búfer circular.
 */
data class IsoStreamConfig(
    val fd: Int,
    val endpoint: Int,
    val maxPacketBytes: Int,
    val highSpeed: Boolean,
    val interval: Int,
    val sampleRateHz: Int,
    val frameBytes: Int,
    val feedbackEndpoint: Int? = null,
    val feedbackInterval: Int = 1,
    val bufferMs: Int = DEFAULT_BUFFER_MS,
    /** Cero permite detectar automáticamente 10.14 o 16.16. */
    val feedbackBytes: Int = 0,
    /** Ancho de una muestra del DAC, necesario para el hash. */
    val containerBytes: Int = 0,
    /** Bits de la fuente antes del relleno. Cero desactiva el diagnóstico. */
    val hashValidBits: Int = 0,
) {
    companion object {
        const val DEFAULT_BUFFER_MS = 200
    }
}

/**
 * Diagnóstico del motor.
 * @param underruns paquetes rellenados con silencio porque el búfer estaba vacío.
 * @param feedbackRate16 último ritmo de realimentación en 16.16 fotogramas por paquete (0 sin realimentación).
 * @param urbErrors URB devueltas con error por el kernel.
 */
data class IsoStreamStats(
    val underruns: Long = 0,
    val feedbackRate16: Long = 0,
    val urbErrors: Long = 0,
    val bufferedBytes: Int = 0,
    val capacityBytes: Int = 0,
    val clockDriftPpm: Double = 0.0,
    val audioThreadLoad: Double = 0.0,
    val feedbackRejected: Long = 0,
    val hashValue: Long = 0,
    val hashedFrames: Long = 0,
    /** Último punto de control cumplido ([IsoStream.requestCheckpoint]): fotograma exacto y su hash. */
    val checkpointFrames: Long = 0,
    val checkpointHash: Long = 0,
)
