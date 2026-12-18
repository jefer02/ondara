// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/HomeScreen.kt, ui/component/HeroCarousel.kt (HeroScrims, HeroText, HeroPill, heroLabelSwap,
// heroGlyphSwap, heroHeight), HomeCards.kt (HomeSectionTitle, HomeCoverCard, medidas del Figma) y ScrollAwayCover.kt.
package app.ondara.feature.home

import app.ondara.core.designsystem.icon.OndaraBrand
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.ondara.core.model.PerformanceTier
import app.ondara.core.designsystem.theme.HomeCarouselIntervalMs
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.component.staggeredEntry
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.OndaraMotion
import app.ondara.core.designsystem.theme.HeroPageTravel
import app.ondara.core.designsystem.theme.GlyphRestScale
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MixIds
import app.ondara.core.model.MoodCategory
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.Avatar
import app.ondara.core.ui.LocalProfileBadge
import app.ondara.core.ui.MusicCard
import app.ondara.core.ui.Nav
import app.ondara.core.ui.ShelfSkeleton
import app.ondara.core.ui.SoftBlurArtwork
import app.ondara.core.ui.SongMenuSheet
import app.ondara.core.ui.SwipeToQueue
import app.ondara.core.ui.rememberArtworkPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import app.ondara.core.ui.display

// Medidas del Figma de la referencia (HomeCards.kt, HeroCarousel.kt).
private val HomeInset = 32.dp
internal val HomeLogoStart = 24.dp
internal val HomeHeaderTop = 8.dp
internal val HomeLogoSize = 30.dp
private val HeroMaxWidth = 960.dp
private val CardSpacing = 15.dp
private val CardSize = 137.dp
private val CardCorner = 25.dp
private const val HeroHeightFraction = 0.56f
private const val LandscapeHeroHeightFraction = 0.86f
private const val HeroDim = 0.36f
private val Tracking = (-0.06).em

// ScrollAwayCover: al irse sube un 20 % extra, crece un 22 %, se oscurece y se funde.

private val LabelStyle = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 19.sp, letterSpacing = Tracking)
private val TitleStyle = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = Tracking)
private val CardTitleStyle = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 17.sp, letterSpacing = (-0.03).em)
private val CardSubtitleStyle = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = (-0.02).em)

/** Texto del héroe: «En reproducción» si suena, «Continuar» con la última escuchada; `null` sin nada que mostrar. */
internal fun heroLabel(state: HomeUiState): String? = when {
    state.nowPlaying != null && state.isPlaying -> "En reproducción"
    state.heroSong != null -> "Continuar"
    else -> null
}

/** «Título - Artista», como la referencia. */
internal fun heroTitle(song: Song): String = if (song.artistLine.isBlank()) song.title else "${song.title} - ${song.artistLine}"

/** 0 con el héroe en reposo, 1 cuando ya salió de pantalla. O(1). */
internal fun heroProgress(firstIndex: Int, firstOffset: Int, heroPx: Float): Float =
    if (firstIndex > 0 || heroPx <= 0f) 1f else (firstOffset / heroPx).coerceIn(0f, 1f)

private fun smoothstep(from: Float, to: Float, x: Float): Float {
    val t = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

val LocalHomeCovered = staticCompositionLocalOf { false }

/** Inicio de Ondara con carrusel, acceso al perfil y secciones del catálogo. */
@Composable
internal fun MochyHomeContent(
    state: HomeUiState, send: (HomeEvent) -> Unit, modifier: Modifier, listState: LazyListState,
    onIntroFinished: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val minimal = OndaraTheme.tier == PerformanceTier.MINIMAL
    val features = remember(state.shelves, state.catalogReleases, state.recent, state.personal.mixes, state.heroSong, minimal) {
        featuredSelections(state, minimal)
    }
    val window = LocalWindowInfo.current.containerSize
    val windowHeight = with(density) { window.height.toDp() }
    val fraction = if (window.width > window.height && windowHeight < 600.dp) LandscapeHeroHeightFraction else HeroHeightFraction
    val heroHeight = (windowHeight * fraction).coerceIn(216.dp, HeroMaxWidth)
    val visible by remember(listState) {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.any { it.key == "hero" } }
    }
    val carouselVisible = visible && !LocalHomeCovered.current
    val progress by remember(listState) {
        derivedStateOf { if (listState.firstVisibleItemIndex > 0) 1f else 0f }
    }
    var menu by remember { mutableStateOf<Song?>(null) }
    var expandedShelf by remember { mutableStateOf<HomeShelf?>(null) }
    LaunchedEffect(Unit) { send(HomeEvent.LoadLivePerformances) }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(bottom = LocalBottomInset.current + OndaraTheme.spacing.xxl),
        ) {
            item(key = "hero", contentType = "hero") {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    HomeCarousel(state, send, features, heroHeight, carouselVisible)
                }
            }
            mochySections(state, send, onSongMenu = { menu = it }, onExpand = { expandedShelf = it })
            if (state.catalogLoading && state.shelves.isEmpty() && state.catalogReleases.isEmpty()) {
                item(key = "loading", contentType = "skeleton") {
                    SectionTitle("Explorar música", null, null)
                    ShelfSkeleton()
                }
            }
            if (!state.catalogLoading && state.shelves.isEmpty() && state.catalogReleases.isEmpty()) {
                item(key = "catalog-empty", contentType = "error") { CatalogUnavailable(send) }
            }
            if (!state.connected && state.settings?.accountsBannerDismissed == false) {
                item(key = "accounts", contentType = "banner") { MochyAccountsNote(send) }
            }
        }
        TopBar(send, showLogo = onIntroFinished == null) { progress }
        if (onIntroFinished != null) {
            Box(Modifier.align(Alignment.TopCenter).widthIn(max = HeroMaxWidth).fillMaxSize()) {
                HomeLogoIntro(ink = heroInk(), onFinished = onIntroFinished)
            }
        }
    }
    expandedShelf?.let { shelf ->
        OndaraSheet({ expandedShelf = null }, title = shelf.title, scrollContent = false) {
            LazyColumn(Modifier.heightIn(max = windowHeight * 0.6f)) {
                items(shelf.items, key = { it.key }) { item ->
                    val (title, subtitle) = item.display()
                    SettingRow(title, subtitle = subtitle, onClick = {
                        expandedShelf = null
                        send(HomeEvent.Open(item, shelf))
                    })
                }
            }
        }
    }
    menu?.let { song ->
        SongMenuSheet(song, { menu = null }, { send(HomeEvent.Navigate(Nav.Artist(it))) }, { send(HomeEvent.Navigate(Nav.Album(it))) })
    }
}

/** Logo arriba a la izquierda y avatar a la derecha; al irse el héroe aparece «Inicio» sobre un velo del fondo. */
@Composable
private fun BoxScope.TopBar(send: (HomeEvent) -> Unit, showLogo: Boolean, progress: () -> Float) {
    val colors = OndaraTheme.colors
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        Modifier.align(Alignment.TopCenter).widthIn(max = HeroMaxWidth).fillMaxWidth()
            .drawWithCache {
                val veil = Brush.verticalGradient(0f to colors.background, 0.7f to colors.background.copy(alpha = 0.9f), 1f to Color.Transparent)
                onDrawBehind {
                    val p = smoothstep(0.38f, 0.78f, progress())
                    if (p > 0f) drawRect(veil, alpha = p)
                }
            }
            .padding(top = status + HomeHeaderTop, start = HomeLogoStart, end = 16.dp, bottom = 12.dp),
    ) {
        Icon(
            OndaraBrand.Mark, "Ondara", tint = heroInk(), size = HomeLogoSize,
            modifier = Modifier.align(Alignment.CenterStart).graphicsLayer {
                alpha = when {
                    !showLogo -> 0f
                    else -> 1f - smoothstep(0.36f, 0.7f, progress())
                }
            },
        )
        Text(
            "Inicio",
            Modifier.align(Alignment.CenterStart)
                .semantics { heading() }.graphicsLayer {
                val p = smoothstep(0.45f, 0.78f, progress())
                alpha = p
                translationY = (1f - p) * 12.dp.toPx()
            },
            style = OndaraTheme.type.display.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = Tracking),
            color = colors.onBackground,
        )
        val badge = LocalProfileBadge.current
        Box(
            Modifier.align(Alignment.CenterEnd).size(OndaraTheme.spacing.touch)
                .clip(CircleShape).pressable(onClickLabel = "Abrir perfil", onClick = { send(HomeEvent.Navigate(Nav.Profile)) })
                .semantics { contentDescription = "Abrir perfil" },
            contentAlignment = Alignment.Center,
        ) {
            Avatar(badge, background = colors.surface, inkColor = colors.onBackground)
        }
    }
}

internal fun carouselBlurFraction(offset: Float): Float = kotlin.math.abs(offset).coerceIn(0f, 1f)

internal fun carouselCanAdvance(
    count: Int, visible: Boolean, resumed: Boolean, touching: Boolean, scrolling: Boolean, rolling: Boolean,
): Boolean {
    val active = count > 1 && visible && resumed
    return active && !touching && !scrolling && !rolling
}

internal suspend fun awaitCarouselAdvance(page: Int, count: Int): Int {
    delay(HomeCarouselIntervalMs.toLong())
    return (page + 1) % count
}

/** Reinicia la espera al cambiar de página o al salir de una pausa. */
internal suspend fun observeCarouselCountdown(
    pages: Flow<Int?>,
    count: Int,
    onCounting: suspend CoroutineScope.(Boolean) -> Unit,
    onAdvance: (Int) -> Unit,
) {
    pages.collectLatest { page ->
        coroutineScope {
            onCounting(page != null)
            if (page != null) onAdvance(awaitCarouselAdvance(page, count))
        }
    }
}

@Composable
private fun HomeCarousel(
    state: HomeUiState, send: (HomeEvent) -> Unit, features: List<HomeFeature>, height: Dp, visible: Boolean,
) {
    val showReplay = state.personal.replayYear > 0 && state.personal.replay.isNotEmpty()
    val pages = remember(features, showReplay) {
        buildList<HomeHeroPage> {
            if (showReplay) add(HomeHeroPage.Replay)
            addAll(features.filter { it.resume })
            add(HomeHeroPage.Random)
            addAll(features.filterNot { it.resume })
        }
    }
    val count = pages.size
    // La última página repite la primera para conservar la transición al cerrar el ciclo.
    val pager = rememberPagerState { if (count > 1) count + 1 else 1 }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var touching by remember { mutableStateOf(false) }
    val rolling = state.randomRoll != null
    val tier = OndaraTheme.tier
    val motion = OndaraTheme.motion
    val reduced = motion.reduced
    val blur = tier == PerformanceTier.FULL && !OndaraTheme.blurDisabled && !reduced
    val settledPage = pager.settledPage
    val settled = settledPage % count
    LaunchedEffect(settledPage, count) {
        if (settledPage == count) pager.scrollToPage(0)
    }
    val canCount by rememberUpdatedState(!reduced && visible && !rolling)
    fun idlePage(): Int? {
        val page = pager.settledPage
        return page.takeIf {
            canCount && carouselCanAdvance(
                count, visible = true, resumed = lifecycle == Lifecycle.State.RESUMED,
                touching = touching, scrolling = pager.isScrollInProgress || page == count, rolling = false,
            )
        }
    }
    val move: suspend (Int) -> Unit = { next ->
        if (tier == PerformanceTier.MINIMAL || reduced) pager.scrollToPage(next)
        else pager.animateScrollToPage(if (next == 0) count else next, animationSpec = motion.heroSlide())
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(pager, count, tier, reduced) {
        observeCarouselCountdown(
            snapshotFlow { idlePage() },
            count,
            onCounting = {},
            onAdvance = { next ->
                // El gesto puede haber empezado entre el vencimiento y la emisión del nuevo estado.
                if (idlePage() == (next + count - 1) % count) {
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { move(next) }
                }
            },
        )
    }
    val crossfade = !reduced && tier != PerformanceTier.MINIMAL
    Box(Modifier.widthIn(max = HeroMaxWidth).fillMaxWidth().clipToBounds()) {
        if (crossfade) CarouselMosaics(pager, pages, tier, blur)
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = if (tier == PerformanceTier.FULL && count > 1) 1 else 0,
            userScrollEnabled = count > 1 && !rolling,
            key = { page -> if (page == count) "cierre" else pages[page].key },
            modifier = Modifier.semantics { contentDescription = "Carrusel de Inicio" }.pointerInput(Unit) {
                try {
                    awaitPointerEventScope {
                        while (true) touching = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                    }
                } finally {
                    touching = false
                }
            },
        ) { page ->
            val accessibility = if (page == settledPage) Modifier else Modifier.clearAndSetSemantics {}
            Box(
                Modifier.fillMaxWidth().height(height).clipToBounds().then(accessibility)
                    .carouselPageEffect(pager, page, tier, reduced),
            ) {
                val onNext: (() -> Unit)? = if (count > 1 && !rolling) {
                    { scope.launch { move((settled + 1) % count) } }
                } else null
                val drift = if (tier == PerformanceTier.FULL && !reduced) {
                    { (pager.currentPage - page + pager.currentPageOffsetFraction).coerceIn(-1f, 1f) }
                } else null
                when (val slide = pages[page % count]) {
                    HomeHeroPage.Random -> RandomPlayHero(state, send, height, onNext, drift)
                    HomeHeroPage.Replay -> ReplayHero(state, send, height, onNext, drift, blur)
                    is HomeFeature -> Hero(state, send, slide, onNext, height, drift, blur, crossfade)
                }
            }
        }
    }
}

/** Presenta la lista anual que Ondara ya calcula. O(n) hasta encontrar cuatro portadas distintas. */
@Composable
private fun ReplayHero(
    state: HomeUiState, send: (HomeEvent) -> Unit, height: Dp, onNext: (() -> Unit)?,
    drift: (() -> Float)?, blur: Boolean,
) {
    val covers = remember(state.personal.replay) {
        replayCovers(state.personal.replay)
    }
    val year = state.personal.replayYear
    val cover = covers.firstOrNull()
    val base = OndaraTheme.colors.background
    val ink = heroInk()
    val tint = rememberArtworkPalette(cover)?.dominant ?: OndaraTheme.colors.accent
    val tier = OndaraTheme.tier
    BoxWithConstraints(Modifier.fillMaxWidth().height(height)) {
        val width = maxWidth
        val numeralSize = with(LocalDensity.current) { (width * .78f).coerceAtMost(height * .70f).toSp() }
        Box(Modifier.matchParentSize().background(Brush.linearGradient(listOf(
            lerp(base, tint, .45f), lerp(base, tint, .24f), base,
        ))))
        if (cover != null && (tier == PerformanceTier.LIGHT || blur)) {
            SoftBlurArtwork(cover, Modifier.matchParentSize().graphicsLayer {
                alpha = if (tier == PerformanceTier.LIGHT) .20f else .14f + kotlin.math.abs(drift?.invoke() ?: 0f) * .4f
            })
        }
        BasicText(
            text = (year % 100).toString().padStart(2, '0'),
            modifier = Modifier.offset(x = -width * .07f, y = height * .11f).clearAndSetSemantics {},
            style = OndaraTheme.type.display.copy(
                color = ink.copy(alpha = .42f), fontSize = numeralSize, lineHeight = numeralSize,
                fontWeight = FontWeight.Bold, letterSpacing = Tracking,
            ),
            maxLines = 1,
        )
        covers.forEachIndexed { index, url ->
            val size = minOf(width * (.42f + index * .065f), height * .64f)
            Artwork(url, Modifier.offset(x = width * (.88f - index * .16f - (4 - covers.size) * .10f), y = height * (.23f + index * .116f))
                .requiredSize(size).graphicsLayer {
                    translationX = (drift?.invoke() ?: 0f) * HeroPageTravel.toPx() * (index + 1) / 4f
                },
                RoundedCornerShape(size * .12f), sizePx = 480,
            )
        }
        HeroScrims(base)
        Column(Modifier.align(Alignment.BottomStart).padding(start = HomeInset, end = HomeInset, bottom = heroTextBottom(height))) {
            Text("Tu Replay $year", Modifier.semantics { heading() }, style = TitleStyle, color = ink, maxLines = 2)
            Spacer(Modifier.height(11.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                HeroAction("Ver", { send(HomeEvent.Navigate(Nav.Playlist(MixIds.REPLAY))) }) {
                    Text("Ver", style = LabelStyle, color = PillContent)
                    Spacer(Modifier.width(6.dp))
                    Icon(OndaraIcons.ChevronRight, null, tint = PillContent, size = 17.dp)
                }
                HeroAction("Compartir", { send(HomeEvent.ShareReplay) }) {
                    Text("Compartir", style = LabelStyle, color = PillContent)
                }
            }
        }
        HeroNext(height, onNext)
    }
}

private fun Modifier.carouselPageEffect(
    pager: PagerState, page: Int, tier: PerformanceTier, reduced: Boolean, mosaic: Boolean = false,
): Modifier {
    if (reduced) return this
    return graphicsLayer {
        val offset = pager.currentPage - page + pager.currentPageOffsetFraction
        val distance = carouselBlurFraction(offset)
        alpha = if (mosaic) 1f - distance else 1f - distance * .6f
        if (tier == PerformanceTier.FULL) {
            scaleX = 1f - distance * .06f
            scaleY = scaleX
            translationX = offset.coerceIn(-1f, 1f) * HeroPageTravel.toPx()
        }
    }
}

/**
 * Fondos superpuestos detrás del pager. El fundido sigue al gesto en la fase de dibujo, incluso al
 * retroceder. En FULL se precarga un vecino a cada lado, en LIGHT solo se componen los visibles.
 */
@Composable
private fun BoxScope.CarouselMosaics(pager: PagerState, pages: List<HomeHeroPage>, tier: PerformanceTier, blur: Boolean) {
    val range by remember(pager, tier) {
        derivedStateOf {
            val page = pager.currentPage
            when {
                tier == PerformanceTier.FULL -> (page - 1)..(page + 1)
                pager.currentPageOffsetFraction < 0f -> (page - 1)..page
                pager.currentPageOffsetFraction > 0f -> page..(page + 1)
                else -> page..page
            }
        }
    }
    for (page in range) {
        val slide = pages.getOrNull(page) as? HomeFeature ?: continue
        if (slide.resume) continue
        key(slide.key) {
            val drift = if (tier == PerformanceTier.FULL) {
                { (pager.currentPage - page + pager.currentPageOffsetFraction).coerceIn(-1f, 1f) }
            } else null
            Box(Modifier.matchParentSize().carouselPageEffect(pager, page, tier, reduced = false, mosaic = true)) {
                HeroBackdrop(slide, drift, blur)
            }
        }
    }
}

@Composable
private fun BoxScope.HeroBackdrop(featured: HomeFeature, drift: (() -> Float)?, blur: Boolean) {
    val background = OndaraTheme.colors.background
    val tint = rememberArtworkPalette(featured.cover)?.dominant ?: background
    val desaturated = remember { ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(.58f) }) }
    val tier = OndaraTheme.tier
    Box(Modifier.matchParentSize().background(lerp(background, tint, .42f)).graphicsLayer {
        translationX = (drift?.invoke() ?: 0f) * HeroPageTravel.toPx()
    }) {
        if (featured.resume) {
            Artwork(featured.cover, Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp), sizePx = 1080,
                colorFilter = desaturated)
        }
        if (tier == PerformanceTier.LIGHT || blur) {
            SoftBlurArtwork(featured.cover, Modifier.matchParentSize().graphicsLayer {
                alpha = if (tier == PerformanceTier.LIGHT) .22f else kotlin.math.abs(drift?.invoke() ?: 0f)
            }, colorFilter = desaturated)
        }
        if (!featured.resume) HeroMosaic(featured.covers, tier)
    }
    HeroScrims(background)
}

@Composable
private fun Hero(
    state: HomeUiState, send: (HomeEvent) -> Unit, featured: HomeFeature,
    onNext: (() -> Unit)?, height: Dp, drift: (() -> Float)?, blur: Boolean, crossfade: Boolean,
) {
    val (title, description) = featured.item.display()
    Box(Modifier.fillMaxWidth().height(height)) {
        if (featured.resume || !crossfade) HeroBackdrop(featured, drift, blur)
        if (!featured.resume) {
            Row(Modifier.align(Alignment.BottomEnd).offset(x = 12.dp).padding(bottom = heroTextBottom(height) + 35.dp)) {
                repeat(2) {
                    Icon(OndaraIcons.ChevronRight, null, tint = heroInk().copy(alpha = .28f), size = 42.dp)
                }
            }
        }
        Column(Modifier.align(Alignment.BottomStart).padding(start = HomeInset, end = HomeInset, bottom = heroTextBottom(height))) {
            val ink = heroInk()
            val label = if (featured.resume) heroLabel(state) else description.ifBlank { featured.shelf.title }
            label?.let { Text(it, style = LabelStyle, color = ink.copy(alpha = 0.75f), maxLines = 1) }
            val resumeTitle = if (featured.resume) (featured.item as MusicItem.SongItem).song.let(::heroTitle) else title
            val style = if (featured.resume || height < 300.dp) TitleStyle else TitleStyle.copy(fontSize = 36.sp, lineHeight = 36.sp)
            Text(resumeTitle, Modifier.semantics { heading() }, style = style, color = ink, maxLines = 2)
            Spacer(Modifier.height(11.dp))
            if (featured.resume) {
                HeroPill(state.nowPlaying != null && state.isPlaying) { send(HomeEvent.HeroPlay) }
            } else {
                HeroAction("Abrir", { send(HomeEvent.Open(featured.item, featured.shelf)) }) {
                    Text("Abrir", style = LabelStyle, color = PillContent)
                    Spacer(Modifier.width(6.dp))
                    Icon(OndaraIcons.ChevronRight, null, tint = PillContent, size = 17.dp)
                }
            }
        }
        HeroNext(height, onNext)
    }
}

internal fun heroTextBottom(height: Dp): Dp = (height * .115f).coerceIn(16.dp, 64.dp)

@Composable
internal fun BoxScope.HeroNext(height: Dp, onNext: (() -> Unit)?) {
    if (onNext == null) return
    OndaraIconButton(OndaraIcons.ChevronRight, "Siguiente destacado", onNext,
        Modifier.align(Alignment.BottomEnd).padding(end = 8.dp, bottom = heroTextBottom(height)),
        tint = heroInk().copy(alpha = .65f), size = 18.dp)
}

// Primero el centro y sus vecinos visibles. Las esquinas recortadas se llenan al final.
private val MosaicSlots = listOf(0 to 0, -1 to 0, 1 to 0, 0 to 1, 0 to -1, -1 to 1, -1 to -1, 1 to 1)
private val WideMosaicSlots = listOf(0 to 0, -1 to 0, 1 to 0, -2 to 0, 0 to 1, 1 to 1, -1 to -1, 2 to 0)

/** Cuadrícula inclinada. O(c), con una tarjeta por imagen y la portada principal siempre centrada. */
@Composable
private fun HeroMosaic(covers: List<String>, tier: PerformanceTier) {
    if (covers.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val tile = (maxWidth * .44f).coerceAtMost(maxHeight * .53f)
        val step = tile + tile * (.05f / .44f)
        val wide = maxWidth > maxHeight * 1.6f
        val slots = if (wide) WideMosaicSlots else MosaicSlots
        val shape = RoundedCornerShape(tile * .14f)
        Box(
            Modifier.requiredSize(tile + step * (if (wide) 4 else 2), tile + step * 2)
                .offset(x = maxWidth * .06f, y = maxHeight * -.14f)
                .graphicsLayer { rotationZ = -17f },
            contentAlignment = Alignment.Center,
        ) {
            repeat(covers.size) { index ->
                val (column, row) = slots[index]
                Artwork(covers[index], Modifier.offset(x = step * column, y = step * row).size(tile), shape,
                    sizePx = if (tier == PerformanceTier.FULL) 360 else 220)
            }
        }
    }
}

@Composable
private fun CatalogUnavailable(send: (HomeEvent) -> Unit) {
    Column(
        Modifier.padding(horizontal = HomeInset, vertical = OndaraTheme.spacing.lg),
        verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
    ) {
        Text("El catálogo no está disponible", style = OndaraTheme.type.headline)
        OndaraButton("Buscar música", { send(HomeEvent.Navigate(Nav.Search)) }, icon = OndaraIcons.Search)
        OndaraButton("Reintentar", { send(HomeEvent.Refresh) }, style = ButtonStyle.TONAL)
        OndaraButton("Ir a descargas", { send(HomeEvent.Navigate(Nav.Downloads)) }, style = ButtonStyle.GHOST, icon = OndaraIcons.Download)
    }
}

/**
 * Velo de la referencia en una sola pasada: la portada al 64 % sobre el fondo, más los degradados de arriba (logo) y
 * de abajo (texto y paso a las secciones). En la referencia es negro; aquí es el fondo del tema, para que el paso a
 * las secciones no deje una franja en el modo claro.
 */
@Composable
private fun BoxScope.HeroScrims(base: Color) {
    Box(
        Modifier.matchParentSize().drawWithCache {
            fun shade(gradient: Float) = base.copy(alpha = 1f - (1f - HeroDim) * (1f - gradient))
            val topEnd = 0.463f
            val bottomStart = 0.533f
            val bottomEnd = 0.989f
            val scrim = Brush.verticalGradient(
                0f to shade(0.86f), 0.475f * topEnd to shade(0.59f), topEnd to shade(0f), bottomStart to shade(0f),
                bottomStart + 0.457f * (bottomEnd - bottomStart) to shade(0.59f), bottomEnd to shade(1f), 1f to shade(1f),
                startY = 0f, endY = size.height,
            )
            onDrawBehind { drawRect(scrim) }
        },
    )
}

@Composable
private fun HeroPill(playing: Boolean, onClick: () -> Unit) {
    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    HeroAction(if (playing) "Pausar" else "Reproducir", onClick) {
        AnimatedContent(playing, transitionSpec = { glyphSwap(motion, lite) }, label = "heroPill") { pause ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (pause) OndaraIcons.Pause else OndaraIcons.Play, null, tint = PillContent, size = 15.dp)
                Spacer(Modifier.width(9.dp))
                Text(if (pause) "Pausa" else "Reproducir", style = LabelStyle, color = PillContent)
            }
        }
    }
}

internal val PillContent = Color(0xFF2F2F2F)

@Composable
internal fun HeroAction(label: String, onClick: () -> Unit, enabled: Boolean = true, content: @Composable () -> Unit) {
    val fill = Color.White.copy(alpha = if (OndaraTheme.colors.isDark) .64f else .85f)
    Box(
        Modifier.heightIn(min = OndaraTheme.spacing.touch).clip(CircleShape)
            .pressable(enabled = enabled, haptic = true, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(34.dp).background(fill.copy(alpha = if (enabled) fill.alpha else .48f), CircleShape)
                .padding(horizontal = 17.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { content() }
    }
}

/**
 * Texto sobre el héroe: blanco como la referencia en oscuro; en el modo claro el velo es claro y el texto pasa al color
 * del tema para mantener el contraste.
 */
@Composable
internal fun heroInk(): Color = if (OndaraTheme.colors.isDark) Color.White else OndaraTheme.colors.onBackground

private fun <S> AnimatedContentTransitionScope<S>.glyphSwap(motion: OndaraMotion, lite: Boolean): ContentTransform =
    if (motion.reduced || lite) fadeIn(motion.glyphFadeIn()) togetherWith fadeOut(motion.glyphFadeOut())
    else (scaleIn(motion.glyphScaleIn(), initialScale = GlyphRestScale) + fadeIn(motion.glyphFadeIn()))
        .togetherWith(scaleOut(motion.glyphScaleOut(), targetScale = GlyphRestScale) + fadeOut(motion.glyphFadeOut()))
        .using(SizeTransform(clip = false) { _, _ -> motion.glyphSize() })

/**
 * Secciones en el orden de la referencia. Las de Novedades y Radio llevan chevron hacia su pantalla completa, que ya no
 * es pestaña en este tema. O(s) elementos de lista.
 */
private fun LazyListScope.mochySections(
    state: HomeUiState,
    send: (HomeEvent) -> Unit,
    onSongMenu: (Song) -> Unit,
    onExpand: (HomeShelf) -> Unit,
) {
    val recent = state.recent.filterNot { it is MusicItem.ArtistItem }
    section("recent", "Escuchado recientemente", recent, send, onExpand = onExpand, top = 11.dp)
    songSection("ranked", "Más escuchadas", state.mostPlayed, send, onSongMenu, ranked = true, onExpand = onExpand)
    val artist = state.history.firstOrNull()?.artists?.firstOrNull()?.name
    if (artist != null) {
        section("related", artist, state.related.map(MusicItem::SongItem), send, label = "Más como", onExpand = onExpand)
    }
    // v9: recomendaciones del perfil musical (historial + biblioteca + cuentas) y canciones que llevan semanas sin sonar.
    section("for-you", "Canciones que podrían gustarte", state.personal.forYou.map { MusicItem.SongItem(it.song) }, send, onExpand = onExpand)
    section("forgotten", "Joyas olvidadas", state.personal.forgotten.map(MusicItem::SongItem), send, onExpand = onExpand)

    val community = state.shelves.filter {
        it.title.contains("comunidad", ignoreCase = true) || it.title.contains("community", ignoreCase = true)
    }
    section("community", "De la comunidad", community.flatMap { it.items }.filterIsInstance<MusicItem.PlaylistItem>(),
        send, wide = true, onExpand = onExpand)
    songSection("history", "Historial", state.history, send, onSongMenu,
        more = { send(HomeEvent.Navigate(Nav.LibraryCategory("history"))) })
    section("live", "Conciertos en vivo", state.livePerformances.map(MusicItem::SongItem),
        send, wide = true, onExpand = onExpand)

    val catalog = state.shelves - community.toSet()
    catalog.firstOrNull()?.let { shelf ->
        section("discover", shelf.title, shelf.items, send, label = "Prueba algo nuevo", onExpand = onExpand)
    }
    val picks = state.personal.topPicks.map { it.item }
    val mixes = state.personal.mixes.map(MusicItem::PlaylistItem)
    section("mixes", "Hecho para ti", picks + mixes, send, onExpand = onExpand)
    section("news", "Novedades", state.personal.releases.ifEmpty { state.catalogReleases }, send, more = Nav.News)
    section("stations", "Estaciones para ti", state.personal.stations.map { MusicItem.ArtistItem(it) }, send, label = "Radio",
        more = Nav.Radio, stations = true)
    if (state.connected) section("playlists", "Tus listas", state.playlists.map { MusicItem.PlaylistItem(it) }, send)
    catalog.drop(1).forEachIndexed { i, shelf -> section("shelf-$i", shelf.title, shelf.items, send, onExpand = onExpand) }
    if (state.moods.isNotEmpty()) item(key = "moods", contentType = "moods") { MoodsRow(state.moods, state.moodArtwork, send) }
}

private fun LazyListScope.songSection(
    key: String,
    title: String,
    songs: List<Song>,
    send: (HomeEvent) -> Unit,
    onSongMenu: (Song) -> Unit,
    ranked: Boolean = false,
    more: (() -> Unit)? = null,
    onExpand: ((HomeShelf) -> Unit)? = null,
) {
    if (songs.isEmpty()) return
    item(key = key, contentType = "song-section") {
        val entries = remember(songs) { songs.distinctBy(Song::id).map(MusicItem::SongItem) }
        val shelf = remember(title, entries) { HomeShelf(title, items = entries) }
        Column(Modifier.padding(top = 20.dp, bottom = 10.dp)) {
            SectionTitle(title, null, more ?: onExpand?.let { { it(shelf) } })
            entries.forEachIndexed { index, item ->
                key(item.key) {
                    Box(Modifier.staggeredEntry(index, enabled = index < 6)) {
                        CompactSong(item.song, if (ranked) index + 1 else null,
                            { send(HomeEvent.Open(item, shelf)) }, { onSongMenu(item.song) })
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSong(song: Song, rank: Int?, onPlay: () -> Unit, onMenu: () -> Unit) {
    val colors = OndaraTheme.colors
    SwipeToQueue(song, Modifier.padding(start = HomeInset, end = HomeInset - 5.dp, bottom = 4.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier.weight(1f).pressable(onLongClick = onMenu, onClick = onPlay).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (rank != null) Text(rank.toString(), Modifier.width(34.dp), style = TitleStyle)
                Artwork(song.thumbnailUrl, Modifier.size(52.dp), shape = RoundedCornerShape(16.dp), sizePx = 160)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = CardTitleStyle, maxLines = 1)
                    Text(song.artistLine, style = CardSubtitleStyle, color = colors.onMuted, maxLines = 1)
                }
            }
            OndaraIconButton(OndaraIcons.More, "Opciones de ${song.title}", onMenu, size = 18.dp,
                container = colors.surface, containerSize = 30.dp)
        }
    }
}

private fun LazyListScope.section(
    key: String, title: String, data: List<MusicItem>, send: (HomeEvent) -> Unit,
    label: String? = null, more: Nav? = null, stations: Boolean = false, wide: Boolean = false,
    onExpand: ((HomeShelf) -> Unit)? = null, top: Dp = 18.dp,
) {
    if (data.isEmpty()) return
    item(key = key, contentType = "section") {
        val shelf = remember(title, data) { HomeShelf(title, items = data.distinctBy(MusicItem::key)) }
        Column(Modifier.padding(top = top, bottom = 10.dp)) {
            val onMore = more?.let { { send(HomeEvent.Navigate(it)) } } ?: onExpand?.let { { it(shelf) } }
            SectionTitle(title, label, onMore)
            LazyRow(contentPadding = PaddingValues(horizontal = HomeInset), horizontalArrangement = Arrangement.spacedBy(CardSpacing)) {
                itemsIndexed(shelf.items, key = { _, item -> item.key }, contentType = { _, item -> item::class }) { index, item ->
                    Box(Modifier.staggeredEntry(index, enabled = true)) {
                        CoverCard(item, wide = wide) {
                            if (stations && item is MusicItem.ArtistItem) send(HomeEvent.Navigate(Nav.Playlist(MixIds.STATION_PREFIX + item.artist.id)))
                            else send(HomeEvent.Open(item, shelf))
                        }
                    }
                }
            }
        }
    }
}

/** «Escuchado recientemente >»: etiqueta pequeña opcional, título 16 sp al 69 % y chevron de 18 dp si lleva a más. */
@Composable
private fun SectionTitle(title: String, label: String?, onClick: (() -> Unit)?) {
    val ink = OndaraTheme.colors.onBackground
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 6.dp)
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = HomeInset - 12.dp, vertical = 4.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f, fill = false)) {
            if (label != null) Text(label, style = CardSubtitleStyle, color = ink.copy(alpha = 0.45f), maxLines = 1)
            Text(title, style = LabelStyle, color = ink.copy(alpha = 0.69f), maxLines = 1)
        }
        if (onClick != null) {
            Spacer(Modifier.width(6.dp))
            Icon(OndaraIcons.ChevronRight, null, tint = ink.copy(alpha = 0.55f), size = 18.dp)
        }
    }
}

/** Carátula de 137 dp con esquinas de 25 dp (círculo para artistas) y dos líneas debajo. Los mixes usan su portada. */
@Composable
private fun CoverCard(item: MusicItem, wide: Boolean, onClick: () -> Unit) {
    if (wide) {
        WideCoverCard(item, onClick)
        return
    }
    if (item is MusicItem.PlaylistItem && MixIds.isVirtual(item.playlist.id)) {
        MusicCard(item, onClick, size = CardSize)
        return
    }
    val ink = OndaraTheme.colors.onBackground
    val (title, subtitle, image) = item.display()
    val artist = item is MusicItem.ArtistItem
    Column(Modifier.width(CardSize).pressable(onClick = onClick)) {
        Artwork(image, Modifier.size(CardSize), shape = if (artist) CircleShape else RoundedCornerShape(CardCorner), sizePx = 384)
        Spacer(Modifier.height(8.dp))
        Text(title, Modifier.fillMaxWidth(), style = CardTitleStyle, color = ink.copy(alpha = 0.92f), maxLines = 1,
            textAlign = if (artist) TextAlign.Center else TextAlign.Start)
        if (!subtitle.isNullOrEmpty() && !artist) Text(subtitle, style = CardSubtitleStyle, color = ink.copy(alpha = 0.5f), maxLines = 1)
    }
}

@Composable
private fun WideCoverCard(item: MusicItem, onClick: () -> Unit) {
    val (title, subtitle, image) = item.display()
    val colors = OndaraTheme.colors
    Box(
        Modifier.width(264.dp).aspectRatio(1.23f).clip(RoundedCornerShape(CardCorner))
            .background(colors.surface).pressable(onClick = onClick),
    ) {
        Artwork(image, Modifier.matchParentSize(), sizePx = 576)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0.3f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.92f),
        )))
        Column(Modifier.align(Alignment.BottomStart).padding(18.dp)) {
            Text(title, style = TitleStyle, color = Color.White, maxLines = 2)
            if (subtitle.isNotBlank()) Text(subtitle, style = CardSubtitleStyle, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
        }
    }
}

@Composable
private fun MoodsRow(moods: List<MoodCategory>, artwork: Map<MoodCategory, String?>, send: (HomeEvent) -> Unit) {
    Column(Modifier.padding(top = 18.dp, bottom = 10.dp)) {
        SectionTitle("Estados de ánimo", null, null)
        LazyRow(contentPadding = PaddingValues(horizontal = HomeInset), horizontalArrangement = Arrangement.spacedBy(CardSpacing)) {
            items(moods, key = { it.browseId + it.params }, contentType = { "mood" }) { mood ->
                LaunchedEffect(mood) { send(HomeEvent.LoadMood(mood)) }
                Box(
                    Modifier.size(CardSize).clip(RoundedCornerShape(CardCorner)).background(OndaraTheme.colors.surfaceHigh)
                        .pressable { send(HomeEvent.Navigate(Nav.Mood(mood.title, mood.browseId, mood.params))) },
                ) {
                    Artwork(artwork[mood], Modifier.fillMaxSize(), shape = RoundedCornerShape(CardCorner), sizePx = 384)
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.7f))))
                    Text(mood.title, Modifier.align(Alignment.BottomStart).padding(12.dp), style = CardTitleStyle.copy(fontSize = 16.sp),
                        color = Color.White, maxLines = 2)
                }
            }
        }
    }
}

/** Aviso discreto para conectar cuentas, en el lenguaje de las secciones. */
@Composable
private fun MochyAccountsNote(send: (HomeEvent) -> Unit) {
    val ink = OndaraTheme.colors.onBackground
    Row(
        Modifier.padding(horizontal = HomeInset - 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(OndaraTheme.colors.surface).pressable { send(HomeEvent.Navigate(Nav.Account)) }.padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Conecta tus cuentas", style = CardTitleStyle, color = ink.copy(alpha = 0.92f))
            Text("Trae tus playlists de YouTube y Spotify.", style = CardSubtitleStyle, color = ink.copy(alpha = 0.5f), maxLines = 2)
        }
        OndaraIconButton(OndaraIcons.Close, "Descartar invitación", { send(HomeEvent.DismissBanner) },
            tint = ink.copy(alpha = 0.55f), size = 18.dp)
    }
}
