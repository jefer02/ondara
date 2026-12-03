package app.ondara.playback

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.os.Build
import app.ondara.core.model.BudgetSoc
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector

/**
 * Capacidades de decodificación de vídeo por hardware (v6 `ligero-video`). Se consultan una vez por proceso:
 * `MediaCodecList` tarda decenas de ms y no cambia en caliente.
 */
internal object HardwareVideo {
    /** AVC es el códec que el resolutor prefiere (`codecRank`); es la referencia de "hay hardware". */
    private const val REFERENCE_MIME = "video/avc"
    private const val LOW_END_RAM = 4L * 1024 * 1024 * 1024
    private const val LOW_END_CORES = 4

    data class Caps(val hasDecoder: Boolean, val canDo720: Boolean)

    @Volatile private var cached: Caps? = null

    fun caps(): Caps = cached ?: probe().also { cached = it }

    /**
     * Gama baja (clips a 480p en LIGHT): *low RAM*, ≤ 4 GB, ≤ 4 núcleos, Android ≤ 9 o un SoC económico (Helio,
     * Unisoc…), los mismos criterios básicos que `DevicePerformance` de la UI. O(1).
     */
    fun lowEnd(context: Context): Boolean {
        val activity = context.getSystemService(ActivityManager::class.java) ?: return false
        val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
        return activity.isLowRamDevice || memory.totalMem <= LOW_END_RAM ||
            Runtime.getRuntime().availableProcessors() <= LOW_END_CORES || Build.VERSION.SDK_INT <= Build.VERSION_CODES.P ||
            BudgetSoc.matches(listOfNotNull(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null,
                Build.HARDWARE, Build.BOARD).joinToString(" "))
    }

    private fun probe(): Caps {
        val decoders = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList() }.getOrDefault(emptyList())
            .filter { !it.isEncoder && isHardware(it) && REFERENCE_MIME in it.supportedTypes.map(String::lowercase) }
        val hd = decoders.any { info ->
            runCatching {
                info.getCapabilitiesForType(REFERENCE_MIME).videoCapabilities?.areSizeAndRateSupported(1280, 720, 30.0) == true
            }.getOrDefault(false)
        }
        return Caps(decoders.isNotEmpty(), hd)
    }

    /** API 29+: lo declara el sistema. Antes, los decodificadores software de AOSP llevan prefijo fijo. O(1). */
    fun isHardware(info: MediaCodecInfo): Boolean = if (Build.VERSION.SDK_INT >= 29) {
        info.isHardwareAccelerated && !info.isSoftwareOnly
    } else {
        isHardwareName(info.name)
    }

    fun isHardwareName(name: String): Boolean {
        val lower = name.lowercase()
        return !lower.startsWith("omx.google.") && !lower.startsWith("c2.android.") && !lower.contains(".sw.")
    }

    /**
     * Selector de Media3 que deja solo decodificadores de vídeo por hardware. Si no queda ninguno, ExoPlayer falla
     * con "decoder not found" y el controlador vuelve a la portada estática. El audio no se filtra.
     */
    @OptIn(UnstableApi::class)
    val hardwareOnlySelector = MediaCodecSelector { mime, secure, tunneling ->
        val all = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling)
        if (!mime.startsWith("video/")) all else all.filter { it.hardwareAccelerated && !it.softwareOnly }
    }
}
