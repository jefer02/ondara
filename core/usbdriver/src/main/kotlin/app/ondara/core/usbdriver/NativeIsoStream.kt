package app.ondara.core.usbdriver

import app.ondara.core.usbaudio.IsoStream
import app.ondara.core.usbaudio.IsoStreamConfig
import app.ondara.core.usbaudio.IsoStreamStats
import java.nio.ByteBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Transporta PCM a usbfs. La conexión debe dedicarse a este flujo mientras esté activo. */
class NativeIsoStream internal constructor(
    private val urbCount: Int,
    private val urbDurationMs: Int,
    loadLibrary: () -> Unit,
) : IsoStream {
    constructor(urbCount: Int = 8, urbDurationMs: Int = 2) : this(urbCount, urbDurationMs, ::loadUsbDriver)

    // Protege el handle durante cada llamada JNI. El hilo nativo no toma este cerrojo.
    private val lock = ReentrantLock()
    private var handle = 0L
    private var startError: String? = null
    private val libraryError by lazy {
        try {
            loadLibrary()
            null
        } catch (error: UnsatisfiedLinkError) {
            error.message ?: "No se pudo cargar ondara_usbdriver"
        }
    }

    override fun start(config: IsoStreamConfig): Boolean = lock.withLock {
        if (handle != 0L) return false
        startError = libraryError ?: try {
            open(config)
        } catch (error: UnsatisfiedLinkError) {
            error.message ?: "No se encontró el punto de entrada JNI de ondara_usbdriver"
        }
        startError == null
    }

    private fun open(config: IsoStreamConfig): String? {
        val stream = NativeUsb.create(
            config.fd, config.endpoint, config.maxPacketBytes, config.highSpeed, config.interval,
            config.sampleRateHz, config.frameBytes, config.feedbackEndpoint ?: 0, config.feedbackInterval, config.bufferMs,
            config.feedbackBytes, config.containerBytes, config.hashValidBits,
        )
        if (stream == 0L) return "No se pudo reservar el flujo USB"
        try {
            val errno = NativeUsb.start(stream, urbCount, urbDurationMs)
            if (errno != 0) return "Inicio del flujo USB: errno=$errno"
            handle = stream
            return null
        } finally {
            if (handle == 0L) NativeUsb.close(stream)
        }
    }

    /** Copia O(n) bytes y devuelve 0 si una operación de control tiene ocupado el handle. */
    override fun write(data: ByteBuffer): Int {
        if (!data.isDirect || !data.hasRemaining() || !lock.tryLock()) return 0
        try {
            if (handle == 0L) return 0
            val position = data.position()
            val written = NativeUsb.write(handle, data, position, data.remaining())
            data.position(position + written)
            return written
        } finally {
            lock.unlock()
        }
    }

    override fun bufferedBytes(): Int = lock.withLock { if (handle == 0L) 0 else NativeUsb.bufferedBytes(handle) }

    override fun playedFrames(): Long = lock.withLock { if (handle == 0L) 0L else NativeUsb.playedFrames(handle) }

    override fun pause() = setPaused(true)

    override fun resume() = setPaused(false)

    private fun setPaused(paused: Boolean) = lock.withLock {
        if (handle != 0L) NativeUsb.setPaused(handle, paused)
    }

    override fun flush() = lock.withLock {
        if (handle != 0L) NativeUsb.flush(handle)
    }

    override fun requestCheckpoint(frames: Long) = lock.withLock {
        if (handle != 0L) NativeUsb.requestCheckpoint(handle, frames)
    }

    override fun stats(): IsoStreamStats = lock.withLock {
        if (handle == 0L) return IsoStreamStats()
        val stats = NativeUsb.stats(handle)
        IsoStreamStats(
            underruns = stats[0], feedbackRate16 = stats[1], urbErrors = stats[2],
            bufferedBytes = stats[3].toInt(), capacityBytes = stats[4].toInt(),
            clockDriftPpm = Double.fromBits(stats[5]), audioThreadLoad = Double.fromBits(stats[6]),
            feedbackRejected = stats[7], hashValue = stats[8], hashedFrames = stats[9],
            checkpointFrames = stats[10], checkpointHash = stats[11],
        )
    }

    override fun isFailed(): Boolean = lastError() != null

    /** Devuelve el fallo de inicio o el errno que detuvo el flujo, si lo hay. */
    fun lastError(): String? = lock.withLock {
        startError ?: if (handle == 0L) null else NativeUsb.error(handle).takeIf { it != 0 }?.let {
            "Flujo USB detenido: errno=$it"
        }
    }

    override fun close() = lock.withLock {
        if (handle != 0L) {
            NativeUsb.close(handle)
            handle = 0L
        }
    }
}

private fun loadUsbDriver() = System.loadLibrary("ondara_usbdriver")
