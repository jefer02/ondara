package app.ondara.core.network

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.InetSocketAddress
import java.net.UnknownServiceException
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/** A2: HTTP sin cifrar solo hacia los servidores del usuario, también tras redirecciones. */
class CleartextPolicyTest {
    private lateinit var plain: HttpServer
    private val hits = mutableListOf<String>()

    @BeforeEach fun start() {
        plain = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange -> hits += exchange.requestURI.toString(); reply(exchange, 200, "ok") }
            start()
        }
    }

    @AfterEach fun stop() {
        plain.stop(0)
        CleartextPolicy.configure("servers", emptyList())
        CleartextPolicy.configure("test", emptyList())
    }

    private val port get() = plain.address.port
    private val client: OkHttpClient = HttpClientFactory.okHttp()

    private fun get(client: OkHttpClient, url: String) = client.newCall(Request.Builder().url(url).build()).execute().use { it.code }

    @Test fun `un servidor configurado por http conecta`() {
        CleartextPolicy.configure("servers", listOf("http://127.0.0.1:$port", "https://seguro.example"))
        assertEquals(200, get(client, "http://127.0.0.1:$port/rest/ping.view"))
        assertEquals(listOf("/rest/ping.view"), hits)
    }

    @Test fun `un host no configurado no recibe nada por http`() {
        CleartextPolicy.configure("servers", listOf("http://otro.example:4533"))
        val error = assertThrows<UnknownServiceException> { get(client, "http://127.0.0.1:$port/rest/ping.view") }
        assertTrue(error.message!!.contains("127.0.0.1"))
        assertTrue(hits.isEmpty())
    }

    @Test fun `probar un servidor antes de guardarlo lo permite solo durante la prueba`() = runBlocking {
        val url = "http://127.0.0.1:$port"
        assertEquals(200, CleartextPolicy.whileTesting(url) { get(client, "$url/rest/ping.view") })
        assertFalse(CleartextPolicy.isAllowed("127.0.0.1"))
        assertThrows<UnknownServiceException> { get(client, "$url/rest/ping.view") }
        Unit
    }

    @Test fun `una redirección de https a http hacia un host no configurado se corta`(@TempDir dir: File) {
        val tls = selfSigned(dir)
        val secure = HttpsServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            httpsConfigurator = HttpsConfigurator(tls.first)
            createContext("/") { exchange ->
                exchange.responseHeaders.add("Location", "http://127.0.0.1:$port/robado?t=token")
                reply(exchange, 302, "")
            }
            start()
        }
        try {
            val trusting = client.newBuilder()
                .sslSocketFactory(tls.first.socketFactory, tls.second)
                .hostnameVerifier { _, _ -> true }
                .build()
            assertThrows<UnknownServiceException> { get(trusting, "https://127.0.0.1:${secure.address.port}/cover") }
            assertTrue(hits.isEmpty(), "la petición sin cifrar no debe llegar al destino")
            // El mismo salto hacia un servidor que el usuario sí configuró se sigue.
            CleartextPolicy.configure("test", listOf("http://127.0.0.1:$port"))
            assertEquals(200, get(trusting, "https://127.0.0.1:${secure.address.port}/cover"))
            assertEquals(listOf("/robado?t=token"), hits)
        } finally {
            secure.stop(0)
        }
    }

    private fun reply(exchange: HttpExchange, code: Int, body: String) {
        val bytes = body.toByteArray()
        exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
        exchange.close()
    }

    /** Certificado autofirmado generado con `keytool` del propio JDK (sin dependencias nuevas). */
    private fun selfSigned(dir: File): Pair<SSLContext, X509TrustManager> {
        val store = File(dir, "tls.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val process = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "test", "-keyalg", "RSA", "-keysize", "2048", "-validity", "2",
            "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1", "-storetype", "PKCS12",
            "-keystore", store.path, "-storepass", "changeit", "-keypass", "changeit",
        ).redirectErrorStream(true).start()
        check(process.waitFor(60, TimeUnit.SECONDS) && process.exitValue() == 0) { process.inputStream.bufferedReader().readText() }
        val keys = KeyStore.getInstance("PKCS12").apply { store.inputStream().use { load(it, "changeit".toCharArray()) } }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keys, "changeit".toCharArray()) }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        val trust = tmf.trustManagers.filterIsInstance<X509TrustManager>().single()
        val context = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, arrayOf(trust), null) }
        return context to trust
    }
}
