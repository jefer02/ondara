package app.ondara.core.model

/**
 * SoC de gama baja/media-baja por identificador (`Build.SOC_MODEL`, `HARDWARE`, `BOARD`, `cpuinfo`): todos los
 * MediaTek **Helio**, Unisoc, Snapdragon 4xx/6xx antiguos y Exynos 850/7884/7904. Compartido por la UI
 * (`DevicePerformance`) y la reproducción (canvas). Pura, O(k).
 */
object BudgetSoc {
    fun matches(soc: String): Boolean {
        val id = soc.lowercase()
        if (id.isBlank()) return false
        return "helio" in id || FRAGMENTS.any { it in id }
    }

    /** Fragmentos de identificadores de SoC (MediaTek MTxxxx, Unisoc, Qualcomm, Samsung). */
    private val FRAGMENTS = listOf(
        // MediaTek Helio: A20/A22/A25, P22/G25, P35/G35/G37, P60/P70, G70/G80/G85/G88, P90, G90/G95, G96, G99.
        "mt6739", "mt6761", "mt6762", "mt6763", "mt6765", "mt6768", "mt6769", "mt6771", "mt6779", "mt6781", "mt6785", "mt6789",
        // Unisoc / Spreadtrum.
        "sc9863", "sc7731", "ums312", "ums512", "ums9230", "ums9620", "t606", "t610", "t612", "t616", "t618", "unisoc", "spreadtrum",
        // Qualcomm Snapdragon 4xx/6xx antiguos (msm89xx, sdm4xx/6xx, sm4xxx/sm61xx y nombres de placa).
        "msm8917", "msm8937", "msm8940", "msm8953", "sdm429", "sdm439", "sdm450", "sdm632", "sm4250", "sm4350", "sm6115", "sm6125",
        "bengal", "trinket", "khaje",
        // Samsung Exynos 850 / 7884 / 7904.
        "s5e3830", "exynos850", "exynos7884", "exynos7904",
    )
}
