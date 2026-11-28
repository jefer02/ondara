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
        // Helio G99 / Snapdragon 685 con 8 GB: gama media, efectos completos.
        assertFalse(DevicePerformance.isLowEnd(specs(ramGb = 7.5, ghz = 2.2)))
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
