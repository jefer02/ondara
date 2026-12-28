package app.ondara.tv

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import app.ondara.core.domain.perf.HardwareDecoder
import app.ondara.core.domain.perf.TvHardware
import app.ondara.core.domain.perf.VideoCodec

/**
 * Mide el televisor: memoria total y disponible, `isLowRamDevice`, núcleos, Android, refresco de la pantalla y los
 * decodificadores de vídeo **por hardware** (H.264, VP9, HEVC y AV1) con su resolución máxima y fotogramas a 1080p y
 * 720p. La parte de memoria es instantánea; `MediaCodecList` tarda decenas de ms y se pide aparte, en segundo plano.
 */
object TvDeviceProbe {

    fun memory(context: Context, refreshHz: Float): TvHardware {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        return TvHardware(
            totalRamBytes = info.totalMem,
            availableRamBytes = info.availMem,
            lowRam = am?.isLowRamDevice == true,
            cores = Runtime.getRuntime().availableProcessors(),
            sdk = Build.VERSION.SDK_INT,
            refreshHz = refreshHz,
            soc = soc(),
            model = listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" "),
        )
    }

    /** Recorre `MediaCodecList` una vez. O(c·t), c decodificadores y t tipos de cada uno. */
    fun decoders(): List<HardwareDecoder> {
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList() }.getOrDefault(emptyList())
        return infos.asSequence()
            .filter { !it.isEncoder && isHardware(it) }
            .flatMap { info ->
                VideoCodec.entries.asSequence().filter { codec -> info.supportedTypes.any { it.equals(codec.mime, true) } }
                    .mapNotNull { codec -> describe(info, codec) }
            }
            .toList()
    }

    private fun describe(info: MediaCodecInfo, codec: VideoCodec): HardwareDecoder? = runCatching {
        val video = info.getCapabilitiesForType(codec.mime).videoCapabilities ?: return null
        fun fps(width: Int, height: Int): Int =
            if (video.isSizeSupported(width, height)) video.getSupportedFrameRatesFor(width, height).upper.toInt() else 0
        HardwareDecoder(
            codec = codec,
            name = info.name,
            maxWidth = video.supportedWidths.upper,
            maxHeight = video.supportedHeights.upper,
            fps1080 = fps(1920, 1080),
            fps720 = fps(1280, 720),
        )
    }.getOrNull()

    /** API 29+: lo declara el sistema. Antes, los decodificadores software de AOSP llevan prefijo fijo. */
    private fun isHardware(info: MediaCodecInfo): Boolean = if (Build.VERSION.SDK_INT >= 29) {
        info.isHardwareAccelerated && !info.isSoftwareOnly
    } else {
        val name = info.name.lowercase()
        !name.startsWith("omx.google.") && !name.startsWith("c2.android.") && !name.contains(".sw.")
    }

    private fun soc(): String {
        val parts = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Build.SOC_MANUFACTURER)
                add(Build.SOC_MODEL)
            }
            if (isEmpty() || all { it.isBlank() || it == Build.UNKNOWN }) add(Build.HARDWARE)
        }
        return parts.filter { it.isNotBlank() && it != Build.UNKNOWN }.joinToString(" ")
    }
}
