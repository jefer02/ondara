package app.ondara.core.network

import java.net.InetAddress
import okhttp3.Dns
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StableFamilyDnsTest {
    private fun address(text: String) = InetAddress.getByName(text)

    @Test
    fun `IPv4 va primero y conserva IPv6 como respaldo`() {
        val system = Dns { listOf(address("2001:db8::1"), address("192.0.2.1"), address("2001:db8::2"), address("192.0.2.2")) }
        val ordered = StableFamilyDns(system).lookup("rr1---sn.googlevideo.com").map { it.hostAddress }
        assertEquals(listOf("192.0.2.1", "192.0.2.2", "2001:db8:0:0:0:0:0:1", "2001:db8:0:0:0:0:0:2"), ordered)
    }

    @Test
    fun `una red solo IPv6 sigue resolviendo`() {
        val system = Dns { listOf(address("2001:db8::1")) }
        assertEquals(1, StableFamilyDns(system).lookup("music.youtube.com").size)
    }

    @Test
    fun `el cliente compartido usa el orden estable sin carrera de familias`() {
        val client = HttpClientFactory.okHttp()
        assertEquals(StableFamilyDns::class, client.dns::class)
        assertEquals(false, client.fastFallback)
    }
}
