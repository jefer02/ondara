package app.ondara

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val MaxCrashBytes = 512 * 1024
private const val MaxStackLines = 220
private const val MaxSymbolLength = 240
private val CrashFileName = Regex("""crash-(\d{1,19})\.json""")
private val AppVersion = Regex("""\d{1,4}(?:\.\d{1,4}){0,2}(?:-prueba\.\d{1,4})?""")
private val AndroidVersion = Regex("""\d{1,4}(?:\.\d{1,4}){0,2}""")
private val Symbol = Regex("""[a-zA-Z_$][a-zA-Z0-9_$-]*(?:\.[a-zA-Z_$][a-zA-Z0-9_$-]*)*""")
private val StackFrame = Regex("""at ([^\s(]+)\(([^)]*)\)""")
private val SourceLine = Regex("""[^/\\:]+:(\d{1,7})""")
private val MoreFrames = Regex("""\.\.\. (\d{1,7}) more""")

internal fun crashDirectory(parent: File) = File(parent, "crash")

/** Busca el informe más reciente de ACRA en las dos ubicaciones de la app. O(n). */
internal fun latestCrashReport(directories: List<File>): File? = directories.asSequence()
    .filter { Files.isDirectory(it.toPath(), LinkOption.NOFOLLOW_LINKS) }
    .flatMap { it.listFiles().orEmpty().asSequence() }
    .mapNotNull { file ->
        val timestamp = CrashFileName.matchEntire(file.name)?.groupValues?.get(1)?.toLongOrNull()
            ?: return@mapNotNull null
        if (Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) timestamp to file else null
    }.maxByOrNull { it.first }?.second

internal fun readCrashReport(file: File): SafeCrashReport? =
    Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS).use { input ->
        val bytes = ByteArray(MaxCrashBytes + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count == -1) break
            size += count
        }
        if (size > MaxCrashBytes) null else SafeCrashReport.parse(bytes.decodeToString(endIndex = size))
    }

internal data class SafeCrashReport(
    val exception: String?,
    val stack: String,
    val appVersion: String?,
    val androidVersion: String?,
) {
    /** Los archivos de ACRA conservan solo el resumen filtrado. */
    fun asJson(): String = buildJsonObject {
        appVersion?.let { put("APP_VERSION_NAME", it) }
        androidVersion?.let { put("ANDROID_VERSION", it) }
        put("STACK_TRACE", stack.lineSequence().joinToString("\n", transform = ::storedStackLine))
    }.toString()

    fun asText(): String = buildString {
        appendLine("Último fallo de Ondara")
        appendLine("Ondara ${appVersion ?: "sin versión registrada"}")
        appendLine("Android ${androidVersion ?: "sin versión registrada"}")
        appendLine()
        append(stack)
    }

    companion object {
        /** Conserva solo elementos con estructura conocida. Los mensajes libres pueden contener credenciales. O(n). */
        fun parse(raw: String): SafeCrashReport? {
            val json = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
            val trace = json.text("STACK_TRACE") ?: return null
            val traceLines = trace.lineSequence().dropWhile(String::isBlank)
            val first = traceLines.firstOrNull()?.trim()?.let(::exceptionType)
            val stack = filteredStack(trace) ?: return null
            return SafeCrashReport(
                exception = first,
                stack = stack,
                appVersion = json.text("APP_VERSION_NAME")?.takeIf(AppVersion::matches),
                androidVersion = json.text("ANDROID_VERSION")?.takeIf(AndroidVersion::matches),
            )
        }
    }
}

/** Formato de traza para el colector, antes de que ACRA persista el informe. */
internal fun collectedCrashStack(trace: String): String? =
    filteredStack(trace)?.lineSequence()?.joinToString("\n", transform = ::storedStackLine)

private fun filteredStack(trace: String): String? {
    val traceLines = trace.lineSequence().dropWhile(String::isBlank)
    val first = traceLines.firstOrNull()?.trim()?.let(::exceptionType)
    val lines = (sequenceOf(first).filterNotNull() + traceLines.drop(1).mapNotNull(::safeStackLine))
        .take(MaxStackLines + 1).toList()
    if (lines.isEmpty()) return null
    return buildString {
        append(lines.take(MaxStackLines).joinToString("\n"))
        if (lines.size > MaxStackLines) append("\n… Traza recortada")
    }
}

private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun safeStackLine(raw: String): String? {
    if (raw.firstOrNull()?.isWhitespace() != true && !raw.startsWith("Caused by: ")) return null
    val line = raw.trim()
    return when {
        line.startsWith("at ") -> safeFrame(line)
        line.startsWith("Caused by: ") -> exceptionType(line.removePrefix("Caused by: "))?.let { "Causa: $it" }
        line.startsWith("Suppressed: ") -> exceptionType(line.removePrefix("Suppressed: "))?.let { "Suprimida: $it" }
        line.startsWith("... ") -> MoreFrames.matchEntire(line)?.groupValues?.get(1)?.let { "\t… $it marcos más" }
        else -> null
    }
}

private fun exceptionType(line: String): String? {
    val name = line.substringBefore(':')
    val simpleName = name.substringAfterLast('.')
    val conventionalName = simpleName.endsWith("Exception") || simpleName.endsWith("Error") || simpleName.endsWith("Throwable")
    return name.takeIf {
        (conventionalName || name == "java.lang.ThreadDeath") && it.length <= MaxSymbolLength && Symbol.matches(it)
    }
}

private fun safeFrame(line: String): String? {
    val frame = StackFrame.matchEntire(line) ?: return null
    val target = frame.groupValues[1].removePrefix("java.base/")
    val owner = target.substringBeforeLast('.', missingDelimiterValue = "")
    val method = target.substringAfterLast('.')
    if (owner.length + method.length > MaxSymbolLength || !Symbol.matches(owner)) return null
    if (method != "<init>" && method != "<clinit>" && !Symbol.matches(method)) return null
    val number = SourceLine.matchEntire(frame.groupValues[2])?.groupValues?.get(1)
    return "\tat $owner.$method" + if (number == null) "" else " (línea $number)"
}

/** Mantiene el formato de traza que puede leer el mismo filtro al abrir el archivo. */
private fun storedStackLine(line: String): String = when {
    line.startsWith("Causa: ") -> "Caused by: " + line.removePrefix("Causa: ")
    line.startsWith("Suprimida: ") -> "\tSuppressed: " + line.removePrefix("Suprimida: ")
    line.startsWith("\tat ") -> {
        val location = line.substringAfter(" (línea ", "").removeSuffix(")")
        if (location.isEmpty()) "$line(Unknown Source)" else line.substringBefore(" (línea ") + "(Source:$location)"
    }
    line.startsWith("\t… ") -> "\t... " + line.removePrefix("\t… ").removeSuffix(" marcos más") + " more"
    else -> line
}
