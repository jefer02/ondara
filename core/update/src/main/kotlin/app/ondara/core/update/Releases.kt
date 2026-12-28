package app.ondara.core.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val RELEASES_API = "https://api.github.com/repos/jefer02/ondara/releases/latest"
private const val DOWNLOAD_PREFIX = "https://github.com/jefer02/ondara/releases/download/"
internal const val CHECKSUMS = "SHA256SUMS.txt"
private const val MAX_NOTES = 10
private val updateJson = Json { ignoreUnknownKeys = true }

/**
 * Qué APK busca cada app en el release. El teléfono sigue buscando `Ondara-<versión>.apk` (no cambiar: lo usan las
 * versiones ya instaladas); la TV, `Ondara-TV-<versión>.apk`. Mismo release, misma versión y misma clave de firma.
 */
enum class ApkFlavor(private val prefix: String) {
    PHONE("Ondara-"),
    TV("Ondara-TV-"),
    ;

    fun fileName(version: String) = "$prefix$version.apk"
}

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

/**
 * Versión disponible. [checksumUrl]: `SHA256SUMS.txt` del mismo release, si existe; el APK descargado debe coincidir.
 * [notes]: novedades del release (viñetas de su descripción), para enseñarlas antes de actualizar.
 */
data class AppUpdate(
    val version: String,
    val downloadUrl: String,
    val checksumUrl: String? = null,
    val notes: List<String> = emptyList(),
    val fileName: String = ApkFlavor.PHONE.fileName(version),
)

sealed interface UpdateCheck {
    data object Checking : UpdateCheck
    data object Current : UpdateCheck
    data object Failed : UpdateCheck
    data class Available(val update: AppUpdate) : UpdateCheck
}

/** Viñetas (`- ` o `* `) de la descripción de un release, sin formato Markdown. O(n). */
fun releaseHighlights(body: String?): List<String> = body.orEmpty().lineSequence()
    .map { it.trim() }
    .filter { it.startsWith("- ") || it.startsWith("* ") }
    .map { it.drop(2).replace("**", "").replace("`", "").trim() }
    .filter { it.isNotEmpty() }
    .take(MAX_NOTES)
    .toList()

/** O(n) en el tamaño del JSON. Solo acepta versiones estables y APK del repositorio oficial. */
fun parseAppUpdate(body: String, installedCode: Int, flavor: ApkFlavor = ApkFlavor.PHONE): AppUpdate? {
    val release = updateJson.decodeFromString<GithubRelease>(body)
    if (release.draft || release.prerelease) return null
    val match = Regex("v(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})\\.(0|[1-9][0-9]{0,2})")
        .matchEntire(release.tag) ?: return null
    val (major, minor, patch) = match.destructured
    val code = major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()
    if (code <= installedCode) return null
    val version = release.tag.removePrefix("v")
    val name = flavor.fileName(version)
    val url = "$DOWNLOAD_PREFIX${release.tag}/$name"
    val sumsUrl = "$DOWNLOAD_PREFIX${release.tag}/$CHECKSUMS"
    val sums = release.assets.firstOrNull { it.name == CHECKSUMS && it.downloadUrl == sumsUrl }?.downloadUrl
    return release.assets.firstOrNull { it.name == name && it.downloadUrl == url }
        ?.let { AppUpdate(version, url, sums, releaseHighlights(release.body), name) }
}

/** Hash esperado de [fileName] en un `SHA256SUMS.txt` (formato de `sha256sum`). O(n). */
fun expectedSha256(sums: String, fileName: String): String? = sums.lineSequence()
    .map { it.trim().split(Regex("\\s+\\*?"), limit = 2) }
    .firstOrNull { it.size == 2 && it[1] == fileName && it[0].matches(Regex("[0-9a-fA-F]{64}")) }
    ?.get(0)?.lowercase()

/** Distingue errores de consulta de una versión ya instalada. O(n) en el JSON. */
fun parseUpdateCheck(statusCode: Int, body: String?, installedCode: Int, flavor: ApkFlavor = ApkFlavor.PHONE): UpdateCheck {
    if (statusCode == 404) return UpdateCheck.Current // Aún no hay una versión publicada.
    if (statusCode !in 200..299 || body.isNullOrBlank()) return UpdateCheck.Failed
    return try {
        parseAppUpdate(body, installedCode, flavor)?.let(UpdateCheck::Available) ?: UpdateCheck.Current
    } catch (_: IllegalArgumentException) {
        UpdateCheck.Failed
    }
}
