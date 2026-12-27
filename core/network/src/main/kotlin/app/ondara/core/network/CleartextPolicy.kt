package app.ondara.core.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.net.UnknownServiceException
import java.util.concurrent.ConcurrentHashMap

/**
 * Hosts a los que Ondara puede hablar por HTTP sin cifrar: solo los servidores y extensiones que configuró el usuario
 * (y el que está probando antes de guardarlo). La configuración de red del sistema permite HTTP en general porque no
 * admite rangos de IP; esta lista lo restringe en el cliente. Comparación sin mayúsculas, O(1).
 */
object CleartextPolicy {
    private val configured = ConcurrentHashMap<String, Set<String>>()
    private val testing = ConcurrentHashMap<String, Int>()

    /**
     * Hosts `http://` de [urls] para el origen [source] (`servers`, `extension`), sustituyendo los anteriores de ese
     * origen; las URLs `https://` se ignoran. O(n).
     */
    fun configure(source: String, urls: Collection<String>) {
        configured[source] = urls.mapNotNull(::cleartextHost).toSet()
    }

    /** Permite HTTP hacia el host de [url] solo mientras dura [block] (probar un servidor antes de guardarlo). */
    suspend fun <T> whileTesting(url: String, block: suspend () -> T): T {
        val host = cleartextHost(url) ?: return block()
        testing.merge(host, 1, Int::plus)
        try {
            return block()
        } finally {
            testing.computeIfPresent(host) { _, n -> (n - 1).takeIf { it > 0 } }
        }
    }

    fun isAllowed(host: String): Boolean = host.lowercase().let { h -> testing.containsKey(h) || configured.values.any { h in it } }

    private fun cleartextHost(url: String): String? =
        url.trim().toHttpUrlOrNull()?.takeIf { !it.isHttps }?.host?.lowercase()
}

/**
 * Corta cualquier petición `http://` a un host que el usuario no configuró. Va como interceptor de aplicación (la
 * petición inicial) y de red (cada salto de una redirección, antes de escribir la petición): una respuesta HTTPS que
 * redirige a HTTP no puede sacar datos sin cifrar hacia otro sitio.
 */
class CleartextInterceptor(private val allowed: (String) -> Boolean = CleartextPolicy::isAllowed) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val url = chain.request().url
        if (!url.isHttps && !allowed(url.host)) {
            throw UnknownServiceException("Conexión sin cifrar bloqueada hacia ${url.host}: solo se permite HTTP con servidores que hayas añadido")
        }
        return chain.proceed(chain.request())
    }
}
