package app.ondara.core.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ArtworkCandidatesTest {
    @Test
    fun `miniatura de video de YouTube en grande prueba maxres y luego la original`() {
        val hq = "https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg?sqp=xyz"
        assertEquals(
            listOf("https://i.ytimg.com/vi/abcdefghijk/maxresdefault.jpg", "https://i.ytimg.com/vi/abcdefghijk/hq720.jpg", hq),
            artworkCandidates(hq, 1080),
        )
        assertEquals(listOf(hq), artworkCandidates(hq, 160))
    }

    @Test
    fun `portadas de Google conservan el cambio de tamano`() {
        assertEquals(listOf("https://lh3.googleusercontent.com/x=w1080-h1080-l90"), artworkCandidates("https://lh3.googleusercontent.com/x=w120-h120-l90", 1080))
        assertEquals(listOf("https://ejemplo.com/a.jpg"), artworkCandidates("https://ejemplo.com/a.jpg", 1080))
    }
}
