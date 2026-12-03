package app.ondara.core.usbaudio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Excepciones documentadas para un modelo concreto de DAC. */
@Serializable
data class UsbQuirk(
    val vid: String,
    val pid: String,
    val name: String,
    val rateChangeDelayMs: Long = 0,
    val feedbackBytes: Int? = null,
    val ignoreVolume: Boolean = false,
    val ignoreRates: Set<Int> = emptySet(),
    val forceAltSetting: Int? = null,
    val maxBufferMs: Int? = null,
    val note: String,
)

class UsbQuirks private constructor(private val devices: Map<Pair<Int, Int>, UsbQuirk>) {
    operator fun get(vid: Int, pid: Int) = devices[vid to pid]

    companion object {
        val bundled by lazy {
            val stream = checkNotNull(UsbQuirks::class.java.getResourceAsStream("/usb_quirks.json"))
            stream.bufferedReader().use { parse(it.readText()) }
        }

        /** Indexa por VID:PID en O(n) sobre el recurso. Las búsquedas posteriores son O(1) de media. */
        fun parse(json: String): UsbQuirks {
            fun hex(text: String) = text.lowercase().removePrefix("0x").toInt(16).also { require(it in 0..0xffff) }
            val entries = Json.decodeFromString<List<UsbQuirk>>(json)
            val devices = entries.associateBy {
                require(it.rateChangeDelayMs >= 0 && (it.feedbackBytes == null || it.feedbackBytes in 3..4))
                require(it.maxBufferMs == null || it.maxBufferMs > 0)
                require(it.forceAltSetting == null || it.forceAltSetting in 1..255)
                hex(it.vid) to hex(it.pid)
            }
            require(entries.size == devices.size)
            return UsbQuirks(devices)
        }
    }
}
