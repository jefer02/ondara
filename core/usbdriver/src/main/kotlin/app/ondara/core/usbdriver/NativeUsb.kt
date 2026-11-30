package app.ondara.core.usbdriver

import java.nio.ByteBuffer

internal object NativeUsb {
    // Los parámetros primitivos mantienen el descriptor y formato independientes del ABI de IsoStreamConfig.
    @Suppress("LongParameterList")
    external fun create(
        fd: Int,
        endpoint: Int,
        maxPacketBytes: Int,
        highSpeed: Boolean,
        interval: Int,
        sampleRateHz: Int,
        frameBytes: Int,
        feedbackEndpoint: Int,
        feedbackInterval: Int,
        bufferMs: Int,
        feedbackBytes: Int,
        containerBytes: Int,
        hashValidBits: Int,
    ): Long

    external fun start(handle: Long, urbCount: Int, urbDurationMs: Int): Int

    external fun requestCheckpoint(handle: Long, frames: Long)
    external fun write(handle: Long, data: ByteBuffer, position: Int, remaining: Int): Int
    external fun bufferedBytes(handle: Long): Int
    external fun playedFrames(handle: Long): Long
    external fun setPaused(handle: Long, paused: Boolean)
    external fun flush(handle: Long)
    external fun stats(handle: Long): LongArray
    external fun error(handle: Long): Int
    external fun close(handle: Long)
}
