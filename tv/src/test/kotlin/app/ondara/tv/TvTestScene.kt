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
) {
    TvTheme(ondaraSpec, tier = tier, reduceMotion = reduceMotion) {
        TvShell(
            isPlaying = { playing },
            onExit = onExit,
            onNavigated = {},
            hasQueue = player?.current != null,
            openPlayer = openPlayer,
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
                TvRoutes.SEARCH -> Upcoming("Buscar", "Teclado para el control, voz si el televisor la ofrece y texto desde tu teléfono.")
                TvRoutes.VIDEOS -> TvVideosContent(videos, onPlay = onPlayVideo, onRetry = {}, onContentReady = ready)
                else -> Upcoming("Biblioteca", "Lo guardado en este televisor y, con tu teléfono conectado, sus playlists.")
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
