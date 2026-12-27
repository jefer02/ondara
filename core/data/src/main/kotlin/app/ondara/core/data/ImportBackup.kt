package app.ondara.core.data

import androidx.room.withTransaction
import app.ondara.core.database.OndaraDatabase
import app.ondara.core.database.LibraryDao
import app.ondara.core.database.PlaylistEntity
import app.ondara.core.database.toEntity
import app.ondara.core.domain.CsvParser
import app.ondara.core.domain.ImportRepository
import app.ondara.core.domain.ImportResult
import app.ondara.core.model.MusicItem
import app.ondara.core.model.SearchFilter
import app.ondara.core.model.Song
import app.ondara.source.innertube.InnerTubeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ImportRepositoryImpl @Inject constructor(
    private val innerTube: InnerTubeClient,
    private val database: OndaraDatabase,
    private val dao: LibraryDao,
) : ImportRepository {
    override suspend fun importYouTubePlaylist(urlOrId: String): ImportResult = withContext(Dispatchers.IO) {
        val id = playlistIdFrom(urlOrId) ?: throw IllegalArgumentException("No se reconoce el enlace de la playlist")
        val page = innerTube.playlist(id, maxSongs = Int.MAX_VALUE)
        require(page.songs.isNotEmpty()) { "La playlist está vacía o es privada (inicia sesión para importarla)" }
        val songs = page.songs.distinctBy(Song::id)
        val localId = save("youtube:$id", page.playlist.title.ifBlank { "Importada" }, songs)
        ImportResult(localId, songs.size, page.songs.size)
    }

    /**
     * Busca cada fila en el catálogo con hasta 4 peticiones en paralelo.
     * O(n) búsquedas de red para n filas; el orden original se conserva.
     */
    override suspend fun importCsv(name: String, csv: String, onProgress: (Int, Int) -> Unit): ImportResult = withContext(Dispatchers.IO) {
        val tracks = CsvParser.tracks(csv)
        require(tracks.isNotEmpty()) { "El CSV no contiene canciones" }
        val gate = Semaphore(4)
        val done = AtomicInteger()
        val matches: List<Song?> = coroutineScope {
            tracks.map { track ->
                async {
                    gate.withPermit {
                        val result = innerTube.search("${track.title} ${track.artist}".trim(), SearchFilter.SONGS)
                        onProgress(done.incrementAndGet(), tracks.size)
                        result.items.firstNotNullOfOrNull { (it as? MusicItem.SongItem)?.song }
                    }
                }
            }.awaitAll()
        }
        val songs = matches.filterNotNull().distinctBy { it.id }
        require(songs.isNotEmpty()) { "No se encontraron canciones del CSV en YouTube Music" }
        val signature = buildString {
            append(name.trim().length).append(':').append(name.trim())
            tracks.forEach { append(it.title.length).append(':').append(it.title).append(it.artist.length).append(':').append(it.artist) }
        }
        val id = save("csv:$signature", name, songs)
        ImportResult(id, songs.size, tracks.size)
    }

    private suspend fun save(identity: String, name: String, songs: List<Song>): String = database.withTransaction {
        val id = "local_import_" + UUID.nameUUIDFromBytes(identity.encodeToByteArray())
        val existing = dao.playlistEntity(id)
        dao.upsertSongs(songs.map { it.toEntity() })
        dao.upsertPlaylist(existing ?: PlaylistEntity(id, name.trim().ifEmpty { "Importada" }, System.currentTimeMillis()))
        dao.replacePlaylistSongs(id, songs.map(Song::id))
        id
    }

    companion object {
        private val LIST_PARAM = Regex("""[?&]list=([A-Za-z0-9_-]+)""")
        private val RAW_ID = Regex("""^(VL)?(PL|RD|OLAK|LM|UU|FL)[A-Za-z0-9_-]+$""")

        fun playlistIdFrom(input: String): String? {
            val text = input.trim()
            LIST_PARAM.find(text)?.let { return it.groupValues[1] }
            return text.takeIf(RAW_ID::matches)?.removePrefix("VL")
        }
    }
}
