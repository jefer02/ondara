package app.ondara

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class CrashReportTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun conservaTipoVersionesMarcosYCausasDeAcra() {
        val trace = """
            java.lang.IllegalStateException: Mensaje
                at app.ondara.MainActivity.onCreate(MainActivity.kt:62)
                at java.base/java.lang.Thread.run(Thread.java:840)
                Suppressed: java.io.IOException: Otro mensaje
                    at java.io.FileInputStream.open0(Native Method)
            Caused by: java.lang.NullPointerException
                at app.ondara.Player.<init>(Player.kt:27)
                ... 2 more
        """.trimIndent()
        val report = requireNotNull(SafeCrashReport.parse(json(trace, "0.3.8-prueba.2", "15")))

        assertEquals("java.lang.IllegalStateException", report.exception)
        assertEquals("0.3.8-prueba.2", report.appVersion)
        assertEquals("15", report.androidVersion)
        assertEquals(
            listOf(
                "java.lang.IllegalStateException",
                "\tat app.ondara.MainActivity.onCreate (línea 62)",
                "\tat java.lang.Thread.run (línea 840)",
                "Suprimida: java.io.IOException",
                "\tat java.io.FileInputStream.open0",
                "Causa: java.lang.NullPointerException",
                "\tat app.ondara.Player.<init> (línea 27)",
                "\t… 2 marcos más",
            ),
            report.stack.lines(),
        )
        assertEquals(report, SafeCrashReport.parse(report.asJson()))
        assertTrue(report.asText().endsWith(report.stack))
        assertTrue(report.asText().contains("Ondara 0.3.8-prueba.2\nAndroid 15"))
    }

    @Test
    fun descartaCredencialesIdentificadoresYRutasEnVistaYExportacion() {
        val trace = """
            java.lang.IllegalStateException: https://example.test/videoplayback?sig=firma-privada
            Authorization: Bearer token-privado
                Cookie: SID=sesion-privada
            {"accountId":"cuenta-privada","email":"persona@example.test"}
            token.opaco.multilinea
                cuenta.persona.Error
                at app.ondara.Player.load(/data/user/0/app.ondara/files/cuenta-privada:17)
                at app.ondara.Player.save(C:\Users\Persona\private.txt:23)
                at /home/persona/session.Secret.access(Unknown Source)
                at app.ondara.Player.read(nombre-privado:42)
            Caused by: java.io.IOException: /storage/emulated/0/persona/archivo-privado
                Suppressed: java.io.IOException: https://example.test/?signature=otra-firma
        """.trimIndent()
        val report = requireNotNull(SafeCrashReport.parse(json(trace, "0.3.8-token-privado", "15 cuenta-privada")))

        assertEquals("java.lang.IllegalStateException", report.exception)
        assertNull(report.appVersion)
        assertNull(report.androidVersion)
        assertTrue(report.stack.contains("\tat app.ondara.Player.read (línea 42)"))
        val sensitive = listOf(
            "firma-privada", "token-privado", "sesion-privada", "cuenta-privada", "persona@example.test",
            "token.opaco.multilinea", "cuenta.persona.Error", "https://", "Authorization", "Cookie",
            "nombre-privado", "archivo-privado", "/storage/", "/data/", "/home/", "Users",
            "session.Secret", "modelo-privado", "otra-firma",
        )
        for (value in sensitive) {
            assertFalse(value, report.stack.contains(value))
            assertFalse(value, report.asText().contains(value))
            assertFalse(value, report.asJson().contains(value))
        }
    }

    @Test
    fun admiteVersionesAusentesYRechazaJsonInvalidoOTrazaVacia() {
        val report = requireNotNull(SafeCrashReport.parse(json("java.lang.AssertionError")))
        assertNull(report.appVersion)
        assertNull(report.androidVersion)
        assertNull(SafeCrashReport.parse("{"))
        assertNull(SafeCrashReport.parse("[]"))
        assertNull(SafeCrashReport.parse("""{"STACK_TRACE":123}"""))
        assertNull(SafeCrashReport.parse(json("  \n  ")))
    }

    @Test
    fun acotaLaTrazaYElTamanoDelArchivo() {
        val trace = "java.lang.AssertionError\n" + "\tat app.ondara.Player.load(Player.kt:31)\n".repeat(250)
        val report = requireNotNull(SafeCrashReport.parse(json(trace)))
        assertEquals(221, report.stack.lines().size)
        assertTrue(report.stack.endsWith("… Traza recortada"))
        val file = temporaryFolder.newFile("crash-1.json")
        file.writeText(json(trace) + " ".repeat(512 * 1024))
        assertNull(readCrashReport(file))
    }

    @Test
    fun escogePorFechaEntreAmbasCarpetasEIgnoraOtrosArchivos() {
        val internal = crashDirectory(temporaryFolder.newFolder("interno")).apply { mkdir() }
        val external = crashDirectory(temporaryFolder.newFolder("externo")).apply { mkdir() }
        val directories = listOf(external, internal)
        assertNull(latestCrashReport(directories))
        val older = File(external, "crash-9.json").apply { writeText(json("java.lang.AssertionError")) }
        val newer = File(internal, "crash-10.json").apply { writeText(json("java.lang.IllegalStateException")) }
        File(external, "crash-99.json.new").writeText("incompleto")
        File(external, "crash-100.json").mkdir()
        Files.createSymbolicLink(File(external, "crash-101.json").toPath(), newer.toPath())

        assertEquals(newer, latestCrashReport(directories))
        assertEquals("java.lang.IllegalStateException", readCrashReport(newer)?.exception)
        assertTrue(newer.delete())
        assertEquals(older, latestCrashReport(directories))
    }

    private fun json(trace: String, app: String? = null, android: String? = null): String = buildJsonObject {
        put("STACK_TRACE", trace)
        put("PHONE_MODEL", "modelo-privado")
        app?.let { put("APP_VERSION_NAME", it) }
        android?.let { put("ANDROID_VERSION", it) }
    }.toString()
}
