// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/setup/onboarding/BlurCapability.kt (veredicto y FrameProbeRecorder).
package app.ondara.core.ui.perf

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * Sonda de desenfoque del onboarding (v8): mide fotogramas reales mientras se dibuja una animación con blur y
 * decide si conviene sugerir «Desactivar desenfoque». La decisión ([decide]) es pura y se prueba en la JVM.
 */
object BlurProbe {

    enum class Verdict { FINE, LAGGY, NOT_APPLICABLE }

    /** Tiempos medidos: [slowFrames] son intervalos de más de 1,5 refrescos. */
    data class Probe(val frames: Int, val slowFrames: Int, val averageFrameMs: Float, val refreshHz: Float) {
        val slowRatio: Float get() = if (frames == 0) 0f else slowFrames.toFloat() / frames
        val slowPercent: Int get() = (slowRatio * 100).toInt()
    }

    /** [summary] se muestra tal cual: «Medido: <SoC> · <N>% fotogramas lentos a <Hz> Hz». */
    data class Result(val verdict: Verdict, val summary: String)

    /** Lo que se sabe del equipo; [soc] en minúsculas (fabricante, modelo, hardware y placa). */
    data class Device(val sdk: Int, val soc: String, val socLabel: String, val lowRam: Boolean, val refreshHz: Float)

    /** Chips que tartamudean con el vidrio (lista de Mochy). */
    private val knownLaggy = listOf("mt6781")

    /** Chips que van bien aunque la medición quede al límite (lista de Mochy). */
    private val knownFine = listOf("mt6789", "t606", "ums9230", "sc9863")

    /** Más de esta fracción de fotogramas lentos se lee como tirones. */
    private const val SLOW_RATIO_LIMIT = 0.2f

    /** O un fotograma medio que tarda esta proporción de un refresco. */
    private const val AVERAGE_LIMIT = 1.3f

    /** Menos fotogramas que esto no son una medición válida. */
    private const val MIN_FRAMES = 20

    /** Con un recorrido así de malo ni un chip «conocido bueno» se libra. */
    private const val TERRIBLE_RATIO = 0.5f

    /** O(1). Antes de Android 12 Ondara no usa blur real, así que no hay nada que desactivar. */
    fun decide(device: Device, probe: Probe?): Result {
        val hz = probe?.refreshHz ?: device.refreshHz
        val timing = probe?.let { "${it.slowPercent}% fotogramas lentos a ${hz.toInt()} Hz" } ?: "${hz.toInt()} Hz"
        val summary = "Medido: ${device.socLabel} · $timing"
        return when {
            device.sdk < Build.VERSION_CODES.S ->
                Result(Verdict.NOT_APPLICABLE, "Este teléfono no usa desenfoque real (necesita Android 12)")
            device.lowRam -> Result(Verdict.LAGGY, "Medido: ${device.socLabel} · poca memoria")
            knownLaggy.any { it in device.soc } -> Result(Verdict.LAGGY, summary)
            knownFine.any { it in device.soc } ->
                Result(if (probe != null && probe.slowRatio > TERRIBLE_RATIO) Verdict.LAGGY else Verdict.FINE, summary)
            probe != null && probe.frames >= MIN_FRAMES && (
                probe.slowRatio > SLOW_RATIO_LIMIT || probe.averageFrameMs > 1000f / probe.refreshHz * AVERAGE_LIMIT
                ) -> Result(Verdict.LAGGY, summary)
            else -> Result(Verdict.FINE, summary)
        }
    }

    fun device(context: Context): Device {
        val parts = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Build.SOC_MANUFACTURER)
                add(Build.SOC_MODEL)
            }
            add(Build.HARDWARE)
            add(Build.BOARD)
        }.filter { it.isNotBlank() && it != Build.UNKNOWN }
        val label = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Build.SOC_MODEL.isNotBlank() &&
            Build.SOC_MODEL != Build.UNKNOWN
        ) {
            listOf(Build.SOC_MANUFACTURER, Build.SOC_MODEL).filter { it.isNotBlank() && it != Build.UNKNOWN }.joinToString(" ")
        } else {
            Build.HARDWARE.ifBlank { Build.MODEL }
        }
        val lowRam = (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.isLowRamDevice == true
        return Device(Build.VERSION.SDK_INT, parts.joinToString(" ").lowercase(Locale.ROOT), label, lowRam, refreshRate(context))
    }

    fun refreshRate(context: Context): Float {
        val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { context.display }.getOrNull()
        } else {
            @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.defaultDisplay
        }
        return display?.refreshRate?.takeIf { it >= MIN_HZ } ?: DEFAULT_HZ
    }

    private const val MIN_HZ = 30f
    private const val DEFAULT_HZ = 60f
}

/**
 * Acumula intervalos entre fotogramas. Los primeros 400 ms (composición, decodificación, compilación de shaders)
 * se descartan. O(1) por fotograma.
 */
class FrameProbeRecorder(private val refreshHz: Float) {
    private var last = 0L
    private var started = 0L
    private var frames = 0
    private var slow = 0
    private var totalNanos = 0L

    fun onFrame(nanos: Long) {
        if (started == 0L) started = nanos
        if (nanos - started < WARMUP_NANOS) {
            last = nanos
            return
        }
        if (last != 0L && last - started >= WARMUP_NANOS) {
            val interval = nanos - last
            frames++
            totalNanos += interval
            if (interval > NANOS_PER_SECOND / refreshHz * SLOW_FACTOR) slow++
        }
        last = nanos
    }

    fun result(): BlurProbe.Probe = BlurProbe.Probe(
        frames = frames,
        slowFrames = slow,
        averageFrameMs = if (frames == 0) 0f else totalNanos.toFloat() / frames / NANOS_PER_MS,
        refreshHz = refreshHz,
    )

    private companion object {
        const val WARMUP_NANOS = 400_000_000L
        const val NANOS_PER_SECOND = 1_000_000_000f
        const val NANOS_PER_MS = 1_000_000f
        const val SLOW_FACTOR = 1.5f
    }
}

/**
 * Mide fotogramas durante [durationMs] mientras la pantalla que lo llama dibuja su animación con blur, y entrega la
 * decisión una sola vez. Colócalo en una pantalla que esté animando (la bienvenida con la tarjeta en movimiento).
 */
@Composable
fun BlurProbeEffect(durationMs: Long = 2_500, onResult: (BlurProbe.Probe, BlurProbe.Result) -> Unit) {
    val context = LocalContext.current
    val currentOnResult by rememberUpdatedState(onResult)
    LaunchedEffect(Unit) {
        val device = BlurProbe.device(context)
        val recorder = FrameProbeRecorder(device.refreshHz)
        val end = withFrameNanos { it } + durationMs * 1_000_000L
        while (true) {
            val now = withFrameNanos { it }
            recorder.onFrame(now)
            if (now >= end) break
        }
        val probe = recorder.result()
        currentOnResult(probe, BlurProbe.decide(device, probe))
    }
}
