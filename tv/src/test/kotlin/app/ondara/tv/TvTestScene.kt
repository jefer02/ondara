package app.ondara.tv

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.PlayerState
import app.ondara.core.update.AppUpdate
import app.ondara.tv.player.TvNowPlayingContent
import app.ondara.tv.player.TvPlayerActions
import app.ondara.tv.player.TvLyricsState
import app.ondara.tv.player.TvStage
import app.ondara.core.model.LyricLine
import app.ondara.core.model.Lyrics
import app.ondara.tv.update.TvUpdateActions
import app.ondara.tv.update.TvUpdateDialog
import app.ondara.tv.update.TvUpdateState
import app.ondara.tv.update.isDialog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.isFocused
import androidx.test.core.app.ApplicationProvider
import app.ondara.core.designsystem.theme.ThemeJson
import app.ondara.core.designsystem.theme.ThemeSpec
import app.ondara.core.domain.perf.HardwareDecoder
import app.ondara.core.domain.perf.TvHardware
import app.ondara.core.domain.perf.TvVisualMode
import app.ondara.core.domain.perf.VideoCodec
import app.ondara.core.model.Album
import app.ondara.core.model.Artist
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PerformanceReason
import app.ondara.core.model.PerformanceStatus
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.Playlist
import app.ondara.core.model.Song
import app.ondara.core.tvui.TvTheme
import app.ondara.core.domain.VideoModeState
import app.ondara.core.model.MusicVideoType
import app.ondara.tv.home.TvHomeContent
import app.ondara.tv.player.TV_WATCH_CONTEXT
import app.ondara.tv.videos.TvVideoRow
import app.ondara.tv.videos.TvVideosContent
import app.ondara.tv.videos.TvVideosState
import app.ondara.tv.home.TvHomeState
import app.ondara.tv.home.TvShelf
import app.ondara.tv.settings.TvSettingsContent
import androidx.compose.runtime.mutableStateOf
import app.ondara.core.model.AlbumPage
import app.ondara.core.model.ArtistPage
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicVideoType
import app.ondara.core.model.PlaylistPage
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.SavedItem
import app.ondara.tv.browse.TvBrowseHost
import app.ondara.tv.browse.TvBrowseStack
import app.ondara.tv.browse.TvDetailActions
import app.ondara.tv.browse.TvDetailContent
import app.ondara.tv.browse.TvDetailKind
import app.ondara.tv.browse.TvDetailRef
import app.ondara.tv.browse.TvDetailState
import app.ondara.tv.browse.detailRef
import app.ondara.tv.browse.rememberTvBrowseStack
import app.ondara.tv.browse.toTile
import app.ondara.tv.library.TvLibraryActions
import app.ondara.tv.library.TvLibraryContent
import app.ondara.tv.library.TvLibraryState
import app.ondara.tv.search.TvKey
import app.ondara.tv.search.TvQueryEditor
import app.ondara.tv.search.TvResultKind
import app.ondara.tv.search.TvRowLoad
import app.ondara.tv.search.TvSearchActions
import app.ondara.tv.search.TvSearchContent
import app.ondara.tv.search.TvSearchPanel
import app.ondara.tv.search.TvSearchResults
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import java.io.File
import kotlin.coroutines.EmptyCoroutineContext

internal val ondaraSpec: ThemeSpec by lazy {
    ThemeJson.decode(File("../core/designsystem/src/main/assets/themes/ondara.json").readText())
}

/** Portadas generadas en memoria (degradados): capturas reproducibles sin red. */
internal object TestCovers {
    private val palette = intArrayOf(
        0xFF8E5BD8.toInt(), 0xFFE0734A.toInt(), 0xFF3F8FC9.toInt(), 0xFF2E9E7A.toInt(), 0xFFD84F7A.toInt(),
        0xFFC9A13F.toInt(), 0xFF5A6BD8.toInt(), 0xFF7AC94F.toInt(), 0xFFB04FD8.toInt(), 0xFF4FC9C3.toInt(),
    )

    fun url(i: Int) = "https://prueba.ondara/portada/$i.jpg"

    @OptIn(DelicateCoilApi::class)
    fun install(): ImageLoader {
        val loader = ImageLoader.Builder(ApplicationProvider.getApplicationContext())
            .memoryCache(null)
            .diskCache(null)
            .interceptorCoroutineContext(EmptyCoroutineContext)
            .components {
                add(object : Interceptor {
                    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                        val request = chain.request
                        val index = request.data.toString().substringAfterLast('/').substringBefore('.').toIntOrNull() ?: 0
                        return SuccessResult(cover(index).asImage(), request, DataSource.MEMORY_CACHE)
                    }
                })
            }
            .build()
        SingletonImageLoader.setUnsafe(loader)
        return loader
    }

    private fun cover(index: Int): Bitmap {
        val size = 256
        val a = palette[index % palette.size]
        val b = palette[(index * 3 + 4) % palette.size]
        return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
            val canvas = Canvas(bitmap)
            val paint = Paint().apply { shader = LinearGradient(0f, 0f, size.toFloat(), size.toFloat(), a, b, Shader.TileMode.CLAMP) }
            canvas.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
            paint.shader = null
            paint.color = 0x33FFFFFF
            canvas.drawCircle(size * 0.7f, size * 0.35f, size * 0.22f, paint)
        }
    }
}

private val titles = listOf(
    "Otra frecuencia", "Luz de noviembre", "Mar abierto", "Ciudad dormida", "Horizonte", "Marea alta", "Calma",
    "Norte", "Lluvia de verano", "Satélite", "Faro", "Río lento",
)
private val artists = listOf("Aurora Vela", "Los Satélites", "Marea", "Nube Norte", "Clara Fénix", "Delta Sur")

internal fun sampleSong(i: Int) = Song(
    id = "cancion-$i",
    title = titles[i % titles.size],
    artists = listOf(ArtistRef("artista-${i % artists.size}", artists[i % artists.size])),
    thumbnailUrl = TestCovers.url(i),
)

internal fun sampleHome(): TvHomeState {
    val recent = List(10) { MusicItem.SongItem(sampleSong(it)) }
    val forYou = List(10) { MusicItem.SongItem(sampleSong(it + 20)) }
    val albums = List(8) { MusicItem.AlbumItem(Album("album-$it", titles[(it + 5) % titles.size], listOf(ArtistRef("a", artists[it % artists.size])), thumbnailUrl = TestCovers.url(it + 40))) }
    val artistsRow = List(8) { MusicItem.ArtistItem(Artist("artista-$it", artists[it % artists.size], TestCovers.url(it + 60))) }
    val playlists = List(8) { MusicItem.PlaylistItem(Playlist("lista-$it", "Mix ${titles[it % titles.size]}", author = "Ondara", thumbnailUrl = TestCovers.url(it + 80))) }
    return TvHomeState(
        loading = false,
        featured = recent.first(),
        shelves = listOf(
            TvShelf("recent", "Continuar escuchando", recent),
            TvShelf("feed-0", "Selecciones rápidas", forYou),
            TvShelf("feed-1", "Álbumes para ti", albums),
            TvShelf("feed-2", "Artistas que te gustan", artistsRow),
            TvShelf("feed-3", "Mixes", playlists),
        ),
    )
}

internal fun sampleSnapshot(tier: PerformanceTier, mode: TvVisualMode = TvVisualMode.AUTO) = app.ondara.tv.TvPerformanceSnapshot(
    mode = mode,
    status = PerformanceStatus(tier, PerformanceReason.BLUR_PROBE, mode.name, jankPercent = 1.2f),
    hardware = TvHardware(
        totalRamBytes = 1_780L * 1024 * 1024,
        availableRamBytes = 640L * 1024 * 1024,
        lowRam = false,
        cores = 4,
        sdk = 34,
        refreshHz = 60f,
        decoders = listOf(
            HardwareDecoder(VideoCodec.H264, "c2.amlogic.avc", 4096, 2304, 60, 60),
            HardwareDecoder(VideoCodec.VP9, "c2.amlogic.vp9", 4096, 2304, 60, 60),
        ),
        soc = "Amlogic S905X4",
        model = "Televisor de prueba",
    ),
    probePercent = 3f,
)

/** La app de TV con pantallas sin red: Inicio y Ajustes con datos de prueba, el resto como en la app real. */
@Composable
internal fun TestTvApp(
    tier: PerformanceTier,
    home: TvHomeState,
    reduceMotion: Boolean = true,
    playing: Boolean = false,
    onExit: (Boolean) -> Unit = {},
    onPlay: (MusicItem) -> Unit = {},
    player: PlayerState? = null,
    playerActions: TvPlayerActions = TvPlayerActions(),
    stage: TvStage = TvStage(),
    openPlayer: Flow<Long> = emptyFlow(),
    update: TvUpdateState = TvUpdateState.Idle,
    initial: String = TvRoutes.HOME,
    videos: TvVideosState = sampleVideos(),
    onPlayVideo: (TvVideoRow, Int) -> Unit = { _, _ -> },
    search: TvSearchPanel = sampleSearchStart(),
    searchQuery: String = "",
    searchResults: (String) -> TvSearchPanel = ::sampleResults,
    voice: Boolean = false,
    library: TvLibraryState = sampleLibrary(),
    openSearch: Flow<Unit> = emptyFlow(),
) {
    TvTheme(ondaraSpec, tier = tier, reduceMotion = reduceMotion) {
        TvShell(
            isPlaying = { playing },
            onExit = onExit,
            onNavigated = {},
            hasQueue = player?.current != null,
            openPlayer = openPlayer,
            openSearch = openSearch,
            dialogOpen = update.isDialog,
            initialRoute = initial,
        ) { route, ready, _ ->
            when (route) {
                TvRoutes.NOW -> {
                    TvNowPlayingContent(player ?: PlayerState(), remember { mutableLongStateOf(83_000L) }, playerActions, stage)
                    LaunchedEffect(Unit) { ready() }
                }
                TvRoutes.HOME -> TvHomeContent(home, onPlay = onPlay, onRetry = {}, onContentReady = ready)
                TvRoutes.SETTINGS -> {
                    TvSettingsContent(sampleSnapshot(tier), "0.3.25", onMode = {})
                    LaunchedEffect(Unit) { ready() }
                }
                TvRoutes.SEARCH -> TestSearch(search, searchQuery, searchResults, voice, onPlay, ready)
                TvRoutes.VIDEOS -> TvVideosContent(videos, onPlay = onPlayVideo, onRetry = {}, onContentReady = ready)
                else -> TestLibrary(library, onPlay, ready)
            }
        }
        TvUpdateDialog(update, TvUpdateActions())
    }
}

private val videoTitles = listOf(
    "Otra frecuencia (Video oficial)", "Luz de noviembre", "Mar abierto (En vivo)", "Ciudad dormida", "Horizonte",
    "Marea alta (Sesión acústica)", "Calma", "Norte (Video oficial)",
)

/** Vídeo de prueba: 16:9, con duración y tipo; los pares son oficiales. */
internal fun sampleVideo(i: Int) = Song(
    id = "video-$i",
    title = videoTitles[i % videoTitles.size],
    artists = listOf(ArtistRef("artista-${i % artists.size}", artists[i % artists.size])),
    durationSec = 150 + i * 17,
    thumbnailUrl = TestCovers.url(i),
    videoType = if (i % 2 == 0) MusicVideoType.OFFICIAL_VIDEO else MusicVideoType.USER_VIDEO,
)

internal fun sampleVideos(): TvVideosState {
    val rows = listOf(
        TvVideoRow("for-you", "Videos para ti", List(8) { sampleVideo(it) }),
        TvVideoRow("home/nuevos videos musicales", "Nuevos videos musicales", List(8) { sampleVideo(it + 10) }),
        TvVideoRow("artists", "Videos de tus artistas", List(6) { sampleVideo(it + 20) }, subtitle = "Aurora Vela, Marea"),
        TvVideoRow("live", "En vivo y conciertos", List(6) { sampleVideo(it + 30) }),
    )
    return TvVideosState(loading = false, featured = rows[0].videos[0], featuredRow = rows[0], rows = rows)
}

/** Lo que suena se puso desde Videos: modo vídeo, con el vídeo ya en pantalla y la letra apagada. */
internal fun sampleWatching() = samplePlayer().copy(
    queue = List(8) { sampleVideo(it) },
    context = PlaybackContext(TV_WATCH_CONTEXT, "Videos para ti"),
)

internal fun sampleWatchStage() = TvStage(video = VideoModeState.Playing("video-0"), videoSize = 1280 to 720, lyricsEnabled = false)

/** Cola de prueba: suena la canción 3 de 12, con contexto. */
internal fun samplePlayer(playing: Boolean = true) = PlayerState(
    queue = List(12) { sampleSong(it + 3) },
    currentIndex = 0,
    isPlaying = playing,
    durationMs = 214_000L,
    context = PlaybackContext("playlist", "Mix Otra frecuencia"),
)

/** Letra sincronizada inventada para las capturas (no es la de ninguna canción real). La posición de prueba es 1:23. */
internal fun sampleLyrics(): Lyrics {
    val text = listOf(
        "Se apaga la ciudad detrás del vidrio",
        "y queda tu canción en la ventana",
        "contamos los semáforos en rojo",
        "como si fueran luces de mañana",
        "No hace falta decir nada",
        "la radio ya lo dice por los dos",
        "otra vuelta a la avenida",
        "otra frecuencia, otra voz",
        "Si mañana nos perdemos",
        "que nos encuentre este rumor",
    )
    return Lyrics(text.mapIndexed { i, line -> LyricLine(60_000L + i * 7_000L, 67_000L + i * 7_000L, line) }, synced = true, provider = "prueba")
}

internal fun sampleStage(lyrics: TvLyricsState = TvLyricsState.Ready(sampleLyrics()), lyricsEnabled: Boolean = true) =
    TvStage(lyricsEnabled = lyricsEnabled, lyrics = lyrics)

internal fun sampleUpdate() = AppUpdate(
    version = "0.4.0",
    downloadUrl = "https://github.com/jefer02/ondara/releases/download/v0.4.0/Ondara-TV-0.4.0.apk",
    notes = listOf("Reproductor de TV con Anterior, Pausa y Siguiente", "Ondara TV se actualiza sola"),
    fileName = "Ondara-TV-0.4.0.apk",
)

/** Texto del elemento con foco (texto propio o descripción fusionada), para las aserciones. */
internal fun SemanticsNodeInteractionsProvider.focusedLabel(): String {
    // Con un diálogo abierto hay un foco por ventana: manda el del diálogo (la última raíz).
    val config = onAllNodes(isFocused()).fetchSemanticsNodes().last().config
    val text = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
    val description = config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
    return listOf(description, text).filter { it.isNotBlank() }.joinToString(" | ")
}

/** Buscar con datos de prueba: el teclado escribe de verdad y «Buscar» muestra [results] de esa consulta. */
@Composable
internal fun TestSearch(
    initial: TvSearchPanel,
    initialQuery: String,
    results: (String) -> TvSearchPanel,
    voice: Boolean,
    onPlay: (MusicItem) -> Unit,
    ready: () -> Unit,
) {
    val query = remember { mutableStateOf(initialQuery) }
    val panel = remember { mutableStateOf(initial) }
    val stack = rememberTvBrowseStack()
    val actions = remember {
        TvSearchActions(
            key = { key ->
                if (key == TvKey.Submit) {
                    panel.value = results(query.value)
                } else {
                    query.value = TvQueryEditor.apply(query.value, key)
                    panel.value = panel.value.copy(typed = query.value, submitted = null)
                }
            },
            submit = { text ->
                query.value = text
                panel.value = results(text)
            },
            item = { item -> item.detailRef()?.let(stack::push) ?: onPlay(item) },
            voice = if (voice) ({}) else null,
        )
    }
    TvBrowseHost(
        stack,
        root = { TvSearchContent(query, panel.value, actions, ready) },
        detail = { ref, back -> TestDetail(ref, stack, back, onPlay) },
    )
}

@Composable
internal fun TestLibrary(state: TvLibraryState, onPlay: (MusicItem) -> Unit, ready: () -> Unit) {
    val stack = rememberTvBrowseStack()
    val navigate = LocalTvNavigate.current
    val actions = remember(navigate) {
        TvLibraryActions(tile = { _, tile -> tile.item.detailRef()?.let(stack::push) ?: onPlay(tile.item) }, navigate = navigate)
    }
    TvBrowseHost(
        stack,
        root = { TvLibraryContent(state, actions, ready) },
        detail = { ref, back -> TestDetail(ref, stack, back, onPlay) },
    )
}

@Composable
private fun TestDetail(ref: TvDetailRef, stack: TvBrowseStack, back: () -> Unit, onPlay: (MusicItem) -> Unit) {
    val actions = remember(ref) {
        TvDetailActions(
            play = { index, _ -> onPlay(MusicItem.SongItem(sampleDetail(ref).songs[index])) },
            item = { item -> item.detailRef()?.let(stack::push) ?: onPlay(item) },
            back = back,
        )
    }
    TvDetailContent(sampleDetail(ref), actions)
}

private fun sampleVideo(i: Int) = sampleSong(i).copy(id = "video-$i", videoType = MusicVideoType.OFFICIAL_VIDEO, durationSec = 241)

internal fun sampleAlbum(i: Int) = Album("album-$i", titles[(i + 5) % titles.size], listOf(ArtistRef("artista-${i % artists.size}", artists[i % artists.size])), year = 2020 + i % 5, thumbnailUrl = TestCovers.url(i + 40))
internal fun sampleArtist(i: Int) = Artist("artista-$i", artists[i % artists.size], TestCovers.url(i + 60), subscribers = "${i + 1},2 M suscriptores")
internal fun samplePlaylist(i: Int, source: PlaylistSource = PlaylistSource.ONDARA, local: Boolean = false) =
    Playlist("lista-$i", "Mix ${titles[i % titles.size]}", author = "Ondara", songCount = 12 + i, thumbnailUrl = TestCovers.url(i + 80), isLocal = local, source = source)

/** Buscar al abrir: búsquedas recientes y lo abierto hace poco. */
internal fun sampleSearchStart() = TvSearchPanel(
    history = listOf("aurora vela", "mar abierto", "los satélites en vivo", "lluvia de verano"),
    recent = listOf(
        MusicItem.ArtistItem(sampleArtist(0)).toTile(),
        MusicItem.AlbumItem(sampleAlbum(1)).toTile(),
        MusicItem.SongItem(sampleSong(3)).toTile(),
        MusicItem.PlaylistItem(samplePlaylist(2)).toTile(),
        MusicItem.SongItem(sampleSong(6)).toTile(),
    ),
)

/** Escribiendo «aur»: sugerencias a la derecha y coincidencias debajo. */
internal fun sampleTyping() = TvSearchPanel(
    typed = "aur",
    suggestions = listOf("aurora vela", "aurora vela en vivo", "aurora vela marea alta", "aurora boreal"),
    matches = listOf(
        MusicItem.ArtistItem(sampleArtist(0)).toTile(),
        MusicItem.SongItem(sampleSong(0)).toTile(),
        MusicItem.SongItem(sampleSong(6)).toTile(),
        MusicItem.AlbumItem(sampleAlbum(0)).toTile(),
    ),
)

internal fun sampleResults(query: String) = TvSearchPanel(
    typed = query,
    suggestions = listOf("$query en vivo", "$query acústico"),
    submitted = query,
    results = TvSearchResults.build(
        mapOf(
            TvResultKind.SONGS to TvRowLoad.Done(List(10) { MusicItem.SongItem(sampleSong(it)) }),
            TvResultKind.VIDEOS to TvRowLoad.Done(List(6) { MusicItem.SongItem(sampleVideo(it + 100)) }),
            TvResultKind.ALBUMS to TvRowLoad.Done(List(8) { MusicItem.AlbumItem(sampleAlbum(it)) }),
            TvResultKind.ARTISTS to TvRowLoad.Done(List(6) { MusicItem.ArtistItem(sampleArtist(it)) }),
            TvResultKind.PLAYLISTS to TvRowLoad.Done(List(6) { MusicItem.PlaylistItem(samplePlaylist(it)) }),
        ),
    ),
)

internal fun sampleNoResults(query: String) = TvSearchPanel(
    typed = query,
    submitted = query,
    results = TvSearchResults.build(TvResultKind.entries.associateWith { TvRowLoad.Done(emptyList()) }),
)

internal fun sampleLibrary() = TvLibraryState.build(
    favorites = List(12) { sampleSong(it + 30) },
    playlists = listOf(
        samplePlaylist(0, local = true),
        samplePlaylist(1, PlaylistSource.YOUTUBE, local = true),
        samplePlaylist(2, PlaylistSource.SPOTIFY, local = true),
        samplePlaylist(3, PlaylistSource.YOUTUBE, local = true),
    ),
    saved = List(5) { SavedItem(MusicItem.AlbumItem(sampleAlbum(it)), addedAtMs = it.toLong()) } +
        List(4) { SavedItem(MusicItem.ArtistItem(sampleArtist(it)), addedAtMs = it.toLong()) },
    history = List(10) { sampleSong(it) },
    downloads = emptyList(),
)

/** Detalle de prueba: un álbum de 12 canciones, una playlist o un artista con populares, álbumes y vídeos. */
internal fun sampleDetail(ref: TvDetailRef): TvDetailState = when (ref.kind) {
    TvDetailKind.ALBUM -> TvDetailState.album(ref, AlbumPage(sampleAlbum(1), List(12) { sampleSong(it).copy(durationSec = 180 + it * 7) }))
    TvDetailKind.PLAYLIST -> TvDetailState.playlist(ref, PlaylistPage(samplePlaylist(1, PlaylistSource.YOUTUBE, local = true), List(20) { sampleSong(it + 10).copy(durationSec = 200 + it) }))
    TvDetailKind.ARTIST -> TvDetailState.artist(
        ref,
        ArtistPage(
            sampleArtist(0),
            topSongs = List(5) { sampleSong(it * 2).copy(durationSec = 210) },
            shelves = listOf(
                HomeShelf("Álbumes", items = List(6) { MusicItem.AlbumItem(sampleAlbum(it)) }),
                HomeShelf("Sencillos", items = List(6) { MusicItem.AlbumItem(sampleAlbum(it + 6)) }),
                HomeShelf("Videos", items = List(4) { MusicItem.SongItem(sampleVideo(it + 120)) }),
            ),
        ),
    )
}
