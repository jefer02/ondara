package app.ondara.playback

import app.ondara.core.database.CanvasCacheDao
import app.ondara.core.database.CanvasCacheEntity
import app.ondara.core.model.Canvas
import app.ondara.core.model.CanvasSource
import app.ondara.source.canvas.CanvasEntry
import app.ondara.source.canvas.CanvasResult
import app.ondara.source.canvas.CanvasStore
import javax.inject.Inject

class RoomCanvasStore @Inject constructor(private val dao: CanvasCacheDao) : CanvasStore {
    override suspend fun get(key: String): CanvasEntry? {
        val row = dao.get(key) ?: return null
        val result = row.url?.let { url ->
            val source = CanvasSource.entries.find { it.name == row.source } ?: return null
            val canvas = Canvas(row.songId.orEmpty(), url, source, row.clipStartMs ?: 0, row.clipEndMs, row.width ?: 0, row.height ?: 0)
            CanvasResult(canvas, row.artist.orEmpty(), row.urlExpiresAtMs ?: return null)
        }
        return CanvasEntry(result, row.expiresAtMs)
    }

    override suspend fun put(key: String, entry: CanvasEntry) {
        val result = entry.result
        val canvas = result?.canvas
        dao.put(CanvasCacheEntity(
            key, entry.expiresAtMs, canvas?.songId, canvas?.url, canvas?.source?.name, result?.artist,
            result?.expiresAtMs, canvas?.clipStartMs, canvas?.clipEndMs, canvas?.width, canvas?.height,
        ))
    }

    override suspend fun remove(key: String) = dao.remove(key)
}
