package app.ondara.core.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

/** Única configuración de red de Ondara: Ktor (motor OkHttp) + kotlinx.serialization. */
object HttpClientFactory {
    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
        coerceInputValues = true
    }

    /** OkHttp compartido por Ktor, Coil, Media3 y NewPipe (un solo pool de conexiones). */
    fun okHttp(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .dns(StableFamilyDns())
        // Sin "happy eyeballs": se respeta el orden de [StableFamilyDns] en cada conexión.
        .fastFallback(false)
        // HTTP sin cifrar solo hacia servidores y extensiones del usuario, también tras redirecciones.
        .addInterceptor(CleartextInterceptor())
        .addNetworkInterceptor(CleartextInterceptor())
        .build()

    fun create(okHttp: OkHttpClient): HttpClient = HttpClient(OkHttp) {
        engine { preconfigured = okHttp }
        configure()
    }

    /** Para tests: mismo pipeline sobre un motor falso (`MockEngine`). */
    fun create(engine: HttpClientEngine): HttpClient = HttpClient(engine) { configure() }

    private fun io.ktor.client.HttpClientConfig<*>.configure() {
        expectSuccess = true
        install(ContentNegotiation) { json(json) }
        install(ContentEncoding) { gzip(); deflate() }
        install(HttpTimeout) {
            requestTimeoutMillis = 25_000
            connectTimeoutMillis = 15_000
        }
        install(HttpRequestRetry) {
            retryOnServerErrors(maxRetries = 1)
            exponentialDelay()
        }
    }
}

/**
 * IPv4 primero y luego IPv6, en ese orden. YouTube firma cada enlace de audio para la IP que lo pidió
 * (`ip=`): si el enlace salía por IPv6 y el audio por IPv4 (o al revés) en una red de doble pila, el
 * servidor respondía 403 y la canción quedaba en «La reproducción falló temporalmente». IPv6 queda
 * como respaldo si IPv4 no conecta, y en redes solo IPv6 se usa tal cual. O(a) con a direcciones.
 */
class StableFamilyDns(private val system: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        system.lookup(hostname).sortedBy { if (it is Inet4Address) 0 else 1 }
}
