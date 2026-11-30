package app.ondara.core.designsystem.theme

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import app.ondara.core.model.BudgetSoc
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import app.ondara.core.model.PerformanceTier
import java.io.File

/**
 * Lo que importa del hardware para decidir si la app debe ir en "modo ligero".
 *
 * @param littleCoresOnly todos los núcleos son de eficiencia (Cortex-A53/A55/A35/A7…), como en los Helio G35/G37,
 *   Snapdragon 4xx o Unisoc: rinden poco aunque su frecuencia sea alta.
 */
@Immutable
data class DeviceSpecs(
    val totalRamBytes: Long,
    val lowRamFlag: Boolean,
    val cores: Int,
    val maxFreqKhz: Long,
    val littleCoresOnly: Boolean,
    val sdk: Int,
    /** Identificador del SoC (`Build.SOC_MODEL`, `Build.HARDWARE`, `Build.BOARD` o "Hardware" de cpuinfo), en minúsculas. */
    val soc: String = "",
)

/** Modo de rendimiento elegido por el usuario (`UserSettings.performanceMode`). */
enum class PerformanceMode { AUTO, LITE, FULL;

    companion object {
        fun from(value: String): PerformanceMode = entries.firstOrNull { it.name == value } ?: AUTO
    }
}

object DevicePerformance {
    /** Por debajo de esto el equipo es de gama baja (un teléfono de "4 GB" reporta ~3,6–3,8 GB). */
    private const val LOW_RAM_BYTES = 4_400L * 1024 * 1024

    /** Frecuencia máxima del núcleo más rápido: Helio G85 (2,0 GHz), Snapdragon 4 Gen 1 (2,0 GHz), 450/460… */
    private const val LOW_FREQ_KHZ = 2_100_000L

    /** ARM "CPU part" de núcleos de eficiencia: A7, A53, A35, A55, A510, A520. */
    private val LITTLE_PARTS = setOf(0xc07, 0xd03, 0xd04, 0xd05, 0xd46, 0xd80)

    @Volatile private var cached: DeviceSpecs? = null

    /**
     * Gama baja si se cumple cualquiera: el sistema la marca como *low RAM*, ≤ 4 GB de RAM, ≤ 4 núcleos,
     * solo núcleos de eficiencia, núcleo más rápido < 2,1 GHz o Android 9 o anterior. O(1).
     * Los valores desconocidos (0) no cuentan como gama baja.
     */
    fun isLowEnd(specs: DeviceSpecs): Boolean = specs.lowRamFlag ||
        (specs.totalRamBytes in 1 until LOW_RAM_BYTES) ||
        (specs.cores in 1..4) ||
        specs.littleCoresOnly ||
        (specs.maxFreqKhz in 1 until LOW_FREQ_KHZ) ||
        specs.sdk < Build.VERSION_CODES.Q ||
        isBudgetSoc(specs.soc)

    /**
     * SoC de gama baja/media-baja por identificador: todos los MediaTek **Helio** (A, P y G, de G25 a G99), los Unisoc
     * de las series SC9863/T3xx/T6xx y los Snapdragon 4xx/6xx antiguos y Exynos 850. Con estos chips la app arranca en
     * modo ligero aunque tengan 6–8 GB de RAM o núcleos A75/A76 (G90, G96, G99…). Sin datos → `false`. O(k).
     */
    fun isBudgetSoc(soc: String): Boolean = BudgetSoc.matches(soc)

    /** El modo que manda: el elegido por el usuario o, en automático, lo que diga el hardware. */
    fun resolveLite(mode: PerformanceMode, lowEnd: Boolean): Boolean = when (mode) {
        PerformanceMode.LITE -> true
        PerformanceMode.FULL -> false
        PerformanceMode.AUTO -> lowEnd
    }

    fun isLowEnd(context: Context): Boolean = isLowEnd(specs(context))

    /** Lee el hardware una sola vez por proceso (unos pocos archivos de `/proc` y `/sys`). */
    fun specs(context: Context): DeviceSpecs = cached ?: read(context).also { cached = it }

    private fun read(context: Context): DeviceSpecs {
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memory = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val cpuinfo = runCatching { File("/proc/cpuinfo").readText() }.getOrNull()
        return DeviceSpecs(
            totalRamBytes = memory.totalMem,
            lowRamFlag = am?.isLowRamDevice == true,
            cores = Runtime.getRuntime().availableProcessors(),
            maxFreqKhz = maxFrequencyKhz(),
            littleCoresOnly = cpuinfo?.let { littleCoresOnly(it) } ?: false,
            sdk = Build.VERSION.SDK_INT,
            soc = socId(cpuinfo),
        )
    }

    /** Todas las pistas del SoC juntas: cualquiera puede ser la que lo identifica según el fabricante. O(n). */
    private fun socId(cpuinfo: String?): String = listOfNotNull(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else null,
        Build.HARDWARE, Build.BOARD,
        cpuinfo?.lineSequence()?.firstOrNull { it.startsWith("Hardware") }?.substringAfter(':')?.trim(),
    ).joinToString(" ").lowercase()

    /** Máximo de `cpuinfo_max_freq` entre todos los núcleos; 0 si el sistema no lo expone. O(c). */
    private fun maxFrequencyKhz(): Long = runCatching {
        File("/sys/devices/system/cpu").listFiles { f -> f.name.matches(Regex("cpu\\d+")) }.orEmpty()
            .maxOfOrNull { File(it, "cpufreq/cpuinfo_max_freq").takeIf(File::canRead)?.readText()?.trim()?.toLongOrNull() ?: 0L } ?: 0L
    }.getOrDefault(0L)

    /**
     * `true` si `/proc/cpuinfo` declara núcleos ARM y **todos** son de eficiencia. Sin datos → `false`. O(n).
     */
    internal fun littleCoresOnly(cpuinfo: String): Boolean {
        val parts = cpuinfo.lineSequence()
            .filter { it.startsWith("CPU part") }
            .mapNotNull { it.substringAfter(':').trim().removePrefix("0x").toIntOrNull(16) }
            .toList()
        return parts.isNotEmpty() && parts.all { it in LITTLE_PARTS }
    }
}

/**
 * Modo ligero activo: se desactivan los desenfoques en tiempo real, el vidrio, el vídeo de fondo, las animaciones
 * continuas y la transición de tema, que son lo que más GPU y CPU gasta en equipos de gama baja.
 */
val LocalLiteMode = staticCompositionLocalOf { false }
val LocalPerformanceTier = staticCompositionLocalOf { PerformanceTier.FULL }

/** Acceso inyectable a la clase del equipo (para ViewModels y servicios). */
@javax.inject.Singleton
class DeviceClass @javax.inject.Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: Context,
) {
    val lowEnd: Boolean get() = DevicePerformance.isLowEnd(context)

    /** ¿Va en modo ligero con este ajuste (`UserSettings.performanceMode`)? */
    fun lite(performanceMode: String): Boolean = DevicePerformance.resolveLite(PerformanceMode.from(performanceMode), lowEnd)
}

val PerformanceTier.labelEs: String
    get() = when (this) {
        PerformanceTier.FULL -> "Completo"
        PerformanceTier.LIGHT -> "Ligero"
        PerformanceTier.MINIMAL -> "Mínimo"
    }
