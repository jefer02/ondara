package app.ondara.core.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ArtworkRefTest {
    private val servers = mapOf("https://music.example.org" to "srv.nd")
    private val token = "https://music.example.org/rest/getCoverArt.view?id=al%2F1&size=600&u=ana&t=abc&s=f00&v=1.16.1&c=Ondara&f=json"
    private val plain = "https://music.example.org/rest/getCoverArt.view?u=ana&p=enc:7077&v=1.16.1&c=Ondara&id=al-2"

    @Test fun `ida y vuelta con ids raros`() {
        val ref = ArtworkRef.of("srv.nd", "al/1 ñ?&")
        assertTrue(ArtworkRef.isRef(ref))
        assertEquals("srv.nd" to "al/1 ñ?&", ArtworkRef.parse(ref))
        assertNull(ArtworkRef.parse("https://i.ytimg.com/a.jpg"))
        assertNull(ArtworkRef.parse("ondara-cover://srv.nd/"))
    }

    @Test fun `las URLs firmadas de un servidor conocido pasan a referencia`() {
        assertEquals(ArtworkRef.of("srv.nd", "al/1"), ArtworkRef.sanitize(token, servers))
        assertEquals(ArtworkRef.of("srv.nd", "al-2"), ArtworkRef.sanitize(plain, servers))
    }

    @Test fun `sin servidor conocido se quitan las credenciales o se usa el dueño`() {
        assertEquals(
            "https://music.example.org/rest/getCoverArt.view?id=al%2F1&size=600&v=1.16.1&c=Ondara&f=json",
            ArtworkRef.sanitize(token, emptyMap()),
        )
        assertEquals(ArtworkRef.of("srv.viejo", "al-2"), ArtworkRef.sanitize(plain, emptyMap(), provider = "srv.viejo"))
    }

    @Test fun `otras URLs no cambian`() {
        listOf(null, "https://i.ytimg.com/a.jpg", "https://music.example.org/rest/getCoverArt.view?id=1", "file:///x.jpg")
            .forEach { assertEquals(it, ArtworkRef.sanitize(it, servers)) }
    }

    @Test fun `limpia URLs dentro de un JSON`() {
        val json = """{"a":"$token","b":"$plain","c":"https://i.ytimg.com/a.jpg"}"""
        assertTrue(ArtworkRef.containsSecrets(json))
        val clean = ArtworkRef.sanitizeText(json, servers)
        assertFalse(ArtworkRef.containsSecrets(clean))
        assertEquals("""{"a":"${ArtworkRef.of("srv.nd", "al/1")}","b":"${ArtworkRef.of("srv.nd", "al-2")}","c":"https://i.ytimg.com/a.jpg"}""", clean)
    }
}
