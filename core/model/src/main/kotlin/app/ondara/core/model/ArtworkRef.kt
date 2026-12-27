package app.ondara.core.model

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Referencia estable y sin credenciales a la portada de un servidor propio: `ondara-cover://<proveedor>/<id>`.
 *
 * Subsonic autentica cada petición en la propia URL (`u`, `t`, `s` o `p=enc:`). Guardar esa URL en Room o en el
 * backup filtraba el acceso al servidor, y como la sal cambia en cada petición la caché de imágenes nunca la reutilizaba.
 * Se guarda esta referencia y la URL firmada solo se calcula al descargar la imagen; la referencia es también la clave
 * de caché. Todas las operaciones son O(l) en la longitud de la URL.
 */
object ArtworkRef {
    const val SCHEME = "ondara-cover"
    private const val PREFIX = "$SCHEME://"

    /** Parámetros de autenticación de Subsonic: nunca deben guardarse. */
    private val SECRET_PARAMS = setOf("u", "t", "s", "p")
    private val COVER_ART = Regex("""https?://[^\s"'<>\\]*/rest/getCoverArt(?:\.view)?\?[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)

    fun of(providerId: String, coverId: String): String = PREFIX + providerId + "/" + URLEncoder.encode(coverId, "UTF-8")

    fun isRef(value: String?): Boolean = value?.startsWith(PREFIX) == true

    /** Proveedor e id de portada de una referencia, o `null` si [value] no es una. */
    fun parse(value: String?): Pair<String, String>? {
        if (!isRef(value)) return null
        val rest = value!!.removePrefix(PREFIX)
        val slash = rest.indexOf('/')
        if (slash <= 0 || slash == rest.lastIndex) return null
        return rest.substring(0, slash) to URLDecoder.decode(rest.substring(slash + 1), "UTF-8")
    }

    /**
     * Quita las credenciales de una URL de portada de Subsonic guardada por versiones anteriores. Si pertenece a uno de
     * los servidores configurados ([servers]: URL base → id de proveedor) se convierte en referencia; si no, se dejan
     * solo los parámetros públicos, salvo que [provider] (el dueño del elemento, p. ej. por el prefijo de su id) permita
     * formar la referencia. Cualquier otra URL se devuelve igual.
     */
    fun sanitize(url: String?, servers: Map<String, String>, provider: String? = null): String? {
        if (url == null || isRef(url) || !COVER_ART.matches(url)) return url
        val base = url.substringBefore('?')
        val params = url.substringAfter('?').split('&').filter { it.isNotEmpty() }
        val secret = params.any { it.substringBefore('=') in SECRET_PARAMS }
        if (!secret) return url
        val id = params.firstOrNull { it.substringBefore('=') == "id" }?.substringAfter('=')?.let { URLDecoder.decode(it, "UTF-8") }
        val owner = servers.entries.firstOrNull { (root, _) -> base.startsWith(root.trimEnd('/') + "/rest/", ignoreCase = true) }?.value
            ?: provider
        if (id != null && owner != null) return of(owner, id)
        val public = params.filterNot { it.substringBefore('=') in SECRET_PARAMS }
        return if (public.isEmpty()) base else base + "?" + public.joinToString("&")
    }

    /** Aplica [sanitize] a cada URL de portada de Subsonic que aparezca dentro de un JSON guardado. */
    fun sanitizeText(text: String, servers: Map<String, String>): String =
        if (!text.contains("getCoverArt", ignoreCase = true)) text
        else COVER_ART.replace(text) { sanitize(it.value, servers) ?: it.value }

    /** `true` si [text] aún contiene credenciales de Subsonic en alguna URL de portada. */
    fun containsSecrets(text: String): Boolean = COVER_ART.findAll(text).any { match ->
        match.value.substringAfter('?').split('&').any { it.substringBefore('=') in SECRET_PARAMS }
    }
}
