package app.ondara.core.domain.perf

import app.ondara.core.model.PerformanceTier
import kotlin.math.roundToInt

/**
 * Perfil de rendimiento propio de la TV (Ondara TV, fase 1). La detección del teléfono ([initialTier]) trata como gama
 * baja todo equipo con 4 núcleos o menos de ~4,4 GB y pone en MINIMAL los de 2 GB: casi cualquier televisor caería
 * ahí. Este perfil decide con lo que de verdad limita a un televisor: la memoria, la prueba oculta de animación y los
 * tirones reales. Todo es puro y O(1) salvo donde se indica, y el teléfono no lo usa.
 */
enum class TvVisualMode {
    /** Lo decide el televisor: perfil de hardware + prueba + tirones medidos. */
    AUTO,
    HIGH,
    MEDIUM,
    LOW,
    ;

    /** Nivel fijo de los modos manuales; `null` en [AUTO]. */
    val fixedTier: PerformanceTier?
        get() = when (this) {
            AUTO -> null
            HIGH -> PerformanceTier.FULL
            MEDIUM -> PerformanceTier.LIGHT
            LOW -> PerformanceTier.MINIMAL
        }

    companion object {
        fun from(value: String?): TvVisualMode = entries.firstOrNull { it.name == value } ?: AUTO
    }
}

/** Códecs de vídeo que interesan para los vídeos musicales (YouTube sirve H.264, VP9 y AV1; HEVC casi nunca). */
enum class VideoCodec(val mime: String) {
    H264("video/avc"),
    VP9("video/x-vnd.on2.vp9"),
    HEVC("video/hevc"),
    AV1("video/av01"),
}

/**
 * Un decodificador **por hardware** medido con `MediaCodecList`: la mayor resolución que admite y los fotogramas por
 * segundo que soporta a 1080p y a 720p (0 si no llega a ese tamaño).
 */
data class HardwareDecoder(
    val codec: VideoCodec,
    val name: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val fps1080: Int,
    val fps720: Int,
)

/** Lo que se mide del televisor. `0` o `-1` significan "desconocido" y nunca empeoran la clasificación solos. */
data class TvHardware(
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowRam: Boolean,
    val cores: Int,
    val sdk: Int,
    val refreshHz: Float,
    val decoders: List<HardwareDecoder> = emptyList(),
    val soc: String = "",
    val model: String = "",
)

/** Resultado de la prueba corta y oculta del primer inicio (animación + desenfoque). */
data class TvProbe(val frames: Int, val slowFrames: Int) {
    /** % de fotogramas que tardaron más de 1,5 refrescos. */
    val slowPercent: Float get() = if (frames == 0) -1f else 100f * slowFrames / frames
}

/** Tamaños de memoria con que se venden los televisores, en GB. */
private val MARKETED_RAM_GB = floatArrayOf(0.5f, 1f, 1.5f, 2f, 3f, 4f, 6f, 8f, 12f, 16f)

private const val GIB = 1024f * 1024f * 1024f

/**
 * Memoria "de catálogo" a partir de la que reporta el sistema. `totalMem` no incluye el núcleo ni las reservas de vídeo
 * del televisor, que se llevan cientos de MB: un equipo de 2 GB reporta 1,4–1,8 GB y uno de 3 GB, 2,5–2,8 GB. Sin
 * este paso los umbrales de la tabla (2,7 y 1,4 GB) clasificarían mal a casi todos. Se toma el menor tamaño de
 * catálogo que cubre la cifra reportada. O(k), k = 10.
 */
fun nominalRamGb(totalRamBytes: Long): Float {
    if (totalRamBytes <= 0L) return 0f
    val reported = totalRamBytes / GIB
    return MARKETED_RAM_GB.firstOrNull { reported <= it + RAM_SLACK_GB } ?: reported
}

/** Una milésima de margen para cifras que coinciden justo con el tamaño de catálogo. */
private const val RAM_SLACK_GB = 0.001f

/** Umbrales de la tabla del encargo, aplicados a la memoria de catálogo. */
const val TV_FULL_RAM_GB = 2.7f
const val TV_LIGHT_RAM_GB = 1.4f

/** Por encima de este % de fotogramas lentos la prueba "tiene tirones" y el televisor va al nivel bajo. */
const val TV_PROBE_JANK_PERCENT = 20f

/** Entre este % y [TV_PROBE_JANK_PERCENT] la prueba fue justa: como mucho nivel medio. */
const val TV_PROBE_BORDERLINE_PERCENT = 8f

/**
 * Techo del televisor por hardware y prueba. Sin prueba todavía ([probeSlowPercent] < 0) un equipo con memoria para el
 * nivel alto arranca en medio hasta medirla: es preferible empezar sobrio a dar un tirón en la primera impresión.
 *
 * | Nivel | Cuándo |
 * |---|---|
 * | FULL | memoria ≥ 2,7 GB y prueba sin tirones (≤ 8 %) |
 * | LIGHT | memoria entre 1,4 y 2,7 GB, o prueba justa (8–20 %), o prueba pendiente |
 * | MINIMAL | memoria < 1,4 GB, `isLowRamDevice` o prueba con tirones (> 20 %) |
 */
fun tvCeiling(hardware: TvHardware, probeSlowPercent: Float): PerformanceTier {
    val ram = nominalRamGb(hardware.totalRamBytes)
    return when {
        hardware.lowRam -> PerformanceTier.MINIMAL
        ram in 0.001f..<TV_LIGHT_RAM_GB -> PerformanceTier.MINIMAL
        probeSlowPercent > TV_PROBE_JANK_PERCENT -> PerformanceTier.MINIMAL
        ram in 0.001f..<TV_FULL_RAM_GB -> PerformanceTier.LIGHT
        probeSlowPercent < 0f || probeSlowPercent > TV_PROBE_BORDERLINE_PERCENT -> PerformanceTier.LIGHT
        else -> PerformanceTier.FULL
    }
}

/**
 * Nivel de arranque en Automático. Tras una sesión estable (< 5 % de tirones) prueba **un** escalón más, nunca por
 * encima del techo; si la anterior tuvo tirones se queda donde terminó. Así solo sube entre sesiones, no dentro de una.
 */
fun tvInitialTier(hardware: TvHardware, previous: SessionPerformance?, probeSlowPercent: Float): PerformanceTier {
    val ceiling = tvCeiling(hardware, probeSlowPercent)
    if (previous == null) return ceiling
    val candidate = if (previous.jankPercent in 0f..<STABLE_SESSION_JANK) previous.tier.higher() else previous.tier
    return maxOf(ceiling, candidate)
}

private const val STABLE_SESSION_JANK = 5f

/** Adaptador para [GovernorPolicy]: misma ventana de tirones que el teléfono, arranque de TV. */
fun tvTierStart(hardware: TvHardware) = TierStart { _, previous, probe -> tvInitialTier(hardware, previous, probe) }

/** Perfil del gobernador común a partir del de TV: "gama baja" reacciona con una sola ventana de tirones graves. */
fun TvHardware.governorProfile(refreshHz: Float = this.refreshHz) = HardwareProfile(
    ramBytes = totalRamBytes,
    lowRam = lowRam,
    cores = cores,
    mediaClass = 0,
    refreshHz = refreshHz,
    lowEnd = lowRam || nominalRamGb(totalRamBytes) in 0.001f..2f,
)

/**
 * Efectos que permite cada nivel en la TV. Con vídeo a pantalla completa todo se apaga ([videoPlaying]); con
 * "reducir animaciones" se conservan foco y opacidad, sin movimiento continuo.
 */
data class TvEffects(
    val animatedBackground: Boolean,
    val liveBlur: Boolean,
    val focusGlow: Boolean,
    val sharedTransition: Boolean,
    val backgroundClip: Boolean,
    /** Fondo teñido por la portada (degradado fijo); en MINIMAL, sólido. */
    val artworkTint: Boolean,
    /** Duración de la animación de foco en ms (0 = instantánea). */
    val focusMs: Int,
    /** Duración del cambio de pantalla en ms (0 = corte). */
    val screenMs: Int,
    /** Fracción de la memoria de la app para portadas en caché. */
    val imageCacheFraction: Double,
)

fun tvEffects(
    tier: PerformanceTier,
    reducedMotion: Boolean = false,
    videoPlaying: Boolean = false,
    clipHardware: Boolean = true,
): TvEffects {
    val full = tier == PerformanceTier.FULL && !videoPlaying
    val light = tier == PerformanceTier.LIGHT && !videoPlaying
    val moving = !reducedMotion && !videoPlaying
    return TvEffects(
        animatedBackground = full && moving,
        liveBlur = full,
        focusGlow = full,
        sharedTransition = full && moving,
        backgroundClip = (full || light) && clipHardware && moving,
        artworkTint = (full || light),
        focusMs = tvDuration(tier, reducedMotion, FOCUS_MS, FOCUS_MS_MIN),
        screenMs = tvDuration(tier, reducedMotion, SCREEN_MS, SCREEN_MS_MIN),
        imageCacheFraction = tier.tvImageCacheFraction,
    )
}

private fun tvDuration(tier: PerformanceTier, reducedMotion: Boolean, normal: Int, minimal: Int) = when {
    reducedMotion -> 0
    tier == PerformanceTier.MINIMAL -> minimal
    else -> normal
}

/** Fracción de la memoria de la app reservada a portadas en caché según el nivel. */
val PerformanceTier.tvImageCacheFraction: Double
    get() = when (this) {
        PerformanceTier.FULL -> 0.20
        PerformanceTier.LIGHT -> 0.12
        PerformanceTier.MINIMAL -> 0.07
    }

const val FOCUS_MS = 160
const val FOCUS_MS_MIN = 120
const val SCREEN_MS = 300
const val SCREEN_MS_MIN = 250

/** Lo mejor que puede decodificar por hardware para los vídeos musicales (fase 3). */
data class TvVideoCeiling(val codecs: List<VideoCodec>, val maxHeight: Int, val maxFps: Int) {
    val canPlayVideo: Boolean get() = codecs.isNotEmpty()
}

/**
 * Hasta 1080p (no se prometen 4K). Orden de preferencia AV1 → VP9 → H.264 (menos datos con la misma calidad), solo con
 * decodificador por hardware. Si ninguno llega a 1080p se baja a 720p y, si tampoco, a 480p. O(d).
 */
fun tvVideoCeiling(decoders: List<HardwareDecoder>): TvVideoCeiling {
    val usable = decoders.filter { it.codec != VideoCodec.HEVC && it.maxHeight >= MIN_VIDEO_HEIGHT }
    if (usable.isEmpty()) return TvVideoCeiling(emptyList(), 0, 0)
    val fullHd = usable.filter { it.maxHeight >= 1080 && it.fps1080 >= MIN_VIDEO_FPS }
    val hd = usable.filter { it.maxHeight >= 720 && it.fps720 >= MIN_VIDEO_FPS }
    val (chosen, height) = when {
        fullHd.isNotEmpty() -> fullHd to 1080
        hd.isNotEmpty() -> hd to 720
        else -> usable to MIN_VIDEO_HEIGHT
    }
    val order = listOf(VideoCodec.AV1, VideoCodec.VP9, VideoCodec.H264)
    val codecs = order.filter { codec -> chosen.any { it.codec == codec } }
    val fps = chosen.maxOf {
        when (height) {
            1080 -> it.fps1080
            720 -> it.fps720
            else -> maxOf(it.fps720, MIN_VIDEO_FPS)
        }
    }.coerceAtMost(MAX_VIDEO_FPS)
    return TvVideoCeiling(codecs, height, fps)
}

private const val MIN_VIDEO_HEIGHT = 480
private const val MIN_VIDEO_FPS = 24
private const val MAX_VIDEO_FPS = 60

/** "1,5 GB", "3 GB": para Ajustes. */
fun formatRamGb(gb: Float): String =
    if (gb == gb.roundToInt().toFloat()) "${gb.roundToInt()} GB" else "${"%.1f".format(gb).replace('.', ',')} GB"
