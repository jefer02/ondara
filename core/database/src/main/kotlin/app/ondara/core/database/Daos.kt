package app.ondara.core.database

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
abstract class LibraryDao {
    @Upsert abstract suspend fun upsertSongs(songs: List<SongEntity>)

    @Query("SELECT * FROM songs WHERE id = :id") abstract suspend fun song(id: String): SongEntity?

    // ---- Favoritos ----
    @Query("SELECT s.* FROM songs s JOIN favorites f ON f.songId = s.id ORDER BY f.addedAt DESC")
    abstract fun favorites(): Flow<List<SongEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE songId = :songId)") abstract fun isFavorite(songId: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE songId = :songId)") abstract suspend fun isFavoriteNow(songId: String): Boolean

    @Upsert abstract suspend fun addFavorite(favorite: FavoriteEntity)

    @Query("DELETE FROM favorites WHERE songId = :songId") abstract suspend fun removeFavorite(songId: String)

    @Query("SELECT * FROM favorites") abstract suspend fun allFavorites(): List<FavoriteEntity>

    // ---- Playlists ----
    @Query(
        """
        SELECT p.id, p.name, p.createdAt, p.source, p.remoteId, p.author,
               (SELECT COUNT(*) FROM playlist_songs ps WHERE ps.playlistId = p.id) AS songCount,
               COALESCE(p.thumbnailUrl, (SELECT s.thumbnailUrl FROM playlist_songs ps JOIN songs s ON s.id = ps.songId
                 WHERE ps.playlistId = p.id ORDER BY ps.position LIMIT 1)) AS thumbnailUrl
        FROM playlists p ORDER BY p.createdAt DESC
        """,
    )
    abstract fun playlists(): Flow<List<PlaylistWithCount>>

    @Query(
        """
        SELECT p.id, p.name, p.createdAt, p.source, p.remoteId, p.author,
               (SELECT COUNT(*) FROM playlist_songs ps WHERE ps.playlistId = p.id) AS songCount,
               COALESCE(p.thumbnailUrl, (SELECT s.thumbnailUrl FROM playlist_songs ps JOIN songs s ON s.id = ps.songId
                 WHERE ps.playlistId = p.id ORDER BY ps.position LIMIT 1)) AS thumbnailUrl
        FROM playlists p WHERE p.id = :id
        """,
    )
    abstract fun playlist(id: String): Flow<PlaylistWithCount?>

    @Query("SELECT s.* FROM songs s JOIN playlist_songs ps ON ps.songId = s.id WHERE ps.playlistId = :playlistId ORDER BY ps.position")
    abstract fun playlistSongs(playlistId: String): Flow<List<SongEntity>>

    @Query("SELECT * FROM playlist_songs WHERE playlistId = :playlistId ORDER BY position")
    abstract suspend fun playlistRows(playlistId: String): List<PlaylistSongEntity>

    @Query("SELECT * FROM playlists") abstract suspend fun allPlaylists(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE id = :id") abstract suspend fun playlistEntity(id: String): PlaylistEntity?

    @Upsert abstract suspend fun upsertPlaylist(playlist: PlaylistEntity)

    @Query("UPDATE playlists SET name = :name WHERE id = :id") abstract suspend fun renamePlaylist(id: String, name: String)

    @Query("DELETE FROM playlists WHERE id = :id") abstract suspend fun deletePlaylist(id: String)

    @Upsert abstract suspend fun upsertPlaylistSongs(rows: List<PlaylistSongEntity>)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :playlistId") abstract suspend fun clearPlaylist(playlistId: String)

    /** Reescribe el orden completo de una playlist. O(n) filas. */
    @Transaction
    open suspend fun replacePlaylistSongs(playlistId: String, songIds: List<String>) {
        clearPlaylist(playlistId)
        upsertPlaylistSongs(songIds.distinct().mapIndexed { i, id -> PlaylistSongEntity(playlistId, id, i) })
    }

    // ---- Historial ----
    @Query(
        """
        SELECT s.* FROM songs s JOIN (SELECT songId, MAX(playedAt) AS lastPlayed FROM history GROUP BY songId) h
        ON h.songId = s.id ORDER BY h.lastPlayed DESC LIMIT :limit
        """,
    )
    abstract fun history(limit: Int): Flow<List<SongEntity>>

    @Insert abstract suspend fun addHistory(entry: HistoryEntity)

    @Query("DELETE FROM history") abstract suspend fun clearHistory()

    @Query("SELECT * FROM history ORDER BY playedAt DESC LIMIT 5000") abstract suspend fun allHistory(): List<HistoryEntity>

    @Insert abstract suspend fun addHistoryAll(entries: List<HistoryEntity>)

    @Query(
        """
        SELECT s.* FROM songs s JOIN (SELECT songId, COUNT(*) AS plays FROM history GROUP BY songId) h
        ON h.songId = s.id WHERE s.id NOT LIKE :localPattern ORDER BY h.plays DESC LIMIT :limit
        """,
    )
    abstract suspend fun mostPlayed(limit: Int, localPattern: String): List<SongEntity>

    // ---- Búsquedas ----
    @Query("SELECT `query` FROM search_history ORDER BY at DESC LIMIT 30") abstract fun searchHistory(): Flow<List<String>>

    @Upsert abstract suspend fun addSearch(entry: SearchHistoryEntity)

    @Query("DELETE FROM search_history WHERE `query` = :query") abstract suspend fun removeSearch(query: String)

    @Query("DELETE FROM search_history") abstract suspend fun clearSearches()

    @Query("SELECT * FROM recent_search_items ORDER BY at DESC LIMIT 20") abstract fun recentSearchItems(): Flow<List<RecentSearchItemEntity>>

    @Upsert abstract suspend fun addRecentSearchItem(entry: RecentSearchItemEntity)

    @Query("DELETE FROM recent_search_items WHERE `key` = :key") abstract suspend fun removeRecentSearchItem(key: String)

    @Query("DELETE FROM recent_search_items") abstract suspend fun clearRecentSearchItems()

    // ---- v2: fijados, guardados, recientes y estadísticas ----
    @Query("SELECT * FROM pins ORDER BY pinnedAt DESC") abstract fun pins(): Flow<List<PinEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM pins WHERE `key` = :key)") abstract fun isPinned(key: String): Flow<Boolean>

    @Query("SELECT COUNT(*) FROM pins") abstract suspend fun pinCount(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM pins WHERE `key` = :key)") abstract suspend fun isPinnedNow(key: String): Boolean

    @Upsert abstract suspend fun addPin(pin: PinEntity)

    @Query("SELECT * FROM pins") abstract suspend fun allPins(): List<PinEntity>

    @Query("SELECT * FROM saved_items") abstract suspend fun allSaved(): List<SavedItemEntity>

    @Query("DELETE FROM pins WHERE `key` = :key") abstract suspend fun removePin(key: String)

    @Query("SELECT * FROM saved_items ORDER BY addedAt DESC") abstract fun saved(): Flow<List<SavedItemEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_items WHERE `key` = :key)") abstract fun isSaved(key: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_items WHERE `key` = :key)") abstract suspend fun isSavedNow(key: String): Boolean

    @Upsert abstract suspend fun addSaved(item: SavedItemEntity)

    @Upsert abstract suspend fun addSavedAll(items: List<SavedItemEntity>)

    @Query("DELETE FROM saved_items WHERE `key` = :key") abstract suspend fun removeSaved(key: String)

    @Query("SELECT * FROM recent_items ORDER BY at DESC LIMIT :limit") abstract fun recentItems(limit: Int): Flow<List<RecentItemEntity>>

    @Upsert abstract suspend fun addRecent(item: RecentItemEntity)

    @Query("DELETE FROM recent_items WHERE `key` NOT IN (SELECT `key` FROM recent_items ORDER BY at DESC LIMIT 60)")
    abstract suspend fun pruneRecent()

    @Query("SELECT s.* FROM history h JOIN songs s ON s.id = h.songId WHERE h.playedAt >= :since ORDER BY h.playedAt DESC LIMIT :limit")
    abstract suspend fun playsSince(since: Long, limit: Int): List<SongEntity>

    @Query("SELECT MIN(playedAt) FROM history") abstract suspend fun firstPlayAt(): Long?

    /** Escuchas con su instante para el perfil musical (v9). Usa el índice de `playedAt`. */
    @Query("SELECT h.playedAt AS playedAt, s.* FROM history h JOIN songs s ON s.id = h.songId WHERE h.playedAt >= :since ORDER BY h.playedAt DESC LIMIT :limit")
    abstract suspend fun playEvents(since: Long, limit: Int): List<PlayRow>

    /** Canciones de playlists con la fuente de la playlist, en una sola consulta (sin N+1). Una fila por canción y fuente. */
    @Query(
        """
        SELECT DISTINCT p.source AS source, CASE WHEN p.remoteId = 'liked' THEN 1 ELSE 0 END AS liked, s.*
        FROM playlist_songs ps JOIN playlists p ON p.id = ps.playlistId JOIN songs s ON s.id = ps.songId LIMIT :limit
        """,
    )
    abstract suspend fun librarySongsBySource(limit: Int): List<SourcedSongRow>

    @Query("SELECT * FROM playlists WHERE source = :source") abstract suspend fun playlistsBySource(source: String): List<PlaylistEntity>

    @Query("DELETE FROM playlists WHERE source = :source") abstract suspend fun deletePlaylistsBySource(source: String)

    @Query("SELECT * FROM artist_tags WHERE artist = :artist") abstract suspend fun artistTags(artist: String): ArtistTagsEntity?

    @Upsert abstract suspend fun putArtistTags(tags: ArtistTagsEntity)

    /** Canciones referenciadas por la biblioteca (para el backup). */
    @Query(
        """
        SELECT * FROM songs WHERE id IN (SELECT songId FROM favorites)
           OR id IN (SELECT songId FROM playlist_songs) OR id IN (SELECT songId FROM history)
        """,
    )
    abstract suspend fun librarySongs(): List<SongEntity>
}

@Dao
interface CacheDao {
    @Query("SELECT * FROM page_cache WHERE `key` = :key") suspend fun page(key: String): PageCacheEntity?

    @Upsert suspend fun putPage(page: PageCacheEntity)

    @Query("DELETE FROM page_cache WHERE updatedAt < :olderThan") suspend fun prunePages(olderThan: Long)

    @Query("SELECT * FROM lyrics WHERE songId = :songId") suspend fun lyrics(songId: String): LyricsEntity?

    @Upsert suspend fun putLyrics(lyrics: LyricsEntity)
}

@Dao
interface DownloadDao {
    @Query(
        """
        SELECT d.songId, d.status, d.progress, d.quality, d.bytes,
               s.id AS s_id, s.title AS s_title, s.artists AS s_artists, s.albumId AS s_albumId, s.albumTitle AS s_albumTitle,
               s.durationSec AS s_durationSec, s.thumbnailUrl AS s_thumbnailUrl, s.explicit AS s_explicit
        FROM downloads d JOIN songs s ON s.id = d.songId ORDER BY d.updatedAt DESC
        """,
    )
    fun downloads(): Flow<List<DownloadWithSong>>

    @Query(
        """
        SELECT d.songId, d.status, d.progress, d.quality, d.bytes,
               s.id AS s_id, s.title AS s_title, s.artists AS s_artists, s.albumId AS s_albumId, s.albumTitle AS s_albumTitle,
               s.durationSec AS s_durationSec, s.thumbnailUrl AS s_thumbnailUrl, s.explicit AS s_explicit
        FROM downloads d JOIN songs s ON s.id = d.songId WHERE d.songId = :songId
        """,
    )
    fun download(songId: String): Flow<DownloadWithSong?>

    @Query("SELECT * FROM downloads WHERE songId = :songId") suspend fun get(songId: String): DownloadEntity?

    /** Todas las canciones con fila de descarga; sirve para no contar dos veces al aplicar el límite. */
    @Query("SELECT songId FROM downloads") suspend fun songIds(): List<String>

    /** Uso total: pistas y bytes de todo lo que no está borrándose. */
    @Query("SELECT COUNT(*) FROM downloads WHERE status != 'REMOVING'") suspend fun countActive(): Int

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM downloads WHERE status != 'REMOVING'") suspend fun sumBytes(): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertMissing(downloads: List<DownloadEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(download: DownloadEntity)

    @Query("UPDATE downloads SET status = :status, progress = :progress, bytes = :bytes, updatedAt = :now WHERE songId = :songId AND status IN ('QUEUED', 'DOWNLOADING')")
    suspend fun update(songId: String, status: String, progress: Float, bytes: Long, now: Long)

    @Query("DELETE FROM downloads WHERE songId = :songId") suspend fun delete(songId: String)
}

@Dao
interface SpotifyDao {
    /** Lookup por clave primaria: O(1) por canción ya emparejada. */
    @Query("SELECT * FROM spotify_matches WHERE spotifyId IN (:ids)") suspend fun matches(ids: List<String>): List<SpotifyMatchEntity>

    @Upsert suspend fun putMatch(match: SpotifyMatchEntity)

    @Query("SELECT m.* FROM spotify_matches m WHERE m.videoId IS NULL AND m.spotifyId IN (SELECT spotifyId FROM spotify_playlist_tracks) ORDER BY m.title")
    fun unmatched(): Flow<List<SpotifyMatchEntity>>

    @Query("DELETE FROM spotify_playlist_tracks WHERE playlistId = :playlistId") suspend fun clearTracks(playlistId: String)

    @Upsert suspend fun putTracks(rows: List<SpotifyPlaylistTrackEntity>)

    @Query("SELECT * FROM spotify_playlist_tracks WHERE spotifyId = :spotifyId") suspend fun playlistsOf(spotifyId: String): List<SpotifyPlaylistTrackEntity>

    @Query("SELECT * FROM spotify_playlist_tracks WHERE playlistId = :playlistId ORDER BY position")
    suspend fun tracks(playlistId: String): List<SpotifyPlaylistTrackEntity>

    @Query("DELETE FROM spotify_playlist_tracks") suspend fun clearAllTracks()
}

@Dao
interface CanvasCacheDao {
    @Query("SELECT * FROM canvas_cache WHERE cacheKey = :key") suspend fun get(key: String): CanvasCacheEntity?

    @Upsert suspend fun put(entry: CanvasCacheEntity)

    @Query("DELETE FROM canvas_cache WHERE cacheKey = :key") suspend fun remove(key: String)
}

/** Fila de [LibraryDao.playEvents]. */
data class PlayRow(val playedAt: Long, @Embedded val song: SongEntity)

/** Fila de [LibraryDao.librarySongsBySource]; `liked` = 1 para «Canciones que te gustan» de Spotify. */
data class SourcedSongRow(val source: String, val liked: Int, @Embedded val song: SongEntity)

/** Fila de texto con su clave, para reescribir las portadas guardadas sin cargar entidades completas. */
data class KeyedText(val key: String, val text: String?)

/**
 * Limpieza de portadas de servidores propios guardadas con credenciales en la URL (ver `ArtworkRef`). Solo lee las
 * filas que contienen `getCoverArt` y reescribe ese texto; nunca borra filas.
 */
@Dao
interface ArtworkDao {
    @Query("SELECT id AS `key`, thumbnailUrl AS text FROM songs WHERE thumbnailUrl LIKE '%getCoverArt%'")
    suspend fun songs(): List<KeyedText>

    @Query("UPDATE songs SET thumbnailUrl = :url WHERE id = :id") suspend fun setSong(id: String, url: String?)

    @Query("SELECT id AS `key`, thumbnailUrl AS text FROM playlists WHERE thumbnailUrl LIKE '%getCoverArt%'")
    suspend fun playlists(): List<KeyedText>

    @Query("UPDATE playlists SET thumbnailUrl = :url WHERE id = :id") suspend fun setPlaylist(id: String, url: String?)

    @Query("SELECT `key`, json AS text FROM page_cache WHERE json LIKE '%getCoverArt%'") suspend fun pages(): List<KeyedText>

    @Query("UPDATE page_cache SET json = :json WHERE `key` = :key") suspend fun setPage(key: String, json: String)

    @Query("SELECT `key`, json AS text FROM pins WHERE json LIKE '%getCoverArt%'") suspend fun pins(): List<KeyedText>

    @Query("UPDATE pins SET json = :json WHERE `key` = :key") suspend fun setPin(key: String, json: String)

    @Query("SELECT `key`, json AS text FROM saved_items WHERE json LIKE '%getCoverArt%'") suspend fun saved(): List<KeyedText>

    @Query("UPDATE saved_items SET json = :json WHERE `key` = :key") suspend fun setSaved(key: String, json: String)

    @Query("SELECT `key`, json AS text FROM recent_items WHERE json LIKE '%getCoverArt%'") suspend fun recent(): List<KeyedText>

    @Query("UPDATE recent_items SET json = :json WHERE `key` = :key") suspend fun setRecent(key: String, json: String)

    @Query("SELECT `key`, json AS text FROM recent_search_items WHERE json LIKE '%getCoverArt%'")
    suspend fun recentSearches(): List<KeyedText>

    @Query("UPDATE recent_search_items SET json = :json WHERE `key` = :key") suspend fun setRecentSearch(key: String, json: String)
}

/** Cola guardada entre reinicios (v6). Reemplazarla es una transacción: nunca queda media cola. O(n). */
@Dao
interface QueueDao {
    @Query("SELECT * FROM queue_items ORDER BY position") suspend fun items(): List<QueueItemEntity>

    @Query("SELECT * FROM queue_state WHERE id = 0") suspend fun state(): QueueStateEntity?

    @Query("DELETE FROM queue_items") suspend fun clearItems()

    @Insert suspend fun insertItems(items: List<QueueItemEntity>)

    @Upsert suspend fun putState(state: QueueStateEntity)

    @Query("DELETE FROM queue_state") suspend fun clearState()

    @Transaction
    suspend fun replace(items: List<QueueItemEntity>, state: QueueStateEntity?) {
        clearItems()
        if (state == null) {
            clearState()
        } else {
            insertItems(items)
            putState(state)
        }
    }

    @Query(
        "UPDATE queue_state SET currentIndex = :index, positionMs = :positionMs, repeatMode = :repeatMode, shuffle = :shuffle, " +
            "updatedAt = :now WHERE id = 0",
    )
    suspend fun updatePosition(index: Int, positionMs: Long, repeatMode: Int, shuffle: Boolean, now: Long)
}
