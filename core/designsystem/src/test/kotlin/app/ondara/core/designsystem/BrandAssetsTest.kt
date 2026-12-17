package app.ondara.core.designsystem

import app.ondara.core.designsystem.icon.OndaraBrand
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * La marca vive en tres sitios (SVG de `branding/`, vectores de Android y `OndaraBrand.kt`): todos deben describir
 * exactamente la misma geometría, y el ícono antiguo (la onda de trazo) no debe quedar en ningún recurso.
 */
class BrandAssetsTest {
    private val repo = File("../..").canonicalFile

    private fun pathData(file: String): List<String> =
        Regex("""(?:android:pathData|\sd)="([^"]+)"""").findAll(File(repo, file).readText()).map { normalize(it.groupValues[1]) }.toList()

    private fun normalize(d: String) = d.replace(",", " ").replace(Regex("\\s+"), " ").trim()

    @Test
    fun `la marca es la misma en el SVG, el ícono adaptativo, el monocromo y el codigo`() {
        val mark = normalize(OndaraBrand.MARK_PATH)
        assertEquals(listOf(mark), pathData("branding/ondara-mark.svg"))
        assertEquals(listOf(mark), pathData("branding/ondara-icon-foreground.svg"))
        assertEquals(listOf(mark), pathData("app/src/main/res/drawable/ic_launcher_foreground.xml"))
        assertEquals(listOf(mark), pathData("app/src/main/res/drawable/ic_launcher_monochrome.xml"))
        assertEquals(listOf(mark), pathData("app/src/main/res/drawable/splash_mark.xml"))
        assertTrue(pathData("branding/concepts/r3-espira-centerline.svg").contains(normalize(OndaraBrand.CENTER_PATH)))
        assertTrue(pathData("app/src/main/res/drawable-v31/splash_mark_animated.xml").contains(normalize(OndaraBrand.CENTER_PATH)))
    }

    @Test
    fun `el icono adaptativo declara fondo, primer plano y monocromo en ambas variantes`() {
        for (file in listOf(
            "app/src/main/res/mipmap-anydpi/ic_launcher.xml", "app/src/main/res/mipmap-anydpi/ic_launcher_round.xml",
            "app/src/debug/res/mipmap-anydpi/ic_launcher.xml", "app/src/debug/res/mipmap-anydpi/ic_launcher_round.xml",
        )) {
            val xml = File(repo, file).readText()
            listOf("<background", "<foreground", "<monochrome").forEach { assertTrue(it in xml, "$file sin $it") }
        }
    }

    @Test
    fun `no quedan restos del icono antiguo`() {
        val resources = listOf("app/src/main/res", "app/src/debug/res", "playback/src/main/res").flatMap { dir ->
            File(repo, dir).walkTopDown().filter { it.isFile }.toList()
        }
        // El ícono anterior era una onda sinusoidal de trazo coral/turquesa sobre #071A20.
        for (file in resources) {
            val text = file.readText()
            listOf("#FF6B57", "#7FD6D0", "#071A20").forEach { assertFalse(it in text, "${file.path} contiene $it") }
        }
        assertFalse(resources.any { it.extension in setOf("png", "webp") && "ic_launcher" in it.name })
    }

    @Test
    fun `la marca cabe en el circulo seguro del icono adaptativo`() {
        // Todos los puntos finales de los comandos están a menos de 24 u del centro: la envolvente es de 48 u,
        // dentro del círculo seguro de 66 u del lienzo de 108 u.
        val numbers = Regex("-?\\d+(?:\\.\\d+)?").findAll(OndaraBrand.MARK_PATH.replace(Regex("A[^A-Z]*"), { m ->
            m.value.trim().split(Regex("\\s+")).takeLast(2).joinToString(" ", "L")
        })).map { it.value.toFloat() }.toList()
        numbers.chunked(2).forEach { (x, y) ->
            val d = kotlin.math.hypot(x - 54f, y - 54f)
            assertTrue(d <= 24.01f, "punto ($x, $y) a $d u del centro")
        }
    }
}
