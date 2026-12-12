package app.ondara.feature.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicItem
import app.ondara.core.model.PerformanceTier
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.rememberArtworkPalette
import kotlin.math.abs
import kotlin.math.roundToInt

@Immutable
data class RandomRoll(val queue: List<Song>, val durationMs: Int)

private fun HomeUiState.recommendations(): Sequence<MusicItem> =
    shelves.asSequence().flatMap { it.items.asSequence() } + personal.topPicks.asSequence().map { it.item } + catalogReleases.asSequence()

/** Busca una colección del catálogo cuando sus recomendaciones no traen canciones sueltas. O(n). */
internal fun HomeUiState.randomCatalogCollection(): MusicItem? {
    if (!historyLoaded || randomHistory.isNotEmpty() || recommendations().any { it is MusicItem.SongItem }) return null
    return (shelves.asSequence().flatMap { it.items.asSequence() } + catalogReleases.asSequence()).firstOrNull {
        it is MusicItem.AlbumItem || it is MusicItem.PlaylistItem && !it.playlist.isLocal
    }
}

/** O(n) tiempo y espacio para reunir las pistas, conservando sus ids de origen. */
internal fun HomeUiState.randomPool(): List<Song> {
    val recommended = if (randomHistory.isEmpty()) {
        recommendations().filterIsInstance<MusicItem.SongItem>().map { it.song }.toList() + randomRecommendations
    } else emptyList()
    return (randomHistory + randomFavorites + randomDownloads + randomLibrary + recommended).distinctBy(Song::id)
}

private val ReelLight = Color(0xffdea0ac)
private val ReelDeep = Color(0xff7c82b4)

/** Distancia circular con signo respecto al centro del carrete. O(1). */
internal fun reelDistance(index: Int, progress: Float, count: Int): Float {
    val center = count / 2f
    return (index - progress + center).mod(count.toFloat()) - center
}

@Composable
internal fun RandomPlayHero(state: HomeUiState, send: (HomeEvent) -> Unit, height: Dp, onNext: (() -> Unit)? = null) {
    val pool = remember(
        state.randomHistory, state.randomFavorites, state.randomDownloads, state.randomLibrary,
        state.randomRecommendations, state.shelves, state.personal.topPicks, state.catalogReleases,
    ) { state.randomPool() }
    val roll = state.randomRoll
    val winner = state.randomWinner
    val tier = OndaraTheme.tier
    val motion = OndaraTheme.motion
    val animate = !motion.reduced && tier != PerformanceTier.MINIMAL
    val rolling = roll != null
    val count = when (tier) {
        PerformanceTier.FULL -> 10
        PerformanceTier.LIGHT -> 5
        PerformanceTier.MINIMAL -> 3
    }
    val covers = remember(roll, winner, pool, count) {
        val candidates = roll?.queue ?: (listOfNotNull(winner) + pool).distinctBy(Song::id)
        candidates.filterIndexed { index, song -> index == 0 || song.thumbnailUrl != null }.take(count)
    }
    val reel = remember { Animatable(0f) }
    LaunchedEffect(roll, covers.size, animate) {
        if (roll == null || !animate || covers.size < 2) {
            reel.snapTo(0f)
        } else {
            val turns = 2 + roll.durationMs / 2_500
            reel.snapTo(1f)
            reel.animateTo((covers.size * turns).toFloat(), motion.heroReel(roll.durationMs))
        }
    }

    val background = OndaraTheme.colors.background
    val ink = OndaraTheme.colors.onBackground
    val tint = if (tier == PerformanceTier.FULL) rememberArtworkPalette(winner?.thumbnailUrl)?.dominant else null
    val top = lerp(background, tint ?: ReelLight, if (OndaraTheme.colors.isDark) .55f else .65f)
    val bottom = lerp(background, ReelDeep, .65f)
    BoxWithConstraints(Modifier.fillMaxWidth().height(height).clipToBounds()
        .background(Brush.verticalGradient(listOf(top, bottom)))) {
        // Medidas normalizadas del carrete de la referencia, ancladas al borde derecho.
        val unit = maxHeight / 527f
        val center = unit * 230.5f
        val focus = (unit * 221f).coerceAtMost(maxWidth * .65f)
        val coverShape = RoundedCornerShape(unit * 25f)
        if (covers.isEmpty() && (state.loading || state.catalogLoading)) {
            Skeleton(Modifier.align(Alignment.TopEnd).offset(x = unit * 28f, y = center - focus / 2f).size(focus), coverShape)
        }
        covers.forEachIndexed { index, song ->
            androidx.compose.runtime.key(song.id) {
                Artwork(song.thumbnailUrl, Modifier.align(Alignment.TopEnd)
                    .offset(x = unit * 28f, y = center - focus / 2f)
                    .size(focus)
                    .graphicsLayer {
                        val distance = reelDistance(index, reel.value, covers.size)
                        val near = (1f - abs(distance)).coerceIn(0f, 1f)
                        val scale = (187f + 34f * near) / 221f
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(1f, .5f)
                        translationY = ((unit * 207f).toPx() * distance) + (unit * 17f).toPx() * distance.coerceIn(-1f, 1f)
                        rotationX = if (tier == PerformanceTier.FULL) (-distance * 18f).coerceIn(-50f, 50f) else 0f
                        cameraDistance = 14f * density
                        alpha = (2.7f - abs(distance)).coerceIn(0f, 1f)
                    }, shape = coverShape, sizePx = if (tier == PerformanceTier.FULL) 544 else 280)
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to background.copy(alpha = .88f),
            .46f to Color.Transparent,
            .63f to background.copy(alpha = .75f),
            .88f to background,
        )))
        if (onNext != null) {
            Box(Modifier.align(Alignment.TopEnd).padding(8.dp)) {
                OndaraIconButton(
                    OndaraIcons.Next, "Siguiente destacado", onNext,
                    tint = ink, container = OndaraTheme.colors.surface, containerSize = 48.dp, size = 18.dp,
                )
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = 32.dp, end = 32.dp, bottom = 64.dp)) {
            Text(if (winner != null && !rolling) "Te salió" else "¡Gacha por aquí!",
                style = OndaraTheme.type.label.copy(fontSize = 16.sp, lineHeight = 19.sp), color = ink.copy(alpha = .82f))
            Text(if (winner != null && !rolling) heroTitle(winner) else "Reproducciones aleatorias",
                Modifier.semantics { heading() }, style = OndaraTheme.type.title.copy(
                    fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-.06).em,
                ), color = ink, maxLines = 2)
            Spacer(Modifier.height(11.dp))
            DicePill(rolling, animate, pool.isNotEmpty()) { send(HomeEvent.RollDice(animate)) }
        }
    }
}

@Composable
private fun DicePill(rolling: Boolean, animate: Boolean, hasTracks: Boolean, onClick: () -> Unit) {
    val rotation = remember { Animatable(0f) }
    val motion = OndaraTheme.motion
    LaunchedEffect(rolling, animate) {
        if (!animate) {
            rotation.snapTo(0f)
        } else if (rolling) {
            while (true) {
                rotation.animateTo(rotation.value + 360f, motion.diceTurn())
                rotation.snapTo(0f)
            }
        } else {
            val rest = (rotation.value / 90f).roundToInt() * 90f
            rotation.animateTo(rest, motion.bouncy(.45f, 300f))
        }
    }
    val enabled = hasTracks && !rolling
    Box(
        Modifier.heightIn(min = OndaraTheme.spacing.touch)
            .pressable(enabled = enabled, haptic = true, onClickLabel = "Girar el dado y reproducir", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(Modifier.background(Color.White.copy(alpha = if (hasTracks) .82f else .55f), CircleShape)
            .padding(horizontal = 13.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(21.dp).graphicsLayer { rotationZ = rotation.value }) {
                drawRoundRect(Color.White, cornerRadius = CornerRadius(4.5.dp.toPx()))
                val near = size.width * .28f
                val far = size.width * .72f
                val pip = 2.1.dp.toPx()
                val ink = Color(0xff3c3c3c)
                drawCircle(ink, pip, Offset(near, near))
                drawCircle(ink, pip, Offset(near, far))
                drawCircle(ink, pip, center)
                drawCircle(ink, pip, Offset(far, near))
                drawCircle(ink, pip, Offset(far, far))
            }
            Spacer(Modifier.width(6.dp))
            Text(if (rolling) "Girando…" else "¡¡girar!!", style = OndaraTheme.type.label, color = Color(0xff232126))
        }
    }
}
