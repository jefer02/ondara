package app.ondara.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.display
import kotlinx.coroutines.delay

internal const val FeaturedSectionsKey = "featured-sections"
private const val RandomSection = "random-music"
private const val SectionIntervalMs = 4_000L
private const val SectionTransitionMs = 380
private val SectionBlur = 18.dp

private data class Recommendation(val shelf: HomeShelf, val item: MusicItem)

/** Una portada por sección, con preferencia por las playlists. O(n) en las pistas y recomendaciones de Inicio. */
private fun HomeUiState.featuredSections(): Map<String, Recommendation?> = buildMap {
    if (randomMusicCandidates().any()) put(RandomSection, null)
    val groups = shelves + listOf(
        HomeShelf("Top Picks para ti", items = personal.topPicks.map { it.item }),
        HomeShelf("Hecho para ti", items = personal.mixes.map { MusicItem.PlaylistItem(it) }),
        HomeShelf("Novedades", items = personal.releases.ifEmpty { catalogReleases }),
    )
    for (shelf in groups) {
        val item = shelf.items.firstOrNull { it is MusicItem.PlaylistItem && it.key !in this }
            ?: shelf.items.firstOrNull { it.key !in this }
        if (item != null) put(item.key, Recommendation(shelf, item))
    }
}

@Composable
internal fun FeaturedSections(state: HomeUiState, send: (HomeEvent) -> Unit, listState: LazyListState, height: Dp) {
    val sections = remember(state) { state.featuredSections() }
    if (sections.isEmpty()) return
    val keys = remember(sections) { sections.keys.toList() }
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var paused by rememberSaveable { mutableStateOf(false) }
    val selected = selection?.takeIf { it in sections } ?: keys.first()
    val next = keys[(keys.indexOf(selected) + 1) % keys.size]
    val inView by remember(listState) {
        derivedStateOf {
            val layout = listState.layoutInfo
            layout.visibleItemsInfo.any {
                val middle = it.offset + it.size / 2
                it.key == FeaturedSectionsKey && middle in layout.viewportStartOffset until layout.viewportEndOffset
            }
        }
    }
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val rotating = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !paused && inView && selected != next
    LaunchedEffect(rotating, selected, next, state.randomSong?.id) {
        if (rotating) {
            delay(SectionIntervalMs)
            selection = next
        }
    }
    val reduced = OndaraTheme.motion.reduced
    val maxBlur = if (!reduced && OndaraTheme.blurEffects) minOf(SectionBlur, OndaraTheme.materials.blur) else 0.dp
    Box(Modifier.fillMaxWidth().height(height).clipToBounds()) {
        AnimatedContent(
            targetState = selected,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                val fade = if (reduced) snap() else tween<Float>(SectionTransitionMs)
                fadeIn(fade) togetherWith fadeOut(fade)
            },
            label = "featuredSection",
        ) { key ->
            val initialRecommendation = remember(key) { sections[key] }
            val blur by transition.animateFloat(
                transitionSpec = { if (reduced) snap() else tween(SectionTransitionMs) },
                label = "sectionBlur",
            ) { phase -> if (phase == EnterExitState.Visible) 0f else 1f }
            FeaturedPanel(
                sections[key] ?: initialRecommendation, state, send, active = key == selected,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    val radius = blur * maxBlur.toPx()
                    renderEffect = if (radius > 0f) {
                        BlurEffect(radius, radius, TileMode.Clamp)
                    } else {
                        null
                    }
                },
            )
        }
        if (keys.size > 1) {
            FeaturedControls(paused, { paused = !paused }, { selection = next }, Modifier.align(Alignment.BottomEnd))
        }
    }
}

@Composable
private fun FeaturedPanel(
    recommendation: Recommendation?,
    state: HomeUiState,
    send: (HomeEvent) -> Unit,
    active: Boolean,
    modifier: Modifier,
) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val type = OndaraTheme.type
    val randomSong = state.randomSong
    val item = recommendation?.item
    val (title, subtitle, cover) = item?.display()
        ?: Triple(randomSong?.let(::heroTitle) ?: "Música aleatoria", "", randomSong?.thumbnailUrl)
    val image = cover ?: (item as? MusicItem.PlaylistItem)?.playlist?.artworkUrls?.firstOrNull()
    Box(modifier.then(if (active) Modifier else Modifier.semantics { hideFromAccessibility() })) {
        if (image == null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.surfaceHigh, colors.background))))
        } else {
            Artwork(image, Modifier.fillMaxSize(), shape = RectangleShape, sizePx = 1080)
        }
        HeroScrims(colors.background)
        Column(
            Modifier.align(Alignment.BottomStart).padding(horizontal = spacing.screen, vertical = spacing.touch + spacing.md),
            verticalArrangement = Arrangement.spacedBy(spacing.sm),
        ) {
            val label = if (recommendation == null) randomSong?.let { "Te salió" } else subtitle.ifBlank { recommendation.shelf.title }
            if (!label.isNullOrBlank()) Text(label, style = type.bodyStrong, color = colors.onMuted, maxLines = 1)
            Text(title, Modifier.semantics { heading() }, style = type.display, color = colors.onBackground, maxLines = 2)
            if (recommendation == null) {
                OndaraButton("Girar", { send(HomeEvent.PlayRandom) }, icon = OndaraIcons.Shuffle, style = ButtonStyle.TONAL, enabled = active)
            } else {
                val song = recommendation.item is MusicItem.SongItem
                OndaraButton(
                    if (song) "Reproducir" else "Abrir",
                    { send(HomeEvent.Open(recommendation.item, recommendation.shelf)) },
                    icon = if (song) OndaraIcons.Play else OndaraIcons.ChevronRight,
                    style = ButtonStyle.TONAL,
                    enabled = active,
                )
            }
        }
    }
}

@Composable
private fun FeaturedControls(paused: Boolean, onToggle: () -> Unit, onNext: () -> Unit, modifier: Modifier) {
    val colors = OndaraTheme.colors
    Row(modifier.padding(end = OndaraTheme.spacing.screen)) {
        OndaraIconButton(
            if (paused) OndaraIcons.Play else OndaraIcons.Pause,
            if (paused) "Reanudar cambio de sección" else "Pausar cambio de sección",
            onToggle, tint = colors.onBackground, size = 18.dp,
        )
        OndaraIconButton(OndaraIcons.Next, "Siguiente sección", onNext, tint = colors.onBackground, size = 18.dp)
    }
}
