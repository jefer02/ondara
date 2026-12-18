package app.ondara.core.domain.taste

import app.ondara.core.domain.artistKey
import app.ondara.core.domain.songKey
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.PersonalizationSettings
import app.ondara.core.model.PlayEvent
import app.ondara.core.model.RecommendationReason
import app.ondara.core.model.Song
import app.ondara.core.model.TasteFeedback
import app.ondara.core.model.TasteProfile
import app.ondara.core.model.TasteSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TasteEngineTest {
    private val now = 1_800_000_000_000L
    private val day = 24L * 3_600_000

    private fun song(id: String, artist: String, title: String = "Tema $id") = Song(id, title, listOf(ArtistRef("UC$artist", artist)), durationSec = 200)

    @Test
    fun `usuario nuevo sin datos da perfil vacío y el ranking no falla`() {
        val profile = TasteProfileBuilder.build(emptyList(), emptyList(), emptyList(), TasteFeedback(), now)
        assertTrue(profile.isEmpty)
        val ranked = RecommendationRanker.rank(listOf(Candidate(song("a", "X"), CandidateOrigin.DISCOVERY)), profile, 5)
        assertEquals(1, ranked.size)
        assertEquals(RecommendationReason.DISCOVERY, ranked.single().reason)
    }

    @Test
    fun `escuchas recientes pesan más que las antiguas`() {
        val events = listOf(PlayEvent(song("1", "Nuevo"), now - day)) + List(1) { PlayEvent(song("2", "Viejo"), now - 400 * day) }
        val profile = TasteProfileBuilder.build(events, emptyList(), emptyList(), TasteFeedback(), now)
        assertTrue(profile.artists.getValue(artistKey("Nuevo")) > (profile.artists[artistKey("Viejo")] ?: 0f))
    }

    @Test
    fun `la misma canción en Spotify y YouTube no cuenta doble`() {
        val shared = song("yt1", "Banda", "Canción")
        val spotifyCopy = shared.copy(id = "yt1b")
        val other = song("o", "Otra", "Distinta")
        val profile = TasteProfileBuilder.build(
            emptyList(),
            listOf(
                LibrarySignal(TasteSource.YOUTUBE, listOf(shared), 1f),
                LibrarySignal(TasteSource.SPOTIFY, listOf(spotifyCopy), 1f),
                LibrarySignal(TasteSource.FAVORITES, listOf(other), 1f),
            ),
            emptyList(), TasteFeedback(), now,
        )
        assertEquals(profile.artists.getValue(artistKey("Banda")), profile.artists.getValue(artistKey("Otra")), 1e-4f)
        assertEquals(setOf(TasteSource.YOUTUBE, TasteSource.SPOTIFY, TasteSource.FAVORITES), profile.sources)
    }

    @Test
    fun `reinicio del perfil ignora lo escuchado antes`() {
        val events = listOf(PlayEvent(song("1", "A"), now - 2 * day))
        val profile = TasteProfileBuilder.build(events, emptyList(), emptyList(), TasteFeedback(resetAt = now - day), now)
        assertTrue(profile.isEmpty)
    }

    @Test
    fun `un solo salto no vuelca el perfil`() {
        val events = List(10) { PlayEvent(song("$it", "Fav"), now - it * day) }
        val base = TasteProfileBuilder.build(events, emptyList(), emptyList(), TasteFeedback(), now)
        val skipped = TasteProfileBuilder.build(events, emptyList(), emptyList(), TasteFeedback(artistSkips = mapOf(artistKey("Fav") to 1)), now)
        assertEquals(base.artists.getValue(artistKey("Fav")), skipped.artists.getValue(artistKey("Fav")), 1e-4f)
    }

    @Test
    fun `no me interesa y escuchado hace poco se excluyen y las versiones repetidas entran una vez`() {
        val disliked = song("d", "A")
        val recent = song("r", "B")
        val original = song("o", "C", "Luz")
        val live = song("l", "C", "Luz (En vivo)")
        val profile = TasteProfile(
            artists = mapOf(artistKey("C") to 1f),
            recentSongIds = setOf("r"),
            feedback = TasteFeedback(dislikedSongs = mapOf(disliked.songKey() to now)),
        )
        val ranked = RecommendationRanker.rank(
            listOf(disliked, recent, original, live).mapIndexed { i, s -> Candidate(s, CandidateOrigin.PROFILE, i) }, profile, 10,
        )
        assertEquals(listOf("o"), ranked.map { it.song.id })
    }

    @Test
    fun `MMR evita más de dos seguidas del mismo artista`() {
        val profile = TasteProfile(artists = mapOf(artistKey("Top") to 1f, artistKey("B") to 0.2f, artistKey("C") to 0.2f))
        val candidates = List(6) { Candidate(song("t$it", "Top"), CandidateOrigin.PROFILE, it) } +
            listOf(Candidate(song("b", "B"), CandidateOrigin.PROFILE, 7), Candidate(song("c", "C"), CandidateOrigin.PROFILE, 8))
        val artists = RecommendationRanker.rank(candidates, profile, 8).map { it.song.artists.first().name }
        assertTrue(artists.windowed(3).none { w -> w.distinct().size == 1 }, artists.toString())
        assertTrue("B" in artists && "C" in artists)
    }

    @Test
    fun `menos de este artista lo baja y la razón refleja la señal dominante`() {
        val profile = TasteProfile(
            artists = mapOf(artistKey("Amado") to 1f, artistKey("Cansino") to 1f),
            artistNames = mapOf(artistKey("Amado") to "Amado"),
            feedback = TasteFeedback(lessArtists = mapOf(artistKey("Cansino") to now)),
        )
        val ranked = RecommendationRanker.rank(
            listOf(Candidate(song("c", "Cansino"), CandidateOrigin.DISCOVERY), Candidate(song("a", "Amado"), CandidateOrigin.DISCOVERY)), profile, 2,
        )
        assertEquals("a", ranked.first().song.id)
        assertEquals("Porque escuchaste a Amado", ranked.first().reasonText)
    }

    @Test
    fun `los pesos activos se renormalizan y el descubrimiento escala con el ajuste`() {
        val profile = TasteProfile(artists = mapOf("x" to 1f))
        val low = RecommendationRanker.activeWeights(profile, ListeningContext(), emptyList(), RankingWeights(), PersonalizationSettings(discovery = 0), emptyMap())
        val high = RecommendationRanker.activeWeights(profile, ListeningContext(), emptyList(), RankingWeights(), PersonalizationSettings(discovery = 2), emptyMap())
        val sum = high.artist + high.related + high.recent + high.genre + high.library + high.context + high.discovery + high.novelty
        assertEquals(1f, sum, 1e-4f)
        assertTrue(high.discovery > low.discovery)
        assertFalse(high.related > 0f)
    }
}
