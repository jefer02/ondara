package app.ondara

import app.ondara.core.designsystem.icon.OndaraBrandMark
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

private const val RELEASES_API = "https://api.github.com/repos/jefer02/ondara/releases/latest"
private const val DOWNLOAD_PREFIX = "https://github.com/jefer02/ondara/releases/download/"
private val updateJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class ReleaseAsset(val name: String, @SerialName("browser_download_url") val downloadUrl: String)

@Serializable
internal data class GithubRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val body: String? = null,
    val assets: List<ReleaseAsset> = emptyList(),
)

/** [checksumUrl]: `SHA256SUMS.txt` del mismo release, si existe; el APK descargado debe coincidir. */
/** [notes]: novedades del release (viñetas de su descripción), para enseñarlas antes de actualizar. */
internal data class AppUpdate(
    val version: String,
    val downloadUrl: String,
    val checksumUrl: String? = null,
    val notes: List<String> = emptyList(),
)

private const val MAX_NOTES = 10

/** Viñetas (`- ` o `* `) de la descripción de un release, sin formato Markdown. O(n). */
internal fun releaseHighlights(body: String?): List<String> = body.orEmpty().lineSequence()
    .map { it.trim() }
    .filter { it.startsWith("- ") || it.startsWith("* ") }
    .map { it.drop(2).replace("**", "").replace("`", "").trim() }
    .filter { it.isNotEmpty() }
    .take(MAX_NOTES)
    .toList()

/** O(n) en el tamaño del JSON. Solo acepta versiones estables y APK del repositorio oficial. */
internal fun parseAppUpdate(body: String, installedCode: Int): AppUpdate? {
    val release = updateJson.decodeFromString<GithubRelease>(body)
    if (release.draft || release.prerelease) return null
    val match = Regex("v(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})")
        .matchEntire(release.tag) ?: return null
    val (major, minor, patch) = match.destructured
    val code = major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
    if (code <= installedCode) return null
    val version = release.tag.removePrefix("v")
    val name = "Ondara-$version.apk"
    val url = "$DOWNLOAD_PREFIX${release.tag}/$name"
    val sumsUrl = "$DOWNLOAD_PREFIX${release.tag}/$CHECKSUMS"
    val sums = release.assets.firstOrNull { it.name == CHECKSUMS && it.downloadUrl == sumsUrl }?.downloadUrl
    return release.assets.firstOrNull { it.name == name && it.downloadUrl == url }
        ?.let { AppUpdate(version, url, sums, releaseHighlights(release.body)) }
}

/** Hash esperado de [fileName] en un `SHA256SUMS.txt` (formato de `sha256sum`). O(n). */
internal fun expectedSha256(sums: String, fileName: String): String? = sums.lineSequence()
    .map { it.trim().split(Regex("\\s+\\*?"), limit = 2) }
    .firstOrNull { it.size == 2 && it[1] == fileName && it[0].matches(Regex("[0-9a-fA-F]{64}")) }
    ?.get(0)?.lowercase()

private const val CHECKSUMS = "SHA256SUMS.txt"

private val updateClient by lazy {
    OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
}

internal val LocalCheckUpdates = staticCompositionLocalOf<() -> Unit> { {} }

internal sealed interface UpdateCheck {
    data object Checking : UpdateCheck
    data object Current : UpdateCheck
    data object Failed : UpdateCheck
    data class Available(val update: AppUpdate) : UpdateCheck
}

/** Distingue errores de consulta de una versión ya instalada. O(n) en el JSON. */
internal fun parseUpdateCheck(statusCode: Int, body: String?, installedCode: Int): UpdateCheck {
    if (statusCode == 404) return UpdateCheck.Current // Aún no hay una versión publicada.
    if (statusCode !in 200..299 || body.isNullOrBlank()) return UpdateCheck.Failed
    return try {
        parseAppUpdate(body, installedCode)?.let(UpdateCheck::Available) ?: UpdateCheck.Current
    } catch (_: IllegalArgumentException) {
        UpdateCheck.Failed
    }
}

private suspend fun checkAppUpdate(): UpdateCheck = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(RELEASES_API)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "Ondara/${BuildConfig.VERSION_NAME}").build()
    try {
        updateClient.newCall(request).execute().use { response ->
            parseUpdateCheck(response.code, response.body?.string(), BuildConfig.VERSION_CODE)
        }
    } catch (_: IOException) {
        UpdateCheck.Failed
    } catch (_: IllegalArgumentException) {
        UpdateCheck.Failed
    }
}

/**
 * Descarga el APK dentro de la app (caché privada `cache/updates/`), informando del progreso 0..1, y comprueba
 * su SHA-256 contra `SHA256SUMS.txt`. Android vuelve a verificar la firma al instalar: solo acepta un APK
 * firmado con la misma clave que la app instalada. O(n) en bytes.
 */
private suspend fun downloadUpdate(context: Context, update: AppUpdate, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() } // solo se guarda la última descarga
    val name = "Ondara-${update.version}.apk"
    val expected = update.checksumUrl?.let { url ->
        expectedSha256(fetchText(url), name) ?: throw IOException("Sin hash para $name")
    }
    val target = File(dir, name)
    val partial = File(dir, "$name.part")
    val actual = updateClient.newCall(Request.Builder().url(update.downloadUrl).build()).execute().use { response ->
        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
        val body = response.body ?: throw IOException("Respuesta vacía")
        body.byteStream().use { input -> partial.outputStream().use { copyHashing(input, it, body.contentLength(), onProgress) } }
    }
    if (expected != null && actual != expected) {
        partial.delete()
        throw IOException("El APK descargado no coincide con su SHA-256")
    }
    if (!partial.renameTo(target)) throw IOException("No se pudo guardar el APK")
    target
}

private fun fetchText(url: String): String = updateClient.newCall(Request.Builder().url(url).build()).execute().use { response ->
    if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
    response.body?.string().orEmpty()
}

/** Copia [input] en [output] calculando el SHA-256 (hex) e informando del progreso por cada 1 %. O(n). */
private suspend fun copyHashing(input: InputStream, output: OutputStream, total: Long, onProgress: (Float) -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var done = 0L
    var lastReported = -1
    while (true) {
        coroutineContext.ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        output.write(buffer, 0, read)
        digest.update(buffer, 0, read)
        done += read
        val percent = if (total > 0) (done * 100 / total).toInt() else -1
        if (percent >= 0 && percent != lastReported) {
            lastReported = percent
            onProgress(percent / 100f)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Abre el instalador del sistema con el APK descargado (vía FileProvider). */
private fun launchInstaller(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", apk)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

private sealed interface UpdateStep {
    data object Offer : UpdateStep
    data class Downloading(val progress: Float) : UpdateStep

    /** Descargado; falta el permiso "Instalar apps desconocidas" o confirmar en el instalador. */
    data class Ready(val apk: File) : UpdateStep
    data class Failed(val message: String) : UpdateStep
}

@Composable
internal fun AppUpdatePrompt(manualRequest: Int = 0) {
    var update by remember { mutableStateOf<AppUpdate?>(null) }
    var check by remember { mutableStateOf<UpdateCheck?>(null) }
    var retry by remember { mutableStateOf(0) }
    var step by remember { mutableStateOf<UpdateStep>(UpdateStep.Offer) }
    var job by remember { mutableStateOf<Job?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(manualRequest, retry) {
        val manual = manualRequest > 0
        if (!manual && !BuildConfig.CHECK_UPDATES) return@LaunchedEffect
        if (update != null) return@LaunchedEffect
        if (manual) check = UpdateCheck.Checking
        val result = checkAppUpdate()
        if (manual && check == null) return@LaunchedEffect
        if (result is UpdateCheck.Available) {
            step = UpdateStep.Offer
            update = result.update
            check = null
        } else {
            check = result.takeIf { manual }
        }
    }

    fun install(apk: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            // Android pide autorizar a Ondara una vez; al volver se reintenta la instalación (ON_RESUME).
            step = UpdateStep.Ready(apk)
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
            return
        }
        step = UpdateStep.Ready(apk)
        installerLaunched.set(true)
        try {
            launchInstaller(context, apk)
        } catch (_: ActivityNotFoundException) {
            step = UpdateStep.Failed("Este dispositivo no tiene instalador de paquetes disponible.")
        }
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            val ready = step as? UpdateStep.Ready
            if (event == Lifecycle.Event.ON_RESUME && ready != null && context.packageManager.canRequestPackageInstalls() &&
                !installerLaunched.getAndSet(true)
            ) {
                runCatching { launchInstaller(context, ready.apk) }
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    UpdateCheckFeedback(check, onClose = { check = null }, onRetry = { check = UpdateCheck.Checking; retry++ })
    val available = update ?: return
    fun start() {
        step = UpdateStep.Downloading(0f)
        installerLaunched.set(false)
        job = scope.launch {
            try {
                val apk = downloadUpdate(context.applicationContext, available) { p -> step = UpdateStep.Downloading(p) }
                install(apk)
            } catch (e: IOException) {
                step = UpdateStep.Failed("No se pudo descargar la actualización (${e.message}). Inténtalo de nuevo.")
            }
        }
    }
    fun close() {
        job?.cancel()
        update = null
    }

    when (val current = step) {
        UpdateStep.Offer -> OndaraDialog(
            title = "Nueva versión disponible",
            text = "Ondara ${available.version} está lista. Se descargará dentro de la app y Android te pedirá confirmar la instalación.",
            confirmText = "Actualizar",
            dismissText = "Más tarde",
            onDismiss = ::close,
            onConfirm = ::start,
        ) {
            OndaraBrandMark(size = 36.dp, color = OndaraTheme.colors.accent, contentDescription = null)
            Spacer(Modifier.height(OndaraTheme.spacing.md))
            if (available.notes.isNotEmpty()) {
                Text("Novedades", style = OndaraTheme.type.title)
                Spacer(Modifier.height(OndaraTheme.spacing.sm))
                NoteList(available.notes)
            }
        }
        is UpdateStep.Downloading -> OndaraDialog(
            title = "Descargando Ondara ${available.version}",
            text = "${(current.progress * 100).toInt()} %",
            confirmText = "Instalar",
            confirmEnabled = false,
            dismissText = "Cancelar",
            onDismiss = ::close,
            onConfirm = {},
        ) {
            UpdateProgress(current.progress)
        }
        is UpdateStep.Ready -> OndaraDialog(
            title = "Actualización descargada",
            text = if (context.packageManager.canRequestPackageInstalls()) {
                "Confirma la instalación en la ventana de Android. Si la cerraste, pulsa Instalar."
            } else {
                "Permite a Ondara «Instalar apps desconocidas» en la pantalla que se abrió y vuelve: la instalación seguirá sola."
            },
            confirmText = "Instalar",
            dismissText = "Más tarde",
            onDismiss = ::close,
            onConfirm = { install(current.apk) },
        )
        is UpdateStep.Failed -> OndaraDialog(
            title = "No se pudo actualizar",
            text = current.message,
            confirmText = "Reintentar",
            dismissText = "Cerrar",
            onDismiss = ::close,
            onConfirm = ::start,
        )
    }
}

/** Evita abrir el instalador dos veces (botón Instalar + regreso de Ajustes). */
private val installerLaunched = AtomicBoolean(false)

@Composable
private fun UpdateProgress(progress: Float) {
    val colors = OndaraTheme.colors
    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(colors.surfaceHigh)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(colors.accent))
    }
}

@Composable
private fun UpdateCheckFeedback(check: UpdateCheck?, onClose: () -> Unit, onRetry: () -> Unit) {
    when (check) {
        UpdateCheck.Checking -> OndaraDialog(
            title = "Buscando actualizaciones",
            text = "Consultando la última versión de Ondara…",
            confirmText = "Buscando…", confirmEnabled = false,
            dismissText = "Cerrar", onDismiss = onClose, onConfirm = {},
        )
        UpdateCheck.Current -> OndaraDialog(
            title = "Ondara está al día",
            text = "Versión instalada: ${BuildConfig.VERSION_NAME}. No hay actualizaciones disponibles.",
            confirmText = "Aceptar", onDismiss = onClose, onConfirm = onClose,
        )
        UpdateCheck.Failed -> OndaraDialog(
            title = "No se pudo comprobar",
            text = "No se pudieron consultar las actualizaciones. Comprueba tu conexión e inténtalo de nuevo.",
            confirmText = "Reintentar", dismissText = "Cerrar",
            onDismiss = onClose, onConfirm = onRetry,
        )
        else -> Unit
    }
}
