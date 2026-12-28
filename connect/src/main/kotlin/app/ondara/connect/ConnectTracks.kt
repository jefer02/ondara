package app.ondara.connect

import app.ondara.core.connect.protocol.Limits
import app.ondara.core.connect.protocol.PublicIds
import app.ondara.core.connect.protocol.Track
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.Song

/**
 * Conversión entre canciones de Ondara y pistas del protocolo. Regla de seguridad: solo un videoId público de YouTube
 * lleva id y portada. Una canción local (`local:`) o de un servidor propio (`srv.`) se muestra con título y artista,
 * pero sin id ni portada (sus direcciones pueden llevar tokens del servidor).
 */
fun Song.publicTrack(): Track? = if (PublicIds.isVideoId(id)) displayTrack() else null

/** Pista para mostrar en la otra pantalla (siempre válida para [app.ondara.core.connect.protocol.Validation]). */
fun Song.displayTrack(): Track {
    val public = PublicIds.isVideoId(id)
    return Track(
        id = id.takeIf { public },
        title = title.clean(),
        artist = artistLine.clean(),
        album = album?.title?.clean()?.ifBlank { null },
        artworkUrl = if (public) PublicIds.artworkOrNull(thumbnailUrl) else null,
        durationMs = (durationSec.toLong() * MS).coerceIn(0, Limits.MAX_POSITION_MS),
        video = videoType == MusicVideoType.OFFICIAL_VIDEO || videoType == MusicVideoType.USER_VIDEO,
    )
}

/** Canción para el reproductor de la TV a partir de una pista ya validada (id público). */
fun Track.toSong(fallbackId: String? = null): Song = Song(
    id = id ?: fallbackId.orEmpty(),
    title = title,
    artists = if (artist.isBlank()) emptyList() else listOf(ArtistRef(null, artist)),
    durationSec = (durationMs / MS).toInt(),
    thumbnailUrl = artworkUrl,
    videoType = if (video) MusicVideoType.OFFICIAL_VIDEO else MusicVideoType.UNKNOWN,
)

private fun String.clean() = filterNot { it.isISOControl() || it == '\u2028' || it == '\u2029' }.take(Limits.TITLE_CHARS)

private const val MS = 1000L
