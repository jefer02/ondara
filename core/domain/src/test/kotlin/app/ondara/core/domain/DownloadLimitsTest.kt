package app.ondara.core.domain

import app.ondara.core.model.DownloadRejection
import app.ondara.core.model.DownloadUsage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class DownloadLimitsTest {
    private val gb = DownloadLimits.BYTES_PER_GB

    @Test
    fun `sin limite acepta todo`() {
        val usage = DownloadUsage(songs = 9_999, limitSongs = 0)
        assertEquals(Int.MAX_VALUE, DownloadLimits.freeSlots(usage))
        assertEquals(50, DownloadLimits.acceptedNew(50, usage, freeSpace = Long.MAX_VALUE))
        assertEquals(DownloadRejection.NONE, DownloadLimits.rejectionOf(usage, Long.MAX_VALUE, 0))
    }

    @Test
    fun `el limite de canciones recorta el lote y avisa`() {
        val usage = DownloadUsage(songs = 9_998, limitSongs = 10_000)
        val accepted = DownloadLimits.acceptedNew(5, usage, freeSpace = Long.MAX_VALUE)
        assertEquals(2, accepted)
        assertEquals(DownloadRejection.SONG_LIMIT, DownloadLimits.rejectionOf(usage, Long.MAX_VALUE, 3))
    }

    @Test
    fun `al llegar al limite no entra ninguna`() {
        val usage = DownloadUsage(songs = 10_000, limitSongs = 10_000)
        assertEquals(0, DownloadLimits.acceptedNew(3, usage, freeSpace = Long.MAX_VALUE))
        assertEquals(0, DownloadLimits.freeSlots(usage))
    }

    @Test
    fun `el tope de bytes bloquea antes que el de canciones`() {
        val reached = DownloadUsage(songs = 10, bytes = 10 * gb, limitSongs = 10_000, limitBytes = 10 * gb)
        assertEquals(0, DownloadLimits.acceptedNew(2, reached, freeSpace = Long.MAX_VALUE))
        assertEquals(DownloadRejection.STORAGE_LIMIT, DownloadLimits.rejectionOf(reached, Long.MAX_VALUE, 2))
        val half = DownloadUsage(songs = 10, bytes = 5 * gb, limitSongs = 10_000, limitBytes = 10 * gb)
        assertEquals(5 * gb, DownloadLimits.byteBudget(half))
    }

    @Test
    fun `sin espacio en disco tampoco empieza`() {
        val usage = DownloadUsage(songs = 1, limitSongs = 0)
        assertEquals(0, DownloadLimits.acceptedNew(2, usage, freeSpace = 512 * 1024))
        assertEquals(DownloadRejection.NO_SPACE, DownloadLimits.rejectionOf(usage, 512 * 1024, 2))
    }

    @Test
    fun `el tope en GB se convierte en bytes y 0 es ilimitado`() {
        assertEquals(10 * gb, DownloadLimits.byteLimit(10))
        assertEquals(0, DownloadLimits.byteLimit(0))
        assertEquals(Long.MAX_VALUE, DownloadLimits.byteBudget(DownloadUsage(limitBytes = 0)))
    }
}
