package app.ondara.core.data

import app.ondara.core.database.LocalTrack
import app.ondara.core.model.audioCodec
import app.ondara.core.model.isLosslessCodec
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class LocalAudioTest {
    private fun fixture(name: String) = checkNotNull(javaClass.getResourceAsStream("/audio/$name"))

    @Test
    fun `STREAMINFO coincide con el MD5 del PCM crudo little endian firmado`() {
        val cd = FlacStreamInfo(16, 44100, 1, "b4f27f6fef491b0bc750e9d56eee4d33")
        val studio = FlacStreamInfo(24, 96000, 1, "b55b104751863678933b4249b84c412c")
        assertEquals(cd, fixture("16.flac").use(FlacStreamInfo::read))
        assertEquals(studio, fixture("24.flac").use(FlacStreamInfo::read))
        for (file in listOf("24.wav", "sample.m4a", "sample.mp3")) assertNull(fixture(file).use(FlacStreamInfo::read))
        assertNull(FlacStreamInfo.read(byteArrayOf(0x66, 0x4c).inputStream()))
    }

    @Test
    fun `clasifica muestras sin confundir M4A con ALAC`() {
        for ((mime, codec) in mapOf("audio/mpeg" to "MP3", "audio/flac" to "FLAC", "audio/raw" to "PCM",
            "audio/alac" to "ALAC", "audio/mp4a-latm" to "AAC")) {
            assertEquals(codec, audioCodec(mime))
            assertEquals(codec in setOf("PCM", "ALAC", "FLAC"), isLosslessCodec(audioCodec(mime)))
        }
        assertEquals(false, isLosslessCodec(audioCodec("audio/mp4")))
    }

    @Test
    fun `el escaneo incremental solo abre altas y cambios y elimina las bajas`() = runTest {
        val files = mutableMapOf("A" to 1L, "B" to 1L, "C" to 1L)
        val reads = mutableListOf<String>()
        val stored = mutableMapOf<String, LocalTrack>()
        val source = object : LocalMediaSource {
            override fun ids() = files.keys.map { "local:$it" }.toSet()
            override fun changed(since: Long?) = files.filterValues { since == null || it > since }.map { (name, gen) ->
                AudioEntry(name, "", name, null, 0, 0, gen)
            }
            override fun metadata(entry: AudioEntry): LocalTrack? {
                reads += entry.uri
                if (entry.uri == "B" && entry.generation == 2L) return null
                return mockk { every { id } returns entry.id }
            }
        }
        suspend fun scan(since: Long?) = scanDelta(source, stored.keys.toList(), since,
            { rows -> rows.forEach { stored[it.id] = it } }, { ids -> ids.forEach(stored::remove) })
        scan(null)
        assertEquals(listOf("A", "B", "C"), reads)
        reads.clear()
        files.remove("A")
        files["B"] = 2
        files["C"] = 2
        files["D"] = 2
        scan(1)
        assertEquals(listOf("B", "C", "D"), reads)
        assertEquals(setOf("local:C", "local:D"), stored.keys)
    }
}
