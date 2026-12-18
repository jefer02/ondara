package app.ondara.feature.home

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.*
import app.ondara.core.model.*
import app.ondara.core.ui.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import java.util.Calendar
import javax.inject.Inject
import kotlin.random.Random

@androidx.compose.runtime.Immutable
data class HomeUiState(
    val loading: Boolean = true,
    val catalogLoading: Boolean = true,
    val personal: PersonalHome = PersonalHome(),
    val shelves: List<HomeShelf> = emptyList(),
    val catalogReleases: List<MusicItem> = emptyList(),
    val moods: List<MoodCategory> = emptyList(),
    val moodArtwork: Map<MoodCategory, String?> = emptyMap(),
    val recent: List<MusicItem> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val connected: Boolean = false,
    val settings: UserSettings? = null,
    val hasHistory: Boolean = false,
    val historyLoaded: Boolean = false,
    val error: String? = null,
    /** Lo que suena (héroe del tema Ondara, v8). */
    val nowPlaying: Song? = null,
    val isPlaying: Boolean = false,
    val history: List<Song> = emptyList(),
    val mostPlayed: List<Song> = emptyList(),
    val related: List<Song> = emptyList(),
    val livePerformances: List<Song> = emptyList(),
    val randomHistory: List<Song> = emptyList(),
    val randomFavorites: List<Song> = emptyList(),
    val randomDownloads: List<Song> = emptyList(),
    val randomLibrary: List<Song> = emptyList(),
    val randomRecommendations: List<Song> = emptyList(),
    val randomRoll: RandomRoll? = null,
    val randomWinner: Song? = null,
) {
    /** Canción del héroe: la que suena o, si no hay, la última escuchada («Continuar»). */
    val heroSong: Song? get() = nowPlaying ?: history.firstOrNull()
        ?: recent.firstNotNullOfOrNull { (it as? MusicItem.SongItem)?.song }
    val beginner: Boolean get() = historyLoaded && settings != null && !hasHistory && !connected
}

sealed interface HomeEvent {
    data class LoadMood(val mood: MoodCategory) : HomeEvent
    data object LoadLivePerformances : HomeEvent
    data object Refresh : HomeEvent
    data class Open(val item: MusicItem, val shelf: HomeShelf) : HomeEvent
    data class Navigate(val nav: Nav) : HomeEvent
    data object DismissBanner : HomeEvent
    data object PlayReplay : HomeEvent
    data object ShareReplay : HomeEvent
    data class RollDice(val animate: Boolean) : HomeEvent

    /** Píldora del héroe: pausa/reanuda lo que suena o reproduce la última canción. */
    data object HeroPlay : HomeEvent

    /** Tarjeta "Ondara" del tema Spotify: arranca Ondara Flow. */
    data object StartFlow : HomeEvent
}

sealed interface HomeEffect {
    data class Navigate(val nav: Nav) : HomeEffect
    data class Share(val text: String) : HomeEffect
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val library: LibraryRepository,
    private val player: PlayerController,
    private val personal: PersonalRepository,
    private val accounts: AccountRepository,
    private val settings: SettingsRepository,
    private val downloads: DownloadRepository,
    private val startOndaraFlow: StartOndaraFlowUseCase,
) : MviViewModel<HomeUiState, HomeEvent, HomeEffect>(HomeUiState()) {
    private var loadJob: Job? = null
    private var flowJob: Job? = null
    private val moodRequests = mutableSetOf<MoodCategory>()
    private val moodSemaphore = kotlinx.coroutines.sync.Semaphore(3)
    private var liveRequest: Job? = null

    init {
        viewModelScope.launch { library.favorites().collect { setState { copy(randomFavorites = it) } } }
        viewModelScope.launch {
            downloads.downloads().collect { items ->
                setState { copy(randomDownloads = items.filter { it.status == DownloadStatus.COMPLETED }.map { it.song }) }
            }
        }
        viewModelScope.launch { library.recentItems().collect { setState { copy(recent = it.distinctBy(MusicItem::key)) } } }
        viewModelScope.launch {
            library.history().collect { songs ->
                setState { copy(history = songs.take(4), randomHistory = songs, hasHistory = songs.isNotEmpty(), historyLoaded = true) }
                val plays = if (songs.isEmpty()) emptyList() else library.playsSince(
                    System.currentTimeMillis() - java.util.concurrent.TimeUnit.DAYS.toMillis(90),
                )
                val ranking = plays.groupBy(Song::id).values.sortedByDescending { it.size }.take(4).map { it.first() }
                setState { copy(mostPlayed = ranking) }
            }
        }
        viewModelScope.launch {
            state.map { it.history.firstOrNull() }.distinctUntilChangedBy { it?.id }.collectLatest { seed ->
                setState { copy(related = emptyList()) }
                if (seed == null || seed.isLocal) return@collectLatest
                val related = try {
                    catalog.radio(seed.id).filterNot { it.id == seed.id }.distinctBy(Song::id).take(12)
                } catch (error: kotlinx.coroutines.CancellationException) {
                    throw error
                } catch (_: Exception) {
                    emptyList()
                }
                setState { copy(related = related) }
            }
        }
        viewModelScope.launch {
            library.playlists().collectLatest { entries ->
                val playlists = entries.filter { it.source != PlaylistSource.ONDARA }
                setState { copy(playlists = playlists) }
                val songFlows = entries.take(6).map { library.playlistSongs(it.id) }
                if (songFlows.isEmpty()) setState { copy(randomLibrary = emptyList()) }
                else combine(songFlows) { rows -> rows.flatMap { it.take(30) } }
                    .collect { tracks -> setState { copy(randomLibrary = tracks) } }
            }
        }
        viewModelScope.launch {
            state.map { it.randomCatalogCollection() }.distinctUntilChanged().collectLatest { collection ->
                setState { copy(randomRecommendations = emptyList()) }
                val tracks = when (collection) {
                    is MusicItem.AlbumItem -> catalog.album(collection.album.id).firstTracks { it.songs }
                    is MusicItem.PlaylistItem -> catalog.playlist(collection.playlist.id).firstTracks { it.songs }
                    else -> emptyList()
                }
                setState { copy(randomRecommendations = tracks) }
            }
        }
        viewModelScope.launch { accounts.accounts.collect { setState { copy(connected = it.anyConnected) } } }
        viewModelScope.launch { settings.settings.collect { setState { copy(settings = it) } } }
        viewModelScope.launch {
            player.state.collect { p -> setState { copy(nowPlaying = p.current, isPlaying = p.isPlayingOrBuffering) } }
        }
        load(false)
    }

    @Suppress("CyclomaticComplexMethod") // el despacho MVI conserva una rama plana por evento
    override fun onEvent(event: HomeEvent) {
        when (event) {
            is HomeEvent.LoadMood -> viewModelScope.launch {
                if (!moodRequests.add(event.mood)) return@launch
                val url = moodSemaphore.withPermit { catalog.moodArtwork(event.mood) }
                setState { copy(moodArtwork = moodArtwork + (event.mood to url)) }
            }
            HomeEvent.LoadLivePerformances -> if (liveRequest == null) {
                liveRequest = viewModelScope.launch {
                    catalog.livePerformances().collect { result ->
                        when (result) {
                            is Resource.Success -> setState { copy(livePerformances = result.data) }
                            is Resource.Error -> setState { copy(livePerformances = result.cached ?: livePerformances) }
                            Resource.Loading -> Unit
                        }
                    }
                }
            }
            HomeEvent.Refresh -> load(true)
            is HomeEvent.RollDice -> rollDice(event.animate)
            is HomeEvent.Navigate -> emit(HomeEffect.Navigate(event.nav))
            is HomeEvent.Open -> open(event.item, event.shelf)
            HomeEvent.DismissBanner -> viewModelScope.launch { settings.update { it.copy(accountsBannerDismissed = true) } }
            HomeEvent.HeroPlay -> {
                val current = state.value
                if (current.nowPlaying != null) player.togglePlayPause()
                else current.heroSong?.let { player.play(listOf(it), context = PlaybackContext("Inicio", "Continuar")) }
            }
            HomeEvent.PlayReplay -> player.play(state.value.personal.replay, 0, context = PlaybackContext("Replay", "Tu Replay ${state.value.personal.replayYear}"))
            HomeEvent.ShareReplay -> {
                val replay = state.value.personal
                if (replay.replay.isNotEmpty()) emit(HomeEffect.Share(playlistShareText("Tu Replay ${replay.replayYear}", replay.replay)))
            }
            HomeEvent.StartFlow -> {
                if (flowJob?.isActive == true) return
                flowJob = viewModelScope.launch {
                    val started = try {
                        startOndaraFlow("Inicio")
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        false
                    }
                    // Sin historial ni red, Radio es quien puede explicar qué falta.
                    if (!started) emit(HomeEffect.Navigate(Nav.Radio))
                }
            }
        }
    }

    private suspend fun <T> kotlinx.coroutines.flow.Flow<Resource<T>>.firstTracks(songs: (T) -> List<Song>): List<Song> =
        when (val result = firstOrNull { it !is Resource.Loading }) {
            is Resource.Success -> songs(result.data)
            is Resource.Error -> result.cached?.let(songs).orEmpty()
            Resource.Loading, null -> emptyList()
        }

    private fun rollDice(animate: Boolean) {
        val current = state.value
        if (current.randomRoll != null) return
        val pool = current.randomPool()
        if (pool.isEmpty()) return
        val queue = pool.shuffled().take(30)
        val roll = RandomRoll(queue, if (animate) Random.nextInt(3_500, 9_001) else 0)
        setState { copy(randomRoll = roll) }
        viewModelScope.launch {
            try {
                player.pendingPlayback.load { delay(roll.durationMs.toLong()) }
                player.play(roll.queue, context = PlaybackContext("Inicio", "Reproducciones aleatorias"))
                setState { copy(randomWinner = roll.queue.first()) }
            } finally {
                setState { copy(randomRoll = null) }
            }
        }
    }

    /** Las secciones de escucha y su vista ampliada comparten evento. Solo los carruseles de catálogo forman cola, O(n). */
    private fun open(item: MusicItem, shelf: HomeShelf) {
        item.toNav()?.let { emit(HomeEffect.Navigate(it)); return }
        val selected = (item as MusicItem.SongItem).song
        // HomeShelf solo lleva el título visible, también en «Ver todo» y en el tema Spotify.
        when (shelf.title) {
            "Escuchado recientemente", "Más escuchadas", "Más escuchado", "Historial" -> return player.playSelectedSong(selected)
        }
        val songs = shelf.items.mapNotNull { (it as? MusicItem.SongItem)?.song }
        val index = songs.indexOfFirst { it.id == selected.id }
        if (index >= 0) player.play(songs, index, context = PlaybackContext("Inicio", shelf.title))
    }

    private fun load(force: Boolean) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            setState { copy(loading = true, catalogLoading = true, error = null) }
            launch {
                personal.home(force).catch { setState { copy(loading = false, error = "No se pudo actualizar tu música.") } }
                    .collect { setState { copy(loading = false, personal = it) } }
            }
            launch {
                catalog.moods().collect { res ->
                    when (res) {
                        is Resource.Success -> setState { copy(moods = res.data) }
                        is Resource.Error -> setState { copy(moods = res.cached ?: moods) }
                        Resource.Loading -> Unit
                    }
                }
            }
            catalog.home(force).combine(catalog.news(force)) { home, news -> home to news }.collect { (home, news) ->
                val homeShelves = when (home) {
                    is Resource.Success -> home.data.shelves
                    is Resource.Error -> home.cached?.shelves.orEmpty()
                    Resource.Loading -> emptyList()
                }.filter { it.items.isNotEmpty() }
                val discovery = when (news) {
                    is Resource.Success -> news.data
                    is Resource.Error -> news.cached.orEmpty()
                    Resource.Loading -> emptyList()
                }.filter { it.items.isNotEmpty() }
                val albums = discovery.flatMap { it.items }.filterIsInstance<MusicItem.AlbumItem>().distinctBy { it.key }
                setState {
                    val visibleShelves = homeShelves.ifEmpty { discovery }.ifEmpty { shelves }
                    copy(
                        catalogLoading = home is Resource.Loading || news is Resource.Loading,
                        shelves = visibleShelves,
                        catalogReleases = albums.ifEmpty { catalogReleases },
                        error = (home as? Resource.Error)?.message?.takeIf { visibleShelves.isEmpty() }
                            ?: error.takeUnless { visibleShelves.isNotEmpty() },
                    )
                }
            }
        }
    }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..11 -> "Buenos días"
    in 12..19 -> "Buenas tardes"
    else -> "Buenas noches"
}

@Composable
fun HomeScreen(
    onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: HomeViewModel = hiltViewModel(), scrollRequest: Int = 0,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is HomeEffect.Navigate -> onNavigate(effect.nav)
            is HomeEffect.Share -> {
                val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, effect.text)
                try {
                    context.startActivity(Intent.createChooser(intent, "Compartir playlist"))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "No hay una aplicación para compartir la playlist", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    var introFinished by rememberSaveable { mutableStateOf(false) }
    val ready = state.settings?.let { it.onboardingDone && it.onboardingVersion >= UserSettings.ONBOARDING_V8 } == true
    val animateIntro = OndaraTheme.mochyChrome && !OndaraTheme.motion.reduced
    LaunchedEffect(ready, animateIntro) {
        if (ready && !animateIntro) introFinished = true
    }
    HomeContent(
        state, viewModel::onEvent, modifier, scrollRequest = scrollRequest,
        onIntroFinished = if (ready && animateIntro && !introFinished) ({ introFinished = true }) else null,
    )
}

@Composable
internal fun HomeContent(
    state: HomeUiState, onEvent: (HomeEvent) -> Unit, modifier: Modifier = Modifier, greetingText: String = greeting(), scrollRequest: Int = 0,
    onIntroFinished: (() -> Unit)? = null,
) {
    val send = onEvent
    val name = state.settings?.profileName.orEmpty().trim()
    val subtitle = greetingText + if (name.isEmpty()) " · Tu música, en otra frecuencia." else ", $name · Tu música, en otra frecuencia."
    val windowWidth = LocalWindowInfo.current.containerSize.width
    val pickWidth = if (OndaraTheme.cupertinoChrome) CupertinoPickWidth else with(LocalDensity.current) { windowWidth.toDp() * 0.7f }.coerceIn(160.dp, 400.dp)
    val listState = rememberLazyListState()
    var handledScrollRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(scrollRequest) {
        if (scrollRequest != handledScrollRequest) {
            listState.scrollToItem(0)
            handledScrollRequest = scrollRequest
        }
    }
    if (OndaraTheme.mochyChrome) {
        MochyHomeContent(state, send, modifier, listState, onIntroFinished)
        return
    }
    if (OndaraTheme.spotifyChrome) {
        SpotifyHomeContent(state, send, modifier, listState)
        return
    }
    val randomHero = OndaraTheme.homeRandomHero
    ScreenScaffold(
        "Inicio", modifier, subtitle = subtitle.takeUnless { OndaraTheme.cupertinoChrome }, listState = listState,
        actions = { AvatarButton(onClick = { send(HomeEvent.Navigate(Nav.Account)) }) },
        keepCupertinoActionsOnScroll = true,
    ) {
        if (randomHero) item(key = "gacha", contentType = "hero") { RandomPlayHero(state, send, 340.dp) }
        if (!state.connected && state.settings?.accountsBannerDismissed == false) {
            item(key = "accounts", contentType = "banner") { AccountsBanner(send) }
        }
        if (state.loading || (state.beginner && state.catalogLoading)) {
            items(3, key = { "skeleton-$it" }, contentType = { "skeleton" }) { ShelfSkeleton() }
        }
        if (state.beginner && state.shelves.isNotEmpty()) {
            item(key = "starter-title", contentType = "title") { SectionTitle("Para empezar") }
            items(state.shelves.size, key = { "starter-$it" }, contentType = { "shelf" }) { i ->
                val shelf = state.shelves[i]
                Shelf(shelf, { send(HomeEvent.Open(it, shelf)) }, Modifier.staggeredEntry(i, enabled = true), elevated = true)
            }
        }
        if (state.personal.topPicks.isNotEmpty()) {
            item(key = "picks", contentType = "carousel") {
                val picks = state.personal.topPicks.distinctBy { it.item.key }
                val shelf = HomeShelf("Selecciones para ti", items = picks.map { it.item })
                Column(Modifier.staggeredEntry(0, enabled = true).padding(bottom = sectionGap())) {
                    SectionTitle(shelf.title)
                    LazyRow(contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md)) {
                        items(picks, key = { it.item.key }, contentType = { "pick" }) { pick ->
                            TopPickCard(pick, { send(HomeEvent.Open(pick.item, shelf)) }, Modifier.width(pickWidth))
                        }
                    }
                }
            }
        }
        if (state.recent.size >= 3) homeShelf("recent", "Escuchado recientemente", state.recent, 1, send, compact = true)
        homeShelf("for-you", "Canciones que podrían gustarte", state.personal.forYou.map { MusicItem.SongItem(it.song) }, 2, send)
        homeShelf("forgotten", "Joyas olvidadas", state.personal.forgotten.map(MusicItem::SongItem), 3, send, compact = true)
        homeShelf("mixes", "Hecho para ti", state.personal.mixes.map { MusicItem.PlaylistItem(it) }, 2, send)
        if (state.connected) homeShelf("playlists", "Tus playlists de YouTube y Spotify", state.playlists.map { MusicItem.PlaylistItem(it) }, 3, send)
        if (state.moods.isNotEmpty()) {
            item(key = "moods", contentType = "moods") {
                Column(Modifier.staggeredEntry(4, enabled = true).padding(bottom = OndaraTheme.spacing.xl)) {
                    SectionTitle("Estados de ánimo")
                    LazyRow(contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                        items(state.moods, key = { it.browseId + it.params }, contentType = { "mood" }) { mood ->
                            LaunchedEffect(mood) { send(HomeEvent.LoadMood(mood)) }
                            MoodChip(mood, state.moodArtwork[mood]) { send(HomeEvent.Navigate(Nav.Mood(mood.title, mood.browseId, mood.params))) }
                        }
                    }
                }
            }
        }
        homeShelf("releases", "Lanzamientos recientes", state.personal.releases.ifEmpty { state.catalogReleases }, 5, send)
        homeShelf("stations", "Estaciones para ti", state.personal.stations.map { MusicItem.ArtistItem(it) }, 6, send, stations = true)
        if (state.personal.replay.isNotEmpty()) {
            item(key = "replay", contentType = "replay") { ReplayCard(state.personal, send) }
        }
        if (!state.loading && state.error != null) {
            item(key = "error", contentType = "error") {
                EmptyState(OndaraIcons.Wave, "Sin conexión", message = state.error, action = "Reintentar", onAction = { send(HomeEvent.Refresh) })
            }
        }
    }
}

/** Ancho de «Selecciones para ti» en Cupertino (228 dp medidos en iOS 26). */
private val CupertinoPickWidth = 228.dp

/** Separación entre secciones: 32 dp en Cupertino (iOS 26), `spacing.xl` en el resto. */
@Composable
private fun sectionGap() = if (OndaraTheme.cupertinoChrome) 32.dp else OndaraTheme.spacing.xl

private fun LazyListScope.homeShelf(
    key: String,
    title: String,
    data: List<MusicItem>,
    index: Int,
    send: (HomeEvent) -> Unit,
    compact: Boolean = false,
    stations: Boolean = false,
) {
    if (data.isEmpty()) return
    item(key = key, contentType = "carousel") {
        val shelf = HomeShelf(title, items = data.distinctBy(MusicItem::key))
        Column(Modifier.staggeredEntry(index, enabled = true).padding(bottom = sectionGap())) {
            SectionTitle(title)
            LazyRow(contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md)) {
                items(shelf.items, key = { it.key }, contentType = { it::class }) { item ->
                    MusicCard(item, {
                        if (stations && item is MusicItem.ArtistItem) send(HomeEvent.Navigate(Nav.Playlist(MixIds.STATION_PREFIX + item.artist.id)))
                        else send(HomeEvent.Open(item, shelf))
                    }, size = if (compact) 132.dp else 148.dp, elevated = true)
                }
            }
        }
    }
}

@Composable
private fun AccountsBanner(send: (HomeEvent) -> Unit) {
    Surface(
        Modifier.padding(horizontal = OndaraTheme.spacing.screen).padding(bottom = OndaraTheme.spacing.xl)
            .fillMaxWidth().staggeredEntry(0, enabled = true),
        shape = OndaraTheme.shapes.large, elevation = BrandElevation.CARD,
    ) {
        Column(Modifier.padding(OndaraTheme.spacing.lg)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Conecta tus cuentas", Modifier.weight(1f), style = OndaraTheme.type.title)
                OndaraIconButton(OndaraIcons.Close, "Descartar invitación", { send(HomeEvent.DismissBanner) })
            }
            Text("Trae tus playlists y descubre más de tu música.", style = OndaraTheme.type.body, color = OndaraTheme.colors.onMuted)
            Spacer(Modifier.height(OndaraTheme.spacing.md))
            Row(horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                OndaraButton("YouTube", { send(HomeEvent.Navigate(Nav.Login)) }, Modifier.weight(1f), icon = OndaraIcons.YouTube)
                OndaraButton("Spotify", { send(HomeEvent.Navigate(Nav.SpotifyConnect)) }, Modifier.weight(1f), style = ButtonStyle.TONAL, icon = OndaraIcons.Spotify)
            }
        }
    }
}

@Composable
private fun ReplayCard(home: PersonalHome, send: (HomeEvent) -> Unit) {
    val colors = OndaraTheme.colors
    Surface(
        Modifier.padding(horizontal = OndaraTheme.spacing.screen).fillMaxWidth().staggeredEntry(7, enabled = true)
            .pressable { send(HomeEvent.Navigate(Nav.Playlist(MixIds.REPLAY))) },
        shape = OndaraTheme.shapes.large, color = colors.blockPrimary, contentColor = colors.onBlock, elevation = BrandElevation.CARD,
    ) {
        Row(Modifier.padding(OndaraTheme.spacing.lg), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                Text("Tu Replay ${home.replayYear}", style = OndaraTheme.type.title)
                Text("${home.replay.size} canciones", style = OndaraTheme.type.body)
                OndaraButton("Reproducir", { send(HomeEvent.PlayReplay) }, icon = OndaraIcons.Play)
            }
            Column(Modifier.width(132.dp), verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.xxs)) {
                home.replay.take(4).chunked(2).forEach { songs ->
                    Row(horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.xxs)) {
                        songs.forEach { song -> Artwork(song.thumbnailUrl, Modifier.weight(1f).aspectRatio(1f)) }
                    }
                }
            }
        }
    }
}

private val MoodLabelMaxWidth = 168.dp
private val CupertinoMoodWidth = 132.dp

@Composable
private fun MoodChip(mood: MoodCategory, artwork: String?, onClick: () -> Unit) {
    if (OndaraTheme.cupertinoChrome) {
        Column(Modifier.width(CupertinoMoodWidth).pressable(haptic = true, onClick = onClick)) {
            Artwork(artwork, Modifier.fillMaxWidth().aspectRatio(1f))
            val type = OndaraTheme.type
            Text(
                mood.title, Modifier.padding(top = OndaraTheme.spacing.xs),
                style = type.bodyStrong.copy(fontWeight = type.body.fontWeight), maxLines = 2,
            )
        }
        return
    }
    val shape = if (OndaraTheme.spec.id == "tinta") OndaraTheme.shapes.medium else OndaraTheme.shapes.control
    Surface(
        Modifier.heightIn(min = OndaraTheme.spacing.touch).pressable(haptic = true, onClick = onClick),
        shape = shape, color = OndaraTheme.colors.surfaceHigh, elevation = BrandElevation.CARD,
    ) {
        Row(Modifier.padding(horizontal = OndaraTheme.spacing.md, vertical = OndaraTheme.spacing.md), verticalAlignment = Alignment.CenterVertically) {
            Artwork(artwork, Modifier.size(OndaraTheme.spacing.touch), shape = OndaraTheme.shapes.small)
            Spacer(Modifier.width(OndaraTheme.spacing.sm))
            FittedTitle(mood.title, style = OndaraTheme.type.label, modifier = Modifier.widthIn(max = MoodLabelMaxWidth))
        }
    }
}

data class MoodUiState(val loading: Boolean = true, val shelves: List<HomeShelf> = emptyList(), val error: String? = null)

@HiltViewModel
class MoodViewModel @Inject constructor(private val catalog: CatalogRepository) : MviViewModel<MoodUiState, Nav.Mood, Nothing>(MoodUiState()) {
    private var loaded: Nav.Mood? = null

    /** El único evento es "cargar esta categoría". */
    override fun onEvent(event: Nav.Mood) {
        if (loaded == event) return
        loaded = event
        viewModelScope.launch {
            catalog.moodShelves(event.browseId, event.params).collect { res ->
                when (res) {
                    Resource.Loading -> setState { copy(loading = true) }
                    is Resource.Success -> setState { copy(loading = false, shelves = res.data, error = null) }
                    is Resource.Error -> setState { copy(loading = false, error = res.message) }
                }
            }
        }
    }
}

@Composable
fun MoodScreen(mood: Nav.Mood, onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: MoodViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(mood) { viewModel.onEvent(mood) }
    ScreenScaffold(mood.title, modifier, onBack = { onNavigate(Nav.Back) }) {
        if (state.loading) items(3, key = { "sk$it" }, contentType = { "skeleton" }) { ShelfSkeleton() }
        items(state.shelves.size, key = { "shelf-$it" }, contentType = { "shelf" }) { i ->
            Shelf(state.shelves[i], { item -> item.toNav()?.let(onNavigate) })
        }
        if (!state.loading && state.shelves.isEmpty()) {
            item(key = "empty", contentType = "empty") { EmptyState(OndaraIcons.Wave, "Nada por aquí", message = state.error) }
        }
    }
}
