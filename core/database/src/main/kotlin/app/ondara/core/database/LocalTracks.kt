package app.ondara.core.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "local_tracks")
data class LocalTrack(
    @PrimaryKey val id: String,
    val uri: String,
    val equivalentMediaId: String?,
    val origin: String,
    val folder: String,
    val title: String,
    val artist: String?,
    val albumArtist: String?,
    val album: String?,
    val track: Int?,
    val disc: Int?,
    val year: Int?,
    val genre: String?,
    val durationMs: Long?,
    val mime: String?,
    val codec: String?,
    val bits: Int?,
    val frequency: Int?,
    val channels: Int?,
    val bitrate: Int?,
    val trackGain: Float?,
    val albumGain: Float?,
    val size: Long,
    val modified: Long,
    val generation: Long?,
    val externalCover: String?,
    val embeddedCover: String?,
    val lyricsUri: String?,
)

@Entity(tableName = "local_trees")
data class LocalTree(@PrimaryKey val uri: String)

@Entity(tableName = "local_scan_state")
data class LocalScanState(@PrimaryKey val origin: String, val version: String, val watermark: Long)

@Dao
interface LocalTrackDao {
    @Query("SELECT * FROM local_tracks ORDER BY title COLLATE NOCASE, id")
    fun observe(): Flow<List<LocalTrack>>

    @Query("SELECT * FROM local_tracks WHERE id = :id")
    suspend fun get(id: String): LocalTrack?

    @Query("SELECT id FROM local_tracks WHERE origin = :origin")
    suspend fun ids(origin: String): List<String>

    @Query("DELETE FROM local_tracks WHERE id IN (:ids)")
    suspend fun remove(ids: List<String>)

    @Upsert suspend fun put(rows: List<LocalTrack>)

    @Query("SELECT * FROM local_trees")
    suspend fun trees(): List<LocalTree>

    @Upsert suspend fun add(tree: LocalTree)

    @Query("SELECT * FROM local_scan_state WHERE origin = :origin")
    suspend fun checkpoint(origin: String): LocalScanState?

    @Upsert suspend fun checkpoint(state: LocalScanState)
}
