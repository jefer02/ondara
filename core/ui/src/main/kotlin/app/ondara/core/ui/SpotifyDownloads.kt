package app.ondara.core.ui

import app.ondara.core.model.DownloadInfo
import app.ondara.core.model.DownloadStatus
import app.ondara.core.model.Song

/**
 * Progreso 0..1 de una lista de Spotify, contando al 100 % las canciones ya completadas.
 *
 * `null` cuando no hay ninguna descarga en curso (todas completadas, fallidas o sin empezar),
 * para que la cabecera muestre la flecha normal en vez de un anillo parado.
 */
fun spotifyDownloadProgress(songs: List<Song>, infos: Map<String, DownloadInfo>): Float? {
    if (songs.isEmpty()) return null
    val active = songs.count { song ->
        val status = infos[song.id]?.status
        status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING
    }
    if (active == 0) return null
    val completed = songs.count { infos[it.id]?.status == DownloadStatus.COMPLETED }
    val partial = songs.sumOf { song ->
        val info = infos[song.id] ?: return@sumOf 0.0
        if (info.status == DownloadStatus.QUEUED || info.status == DownloadStatus.DOWNLOADING) info.progress.toDouble() else 0.0
    }
    return ((completed + partial) / songs.size).toFloat().coerceIn(0f, 1f)
}
