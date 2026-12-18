package app.ondara.core.domain

import app.ondara.core.model.ArtistRef
import app.ondara.core.model.Song
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class DomainTest {
    @Test
    fun `shuffle keeps current first and is a permutation`() {
        for (size in 0..40) {
            for (current in listOf(-1, 0, size / 2, size - 1)) {
                val order = QueueShuffler.shuffledOrder(size, current, Random(size * 31L + current))
                assertEquals((0 until size).toList(), order.sorted())
                if (current in 0 until size) assertEquals(current, order[0])
            }
        }
    }

    @Test
    fun `shuffle is roughly uniform`() {
        // Con 4 elementos y el actual fijo quedan 3! = 6 permutaciones equiprobables.
        val counts = HashMap<List<Int>, Int>()
        val random = Random(7)
        repeat(60_000) { counts.merge(QueueShuffler.shuffledOrder(4, 2, random).toList(), 1, Int::plus) }
        assertEquals(6, counts.size)
        assertTrue(counts.values.all { it in 9_400..10_600 }, counts.toString())
    }

    @Test
    fun `csv parser handles quotes, commas and newlines`() {
        val rows = CsvParser.parse("a,\"b,1\",\"say \"\"hi\"\"\"\r\n\"multi\nline\",x,\n\n")
        assertEquals(listOf(listOf("a", "b,1", "say \"hi\""), listOf("multi\nline", "x", "")), rows)
    }

    @Test
    fun `csv tracks understand exportify headers and headerless files`() {
        val exportify = "﻿Track URI,Track Name,Album Name,Artist Name(s)\nspotify:1,\"Get Lucky\",RAM,\"Daft Punk;Pharrell\"\nspotify:2,,x,y\n"
        assertEquals(listOf(CsvParser.Track("Get Lucky", "Daft Punk")), CsvParser.tracks(exportify))
        assertEquals(listOf(CsvParser.Track("One More Time", "Daft Punk")), CsvParser.tracks("One More Time,Daft Punk"))
        assertEquals(listOf(CsvParser.Track("Solo", "")), CsvParser.tracks("Título\nSolo"))
    }

    @Test
    fun `flow queue dedupes against the current queue and falls back to history`() = runTest {
        val catalog = mockk<CatalogRepository>()
        val library = mockk<LibraryRepository>()
        every { library.history(any()) } returns flowOf(emptyList())
        coEvery { catalog.radio("seed", null) } returns listOf(song("seed"), song("a"), song("b"), song("a"), song("q"))
        coEvery { catalog.radio("b", null) } returns emptyList()
        coEvery { catalog.radio("a", null) } returns emptyList()
        val popular = listOf(song("h1"), song("b"), song("h2"))
        coEvery { library.mostPlayed(20) } returns popular
        val build = BuildFlowQueueUseCase(catalog, library).apply { random = Random(7) }
        val out = build(song("seed"), exclude = listOf("q"), limit = 10)
        assertEquals(listOf(song("a"), song("b")) + popular.shuffled(Random(7)).filter { it.id != "b" }, out)

        coEvery { library.mostPlayed(1) } returns popular.take(1)
        coEvery { catalog.radio("h1", null) } throws IllegalStateException("sin red")
        assertEquals(listOf("b", "h2"), build(null, emptyList(), 10).map { it.id }.sorted())
    }

    @Test
    fun `flow excludes recent songs from radio and most played and tries at most two extra seeds`() = runTest {
        val catalog = mockk<CatalogRepository>()
        val library = mockk<LibraryRepository>()
        every { library.history(any()) } returns flowOf(listOf(song("recent")))
        coEvery { catalog.radio("seed", null) } returns listOf(song("recent"), song("a"))
        coEvery { catalog.radio("a", null) } returns listOf(song("b"))
        coEvery { catalog.radio("b", null) } returns listOf(song("c"))
        coEvery { library.mostPlayed(20) } returns listOf(song("recent"), song("d"))

        val out = BuildFlowQueueUseCase(catalog, library)(song("seed"), emptyList(), 10)
        assertEquals(listOf("a", "b", "c", "d"), out.map { it.id })
        coVerify(exactly = 3) { catalog.radio(any(), null) }
    }

    @Test
    fun `flow excludes other versions of the seed recent songs and accepted songs`() = runTest {
        val catalog = mockk<CatalogRepository>()
        val library = mockk<LibraryRepository>()
        every { library.history(any()) } returns flowOf(listOf(song("recent")))
        coEvery { catalog.radio("seed", null) } returns listOf(
            song("video1", "seed (Official Video)"), song("video2", "Recent [Lyrics]"),
            song("audio", "Song"), song("video3", "Song (Official Video)"), song("other"),
        )

        val out = BuildFlowQueueUseCase(catalog, library)(song("seed"), emptyList(), 4)
        assertEquals(listOf("audio", "other"), out.map { it.id })
    }

    @Test
    fun `empty flow uses oldest history first and protects the latest thirty and their variants`() = runTest {
        val catalog = mockk<CatalogRepository>()
        val library = mockk<LibraryRepository>()
        val history = (1..34).map { song("$it") } + song("video", "30 (Official Video)")
        every { library.history(any()) } returns flowOf(history)
        coEvery { catalog.radio(any(), null) } returns history
        coEvery { library.mostPlayed(any()) } returns history

        val out = BuildFlowQueueUseCase(catalog, library)(song("34"), listOf("33"), 10)
        assertEquals(listOf("32", "31"), out.map { it.id })
    }

    private fun song(id: String, title: String = id) = Song(id, title, artists = listOf(ArtistRef(null, "Artista")))
}
