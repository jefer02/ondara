package app.ondara.core.ui

import app.ondara.core.model.AudioQuality
import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.Song
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SpotifyDownloadTest {
    private fun song(id: String) = Song(id = id, title = id)

    private fun info(id: String, status: DownloadStatus, progress: Float) =
        DownloadInfo(song(id), status, progress, AudioQuality.HIGH, 0)

    @Test
    fun `sin descargas no hay anillo`() {
        assertNull(spotifyDownloadProgress(emptyList(), emptyMap()))
        assertNull(spotifyDownloadProgress(listOf(song("a"), song("b")), emptyMap()))
    }

    @Test
    fun `las completadas cuentan al cien por cien`() {
        val songs = listOf(song("a"), song("b"), song("c"), song("d"))
        val infos = mapOf(
            "a" to info("a", DownloadStatus.COMPLETED, 1f),
            "b" to info("b", DownloadStatus.COMPLETED, 1f),
            "c" to info("c", DownloadStatus.DOWNLOADING, 0.5f),
        )
        assertEquals(0.625f, spotifyDownloadProgress(songs, infos))
    }

    @Test
    fun `una cola sin avanzar devuelve cero`() {
        val songs = listOf(song("a"), song("b"))
        val infos = mapOf("a" to info("a", DownloadStatus.QUEUED, 0f))
        assertEquals(0f, spotifyDownloadProgress(songs, infos))
    }

    @Test
    fun `sin descargas activas no hay anillo aunque falten canciones`() {
        val songs = listOf(song("a"), song("b"))
        val infos = mapOf(
            "a" to info("a", DownloadStatus.COMPLETED, 1f),
            "b" to info("b", DownloadStatus.FAILED, 0f),
        )
        assertNull(spotifyDownloadProgress(songs, infos))
    }

    @Test
    fun `el progreso se acota entre cero y uno`() {
        val songs = listOf(song("a"), song("b"))
        val infos = mapOf(
            "a" to info("a", DownloadStatus.DOWNLOADING, 1f),
            "b" to info("b", DownloadStatus.COMPLETED, 1f),
        )
        assertEquals(1f, spotifyDownloadProgress(songs, infos))
    }
}
