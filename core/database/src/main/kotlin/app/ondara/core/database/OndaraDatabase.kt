package app.ondara.core.database

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Database(
    entities = [
        LocalTrack::class, LocalTree::class, LocalScanState::class,
        SongEntity::class, FavoriteEntity::class, PlaylistEntity::class, PlaylistSongEntity::class,
        HistoryEntity::class, SearchHistoryEntity::class, LyricsEntity::class, DownloadEntity::class, PageCacheEntity::class,
        PinEntity::class, SavedItemEntity::class, RecentItemEntity::class, SpotifyMatchEntity::class,
        SpotifyPlaylistTrackEntity::class, ArtistTagsEntity::class, CanvasCacheEntity::class, RecentSearchItemEntity::class,
        QueueItemEntity::class, QueueStateEntity::class,
    ],
    version = 6,
    exportSchema = true,
    // v2: columnas de origen en `playlists` (con valor por defecto) y tablas nuevas; no hay transformación de datos.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5),
        // v6: tablas nuevas de la cola guardada (`queue_items`, `queue_state`); no toca las existentes.
        AutoMigration(from = 5, to = 6),
    ],
)
@TypeConverters(Converters::class)
abstract class OndaraDatabase : RoomDatabase() {
    abstract fun localTracks(): LocalTrackDao
    abstract fun libraryDao(): LibraryDao
    abstract fun cacheDao(): CacheDao
    abstract fun downloadDao(): DownloadDao
    abstract fun canvasCacheDao(): CanvasCacheDao
    abstract fun spotifyDao(): SpotifyDao
    abstract fun artworkDao(): ArtworkDao
    abstract fun queueDao(): QueueDao
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides fun localTracks(db: OndaraDatabase): LocalTrackDao = db.localTracks()

    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): OndaraDatabase =
        Room.databaseBuilder(context, OndaraDatabase::class.java, "ondara.db").build()

    @Provides fun libraryDao(db: OndaraDatabase): LibraryDao = db.libraryDao()

    @Provides fun cacheDao(db: OndaraDatabase): CacheDao = db.cacheDao()

    @Provides fun downloadDao(db: OndaraDatabase): DownloadDao = db.downloadDao()

    @Provides fun canvasCacheDao(db: OndaraDatabase): CanvasCacheDao = db.canvasCacheDao()

    @Provides fun spotifyDao(db: OndaraDatabase): SpotifyDao = db.spotifyDao()

    @Provides fun artworkDao(db: OndaraDatabase): ArtworkDao = db.artworkDao()

    @Provides fun queueDao(db: OndaraDatabase): QueueDao = db.queueDao()
}
