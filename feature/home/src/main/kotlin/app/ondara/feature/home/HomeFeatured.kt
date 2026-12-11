package app.ondara.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.display
import kotlinx.coroutines.delay

internal const val FeaturedSectionsKey = "featured-sections"
private const val SectionIntervalMs = 4_000L
private const val SectionTransitionMs = 620
private val SectionBlur = 28.dp

internal sealed interface FeaturedSection {
    val key: String

    data object Resume : FeaturedSection {
        override val key = "resume"
    }

    data class Recommendation(val shelf: HomeShelf, val item: MusicItem) : FeaturedSection {
        override val key get() = item.key
    }

    data object Random : FeaturedSection {
        override val key = "random-music"
    }
}

/** Escoge un destacado por sección del catálogo. O(n) en los elementos de Inicio. */
internal fun HomeUiState.featuredSections(): List<FeaturedSection> = buildList {
    val featuredItems = mutableSetOf<String>()
    heroSong?.let {
        add(FeaturedSection.Resume)
        featuredItems.add("s:" + it.id)
    }
    val groups = shelves + listOf(
        HomeShelf("Top Picks para ti", items = personal.topPicks.map { it.item }),
        HomeShelf("Hecho para ti", items = personal.mixes.map(MusicItem::PlaylistItem)),
        HomeShelf("Novedades", items = personal.releases.ifEmpty { catalogReleases }),
    )
    for (shelf in groups) {
        val item = shelf.items.firstOrNull { it is MusicItem.PlaylistItem && it.key !in featuredItems }
            ?: shelf.items.firstOrNull { it !is MusicItem.ArtistItem && it.key !in featuredItems }
        if (item != null) {
            featuredItems.add(item.key)
            add(FeaturedSection.Recommendation(shelf, item))
        }
    }
    if (randomMusicCandidates().any()) add(FeaturedSection.Random)
}

@Composable
internal fun FeaturedSections(
    state: HomeUiState,
    sections: List<FeaturedSection>,
    send: (HomeEvent) -> Unit,
    listState: LazyListState,
    modifier: Modifier,
) {
    var selection by rememberSaveable { mutableStateOf<String?>(null) }
    var paused by rememberSaveable { mutableStateOf(false) }
    var direction by remember { mutableIntStateOf(1) }
    var rolls by remember { mutableIntStateOf(0) }
    val reduced = OndaraTheme.motion.reduced
    val diceAngle = remember { Animatable(0f) }
    LaunchedEffect(rolls, reduced) {
        diceAngle.snapTo(0f)
        if (!reduced && rolls > 0) diceAngle.animateTo(360f, tween(480))
    }
    val index = sections.indexOfFirst { it.key == selection }.coerceAtLeast(0)
    val selected = sections[index]
    val next = sections[(index + 1) % sections.size]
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
    val rotating = lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && !paused && inView && sections.size > 1
    LaunchedEffect(rotating, selected.key, next.key, rolls) {
        if (rotating) {
            delay(SectionIntervalMs)
            direction = 1
            selection = next.key
        }
    }
    val step by rememberUpdatedState<(Int) -> Unit> { delta ->
        direction = delta
        selection = sections[(index + delta + sections.size) % sections.size].key
    }
    val swipe = if (sections.size < 2) Modifier else Modifier.pointerInput(Unit) {
        var distance = 0f
        detectHorizontalDragGestures(
            onDragStart = { distance = 0f },
            onDragEnd = {
                if (distance <= -40.dp.toPx()) step(1)
                if (distance >= 40.dp.toPx()) step(-1)
            },
        ) { change, delta ->
            change.consume()
            distance += delta
        }
    }
    val roll = {
        direction = 1
        selection = FeaturedSection.Random.key
        rolls++
        send(HomeEvent.PlayRandom)
    }
    val song = when (selected) {
        FeaturedSection.Resume -> state.heroSong
        FeaturedSection.Random -> state.randomSong
        is FeaturedSection.Recommendation -> null
    }
    Box(modifier.fillMaxWidth().clipToBounds().then(swipe).semantics { contentDescription = "Carrusel de Inicio" }) {
        FeaturedTransition(FeaturedPanel(selected, song, heroLabel(state)), direction)
        if (sections.size > 1) {
            Box(Modifier.matchParentSize().pressable(onClickLabel = "Cambiar destacado") { step(1) })
        }
        FeaturedActions(
            selected, state, send, { diceAngle.value }, roll,
            showDice = FeaturedSection.Random in sections,
            paused = paused,
            onPause = { paused = !paused },
            onNext = if (sections.size > 1) ({ step(1) }) else null,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 32.dp, end = 24.dp, bottom = 52.dp),
        )
    }
}

private data class FeaturedPanel(val section: FeaturedSection, val song: Song?, val resumeLabel: String?) {
    val key get() = section.key to song?.id
}

@Composable
private fun FeaturedTransition(panel: FeaturedPanel, direction: Int) {
    val reduced = OndaraTheme.motion.reduced
    val maxBlur = if (!reduced && OndaraTheme.blurEffects) minOf(SectionBlur, OndaraTheme.materials.blur) else 0.dp
    AnimatedContent(
        targetState = panel,
        contentKey = { it.key },
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            if (reduced) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                val motion = tween<Float>(SectionTransitionMs)
                val show = fadeIn(tween(520, delayMillis = 80)) + scaleIn(motion, initialScale = 1.05f) +
                    slideInHorizontally(tween(SectionTransitionMs)) { it * direction / 10 }
                val hide = fadeOut(tween(510, delayMillis = 100)) + scaleOut(motion, targetScale = 0.97f) +
                    slideOutHorizontally(tween(SectionTransitionMs)) { -it * direction / 10 }
                show togetherWith hide
            }
        },
        label = "featuredSection",
    ) { page ->
        val blur by transition.animateFloat(
            transitionSpec = {
                if (maxBlur == 0.dp) snap() else keyframes {
                    durationMillis = SectionTransitionMs
                    if (targetState == EnterExitState.PostExit) 1f at 260
                }
            },
            label = "sectionBlur",
        ) { phase -> if (phase == EnterExitState.Visible) 0f else 1f }
        FeaturedArtwork(page, active = page.key == panel.key, modifier = Modifier.fillMaxSize().graphicsLayer {
            val radius = blur * maxBlur.toPx()
            renderEffect = if (radius > 0f) BlurEffect(radius, radius, TileMode.Clamp) else null
        })
    }
}

@Composable
private fun FeaturedArtwork(page: FeaturedPanel, active: Boolean, modifier: Modifier) {
    val colors = OndaraTheme.colors
    val type = OndaraTheme.type
    val recommendation = page.section as? FeaturedSection.Recommendation
    val item = recommendation?.item
    val (title, subtitle, cover) = item?.display() ?: Triple(
        page.song?.let(::heroTitle) ?: "Música aleatoria",
        if (page.section == FeaturedSection.Resume) page.resumeLabel.orEmpty() else if (page.song != null) "Te salió" else "",
        page.song?.thumbnailUrl,
    )
    val label = subtitle.ifBlank { recommendation?.shelf?.title.orEmpty() }
    val image = cover?.takeIf(String::isNotBlank) ?: (item as? MusicItem.PlaylistItem)?.playlist?.artworkUrls?.firstOrNull()
    Box(modifier.then(if (active) Modifier else Modifier.semantics { hideFromAccessibility() })) {
        if (image == null) {
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(colors.surfaceHigh, colors.background))))
        } else {
            Artwork(image, Modifier.fillMaxSize(), shape = RectangleShape, sizePx = 1080)
        }
        HeroScrims(colors.background)
        Column(
            Modifier.align(Alignment.BottomStart).padding(start = 32.dp, end = 32.dp, bottom = 118.dp),
            verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.xs),
        ) {
            if (label.isNotBlank()) Text(label, style = type.bodyStrong, color = colors.onBackground.copy(alpha = 0.8f), maxLines = 1)
            Text(title, Modifier.semantics { heading() }, style = type.display, color = colors.onBackground, maxLines = 2)
        }
    }
}

@Composable
private fun FeaturedActions(
    selected: FeaturedSection,
    state: HomeUiState,
    send: (HomeEvent) -> Unit,
    diceAngle: () -> Float,
    onRoll: () -> Unit,
    showDice: Boolean,
    paused: Boolean,
    onPause: () -> Unit,
    onNext: (() -> Unit)?,
    modifier: Modifier,
) {
    val colors = OndaraTheme.colors
    val tint = colors.onBackground
    val container = colors.surface.copy(alpha = 0.88f)
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            when (selected) {
                FeaturedSection.Random -> RollButton(diceAngle, onRoll)
                FeaturedSection.Resume -> HeroPill(state.nowPlaying != null && state.isPlaying, OndaraTheme.motion.reduced) {
                    send(HomeEvent.HeroPlay)
                }
                is FeaturedSection.Recommendation -> OndaraButton(
                    "Abrir", { send(HomeEvent.Open(selected.item, selected.shelf)) },
                    style = ButtonStyle.TONAL, icon = OndaraIcons.ChevronRight,
                )
            }
        }
        if (showDice && selected != FeaturedSection.Random) {
            OndaraIconButton(OndaraIcons.Dice, "Elegir canción al azar", onRoll, tint = tint, container = container,
                containerSize = 38.dp, size = 19.dp)
        }
        if (onNext != null) {
            OndaraIconButton(
                if (paused) OndaraIcons.Play else OndaraIcons.Pause,
                if (paused) "Reanudar cambio de sección" else "Pausar cambio de sección",
                onPause, tint = tint, container = container, containerSize = 38.dp, size = 18.dp,
            )
            OndaraIconButton(OndaraIcons.Next, "Siguiente sección", onNext, tint = tint, container = container,
                containerSize = 38.dp, size = 18.dp)
        }
    }
}

@Composable
private fun RollButton(angle: () -> Float, onRoll: () -> Unit) {
    val colors = OndaraTheme.colors
    val shape = OndaraTheme.shapes.control
    Row(
        Modifier.heightIn(min = OndaraTheme.spacing.touch).clip(shape).background(colors.onBackground)
            .pressable(haptic = true, onClickLabel = "Girar el dado", onClick = onRoll).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OndaraIcons.Dice, null, Modifier.graphicsLayer { rotationZ = angle() }, tint = colors.background, size = 24.dp)
        Text("Girar", style = OndaraTheme.type.bodyStrong, color = colors.background)
    }
}
