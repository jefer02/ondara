package app.ondara.core.update

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

private val updateClient by lazy {
    OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
}

/** Consulta el último release. No envía nada del usuario: solo la versión instalada en el User-Agent. */
suspend fun checkAppUpdate(installedCode: Int, versionName: String, flavor: ApkFlavor): UpdateCheck = withContext(Dispatchers.IO) {
    val request = Request.Builder().url(RELEASES_API)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "Ondara/$versionName").build()
    try {
        updateClient.newCall(request).execute().use { response ->
            parseUpdateCheck(response.code, response.body?.string(), installedCode, flavor)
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
suspend fun downloadUpdate(context: Context, update: AppUpdate, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
    val dir = File(context.cacheDir, "updates").apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() } // solo se guarda la última descarga
    val name = update.fileName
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

/**
 * Abre el instalador del sistema con el APK descargado (vía el FileProvider `<paquete>.share`, que debe exponer
 * `cache/updates/`).
 */
@Throws(ActivityNotFoundException::class)
fun launchInstaller(context: Context, apk: File) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", apk)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}

/**
 * Abre la pantalla donde se autoriza a la app a instalar APK. Muchos televisores no tienen la pantalla por app
 * ([Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES]): se prueba después Seguridad y, por último, Ajustes. `false` si no se
 * pudo abrir ninguna.
 */
fun openInstallPermissionSettings(context: Context): Boolean {
    val candidates = listOf(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()),
        Intent(Settings.ACTION_SECURITY_SETTINGS),
        Intent(Settings.ACTION_SETTINGS),
    )
    return candidates.any { intent ->
        try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
