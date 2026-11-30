package app.ondara.core.designsystem.theme

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DevicePerformanceTest {
    private val gb = 1024L * 1024 * 1024

    private fun specs(
        ramGb: Double = 8.0, cores: Int = 8, ghz: Double = 2.8, little: Boolean = false, sdk: Int = 34, lowRam: Boolean = false,
    ) = DeviceSpecs((ramGb * gb).toLong(), lowRam, cores, (ghz * 1_000_000).toLong(), little, sdk)

    @Test
    fun `gama alta va con todos los efectos`() {
        assertFalse(DevicePerformance.isLowEnd(specs()))
        // Snapdragon 685 con 8 GB y SoC desconocido: gama media, efectos completos.
        assertFalse(DevicePerformance.isLowEnd(specs(ramGb = 7.5, ghz = 2.2)))
    }

    @Test
    fun `cualquier Helio, Unisoc o Snapdragon 4xx activa el modo ligero aunque tenga mucha RAM`() {
        // Helio G99 (MT6789) con 8 GB y A76 a 2,2 GHz: por especificaciones no sería gama baja.
        assertTrue(DevicePerformance.isLowEnd(specs(ramGb = 7.5, ghz = 2.2).copy(soc = "mt6789 mt6789 mt6789v/cd")))
        assertTrue(DevicePerformance.isBudgetSoc("MediaTek Helio G96"))
        assertTrue(DevicePerformance.isBudgetSoc("mt6769z"))
        assertTrue(DevicePerformance.isBudgetSoc("ums512 unisoc t618"))
        assertTrue(DevicePerformance.isBudgetSoc("bengal qcom"))
        // Dimensity, Snapdragon 8 Gen y Tensor no son de gama baja.
        assertFalse(DevicePerformance.isBudgetSoc("mt6877 dimensity 900"))
        assertFalse(DevicePerformance.isBudgetSoc("sm8550 kalama"))
        assertFalse(DevicePerformance.isBudgetSoc("tensor g3 zuma"))
        assertFalse(DevicePerformance.isBudgetSoc(""))
    }

    @Test
    fun `procesadores de gama baja activan el modo ligero`() {
        // Helio G85: 2 × A75 a 2,0 GHz + 6 × A55, 6 GB.
        assertTrue(DevicePerformance.isLowEnd(specs(ramGb = 5.6, ghz = 2.0)))
        // Helio G35: 8 × A53 a 2,3 GHz (solo núcleos de eficiencia).
        assertTrue(DevicePerformance.isLowEnd(specs(ghz = 2.3, little = true)))
        // Teléfono de 4 GB (el sistema reporta ~3,7 GB).
        assertTrue(DevicePerformance.isLowEnd(specs(ramGb = 3.7)))
        // Cuatro núcleos, Android Go o Android 9.
        assertTrue(DevicePerformance.isLowEnd(specs(cores = 4)))
        assertTrue(DevicePerformance.isLowEnd(specs(lowRam = true)))
        assertTrue(DevicePerformance.isLowEnd(specs(sdk = 28)))
    }

    @Test
    fun `datos desconocidos no cuentan como gama baja`() {
        assertFalse(DevicePerformance.isLowEnd(DeviceSpecs(0, false, 0, 0, false, 34)))
    }

    @Test
    fun `cpuinfo con solo A53 o A55 es de eficiencia`() {
        val helioG35 = (0 until 8).joinToString("\n\n") { "processor\t: $it\nCPU part\t: 0xd03" }
        assertTrue(DevicePerformance.littleCoresOnly(helioG35))
        val helioG85 = (0 until 6).joinToString("\n") { "CPU part\t: 0xd05" } + "\nCPU part\t: 0xd0a\nCPU part\t: 0xd0a"
        assertFalse(DevicePerformance.littleCoresOnly(helioG85))
        assertFalse(DevicePerformance.littleCoresOnly("Hardware : x86"))
    }

    @Test
    fun `el ajuste del usuario manda sobre la deteccion`() {
        assertTrue(DevicePerformance.resolveLite(PerformanceMode.AUTO, lowEnd = true))
        assertFalse(DevicePerformance.resolveLite(PerformanceMode.AUTO, lowEnd = false))
        assertTrue(DevicePerformance.resolveLite(PerformanceMode.LITE, lowEnd = false))
        assertFalse(DevicePerformance.resolveLite(PerformanceMode.FULL, lowEnd = true))
        assertTrue(PerformanceMode.from("basura") == PerformanceMode.AUTO)
    }
}
