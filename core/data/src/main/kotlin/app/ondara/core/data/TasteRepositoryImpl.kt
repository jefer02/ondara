package app.ondara.core.data

import app.ondara.core.database.CacheDao
import app.ondara.core.database.LibraryDao
import app.ondara.core.database.PageCacheEntity
import app.ondara.core.domain.LibraryRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.domain.artistKey
import app.ondara.core.domain.songKey
import app.ondara.core.domain.taste.FollowedArtist
import app.ondara.core.domain.taste.LibrarySignal
import app.ondara.core.domain.taste.TasteProfileBuilder
import app.ondara.core.domain.taste.TasteRepository
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PersonalizationSettings
import app.ondara.core.model.PlayEvent
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.Song
import app.ondara.core.model.TasteFeedback
import app.ondara.core.model.TasteProfile
import app.ondara.core.model.TasteSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Perfil musical en el dispositivo (v9). Lee historial, favoritos, playlists propias e importadas y artistas
 * guardados de Room, respeta las fuentes elegidas en Ajustes y guarda las señales explícitas en `page_cache`
 * (sin migración de esquema). Nada sale del dispositivo.
 *
 * El perfil se cachea en memoria [PROFILE_TTL_MS] y se invalida con cada señal explícita o cambio de fuentes.
 * Construcción: O(h + b + f) con h ≤ [MAX_EVENTS] escuchas y b ≤ [MAX_LIBRARY] canciones de biblioteca.
 */
@Singleton
class TasteRepositoryImpl @Inject constructor(
    private val dao: LibraryDao,
    private val cache: CacheDao,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
) : TasteRepository {
    private val json = Json { ignoreUnknownKeys = true }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val state = MutableStateFlow(TasteFeedback())
    private var loaded = false
    private var cached: Pair<Long, TasteProfile>? = null
    private var cachedKey: Any? = null

    override val feedback: StateFlow<TasteFeedback> = state.asStateFlow()

    init {
        scope.launch { ensureLoaded() }
    }

    private suspend fun ensureLoaded() = lock.withLock {
        if (loaded) return@withLock
        val stored = cache.page(FEEDBACK_KEY)?.let { runCatching { json.decodeFromString(TasteFeedback.serializer(), it.json) }.getOrNull() }
        if (stored != null && stored.version >= state.value.version) state.value = stored
        loaded = true
    }

    override suspend fun profile(forceRefresh: Boolean): TasteProfile = withContext(Dispatchers.IO) {
        ensureLoaded()
        val prefs = settings.settings.first().personalization
        val key = prefs to state.value.version
        val now = System.currentTimeMillis()
        cached?.takeIf { !forceRefresh && cachedKey == key && now - it.first < PROFILE_TTL_MS }?.let { return@withContext it.second }
        val profile = build(prefs, state.value, now)
        cached = now to profile
        cachedKey = key
        profile
    }

    private suspend fun build(prefs: PersonalizationSettings, feedback: TasteFeedback, now: Long): TasteProfile {
        val events = if (prefs.learnFromHistory) {
            dao.playEvents(now - HISTORY_WINDOW_MS, MAX_EVENTS).map { PlayEvent(it.song.toModel(), it.playedAt) }
        } else {
            emptyList()
        }
        val signals = ArrayList<LibrarySignal>()
        signals += LibrarySignal(TasteSource.FAVORITES, library.favorites().first(), FAVORITE_WEIGHT)
        val rows = dao.librarySongsBySource(MAX_LIBRARY)
        val bySource = rows.groupBy { row ->
            when (row.source) {
                PlaylistSource.YOUTUBE.name -> TasteSource.YOUTUBE
                PlaylistSource.SPOTIFY.name -> TasteSource.SPOTIFY
                else -> TasteSource.ONDARA_LIBRARY
            }
        }
        for ((source, list) in bySource) {
            if (source == TasteSource.YOUTUBE && !prefs.useYouTubeLibrary) continue
            if (source == TasteSource.SPOTIFY && !prefs.useSpotifyLibrary) continue
            val (liked, rest) = list.partition { it.liked == 1 }
            if (liked.isNotEmpty()) signals += LibrarySignal(source, liked.map { it.song.toModel() }, FAVORITE_WEIGHT)
            signals += LibrarySignal(source, rest.map { it.song.toModel() }, PLAYLIST_WEIGHT)
        }
        val followed = library.saved().first().mapNotNull { saved ->
            when (val item = saved.item) {
                is MusicItem.ArtistItem -> FollowedArtist(item.artist.name, item.artist.id, TasteSource.ONDARA_LIBRARY)
                is MusicItem.AlbumItem -> item.album.artists.firstOrNull()?.let { FollowedArtist(it.name, it.id, TasteSource.ONDARA_LIBRARY) }
                else -> null
            }
        }
        return TasteProfileBuilder.build(events, signals, followed, feedback, now)
    }

    override suspend fun dislike(song: Song) = update { it.copy(dislikedSongs = it.dislikedSongs.capped(song.songKey())) }

    override suspend fun lessOfArtist(name: String) {
        val key = artistKey(name).ifEmpty { return }
        update { it.copy(lessArtists = it.lessArtists.capped(key), moreArtists = it.moreArtists - key) }
    }

    override suspend fun moreLike(song: Song) {
        val key = song.artists.firstOrNull()?.name?.let(::artistKey)?.ifEmpty { null } ?: return
        update { it.copy(moreArtists = it.moreArtists.capped(key), lessArtists = it.lessArtists - key) }
    }

    override suspend fun recordSkip(song: Song, playedMs: Long, durationMs: Long) {
        if (song.isLocal || durationMs < TasteRepository.MIN_SKIPPABLE_MS || playedMs >= TasteRepository.EARLY_SKIP_MS || playedMs < 0) return
        if (!settings.settings.first().personalization.learnFromHistory) return
        val songKey = song.songKey()
        val artist = song.artists.firstOrNull()?.name?.let(::artistKey).orEmpty()
        update { feedback ->
            feedback.copy(
                songSkips = (feedback.songSkips + (songKey to (feedback.songSkips[songKey] ?: 0) + 1)).trimmed(),
                artistSkips = if (artist.isEmpty()) feedback.artistSkips else (feedback.artistSkips + (artist to (feedback.artistSkips[artist] ?: 0) + 1)).trimmed(),
            )
        }
    }

    override suspend fun reset() = update { TasteFeedback(resetAt = System.currentTimeMillis()) }

    override suspend fun reload() = withContext(Dispatchers.IO) {
        lock.withLock { loaded = false }
        ensureLoaded()
        cached = null
    }

    private suspend fun update(change: (TasteFeedback) -> TasteFeedback) = withContext(Dispatchers.IO) {
        ensureLoaded()
        val next = lock.withLock {
            change(state.value).copy(version = state.value.version + 1).also { state.value = it }
        }
        cache.putPage(PageCacheEntity(FEEDBACK_KEY, json.encodeToString(TasteFeedback.serializer(), next), System.currentTimeMillis()))
    }

    /** Añade con marca de tiempo y conserva las [MAX_ENTRIES] más recientes. O(n log n) con n ≤ MAX_ENTRIES. */
    private fun Map<String, Long>.capped(key: String): Map<String, Long> {
        val next = this + (key to System.currentTimeMillis())
        return if (next.size <= MAX_ENTRIES) next else next.entries.sortedByDescending { it.value }.take(MAX_ENTRIES).associate { it.toPair() }
    }

    private fun Map<String, Int>.trimmed(): Map<String, Int> =
        if (size <= MAX_ENTRIES) this else entries.sortedByDescending { it.value }.take(MAX_ENTRIES).associate { it.toPair() }

    private companion object {
        const val FEEDBACK_KEY = TASTE_FEEDBACK_KEY
        const val PROFILE_TTL_MS = 10 * 60_000L
        const val HISTORY_WINDOW_MS = 365L * 24 * 3_600_000
        const val MAX_EVENTS = 5_000
        const val MAX_LIBRARY = 4_000
        const val MAX_ENTRIES = 500
        const val FAVORITE_WEIGHT = 1f
        const val PLAYLIST_WEIGHT = 0.5f
    }
}

/** Fila de `page_cache` con las señales explícitas (también la usa el backup). */
internal const val TASTE_FEEDBACK_KEY = "taste_feedback_v1"
