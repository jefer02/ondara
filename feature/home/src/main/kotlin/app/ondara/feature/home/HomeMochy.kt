// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/HomeScreen.kt, ui/component/HeroCarousel.kt (HeroScrims, HeroText, HeroPill, heroLabelSwap,
// heroGlyphSwap, heroHeight), HomeCards.kt (HomeSectionTitle, HomeCoverCard, medidas del Figma) y ScrollAwayCover.kt.
package app.ondara.feature.home

import android.os.Build
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.graphics.BlurEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import app.ondara.core.model.PerformanceTier
import app.ondara.core.designsystem.theme.HomeCarouselIntervalMs
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Size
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
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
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
import app.ondara.core.ui.SongMenuSheet
import app.ondara.core.ui.SwipeToQueue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import app.ondara.core.ui.display

// Medidas del Figma de la referencia (HomeCards.kt, HeroCarousel.kt).
private val HomeInset = 32.dp
internal val HomeLogoStart = 24.dp
internal val HomeHeaderTop = 8.dp
internal val HomeLogoSize = 30.dp
private val CardSpacing = 15.dp
private val CardSize = 137.dp
private val CardCorner = 25.dp
private const val HeroHeightFraction = 0.6f
private const val HeroDim = 0.36f
private val Tracking = (-0.06).em

// ScrollAwayCover: al irse sube un 20 % extra, crece un 22 %, se oscurece y se funde.

private val LabelStyle = TextStyle(fontWeight = FontWeight.Bold, fontSize = 16.sp, lineHeight = 19.sp, letterSpacing = Tracking)
private val TitleStyle = TextStyle(fontWeight = FontWeight.Bold, fontSize = 24.sp, lineHeight = 28.sp, letterSpacing = Tracking)
private val CardTitleStyle = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 14.sp, lineHeight = 17.sp, letterSpacing = (-0.03).em)
private val CardSubtitleStyle = TextStyle(fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 15.sp, letterSpacing = (-0.02).em)

/** Texto del héroe: «En reproducción» si suena, «Continuar» con la última escuchada; `null` sin nada que mostrar. */
internal fun heroLabel(state: HomeUiState): String? = when {
    state.nowPlaying != null -> "En reproducción"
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

private data class HomeFeature(val item: MusicItem, val shelf: HomeShelf, val resume: Boolean = false) {
    val cover: String? get() = item.display().third?.takeIf(String::isNotBlank)
        ?: (item as? MusicItem.PlaylistItem)?.playlist?.artworkUrls?.firstOrNull()
}

private fun featuredSelections(state: HomeUiState): List<HomeFeature> {
    val shelves = state.shelves + listOf(
        HomeShelf("Novedades", items = state.catalogReleases),
        HomeShelf("Escuchado recientemente", items = state.recent),
        HomeShelf("Hecho para ti", items = state.personal.mixes.map(MusicItem::PlaylistItem)),
    )
    val candidates = shelves.flatMap { shelf -> shelf.items.map { HomeFeature(it, shelf) } }
        .filter { it.item !is MusicItem.ArtistItem && !it.cover.isNullOrBlank() }
        .distinctBy { it.item.key }
    val current = state.heroSong?.takeIf { !it.thumbnailUrl.isNullOrBlank() }?.let { song ->
        val item = MusicItem.SongItem(song)
        HomeFeature(item, HomeShelf("Escuchado recientemente", items = listOf(item)), resume = true)
    }
    val varied = candidates.distinctBy { it.item::class }
    return (listOfNotNull(current) + varied + candidates).distinctBy { it.item.key }.take(12)
}

val LocalHomeCovered = staticCompositionLocalOf { false }

/** Inicio de Ondara con carrusel, acceso al perfil y secciones del catálogo. */
@Composable
internal fun MochyHomeContent(
    state: HomeUiState, send: (HomeEvent) -> Unit, modifier: Modifier, listState: LazyListState,
    onIntroFinished: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val features = remember(state.shelves, state.catalogReleases, state.recent, state.personal.mixes, state.heroSong) {
        featuredSelections(state)
    }
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val heroHeight = (windowHeight * HeroHeightFraction).coerceIn(240.dp, 490.dp)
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
            HomeLogoIntro(ink = heroInk(), onFinished = onIntroFinished)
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
        Modifier.align(Alignment.TopCenter).fillMaxWidth()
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
            OndaraIcons.Wave, null, tint = heroInk(), size = HomeLogoSize,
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

@Composable
private fun HomeCarousel(
    state: HomeUiState, send: (HomeEvent) -> Unit, features: List<HomeFeature>, height: Dp, visible: Boolean,
) {
    val count = features.size + 1
    // La última página repite la primera para conservar la transición al cerrar el ciclo.
    val pager = rememberPagerState { if (count > 1) count + 1 else 1 }
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    var touching by remember { mutableStateOf(false) }
    val rolling = state.randomRoll != null
    val tier = OndaraTheme.tier
    val reduced = OndaraTheme.motion.reduced
    val blur = tier == PerformanceTier.FULL && OndaraTheme.blurEffects && !reduced && Build.VERSION.SDK_INT >= 31
    val progress = remember { Animatable(0f) }
    val settledPage = pager.settledPage
    val settled = settledPage % count
    LaunchedEffect(settledPage, count) {
        if (settledPage == count) pager.scrollToPage(0)
    }
    val advance = carouselCanAdvance(count, visible, lifecycle == Lifecycle.State.RESUMED, touching, pager.isScrollInProgress || settledPage == count, rolling)
    val move: suspend (Int) -> Unit = { next ->
        if (tier == PerformanceTier.MINIMAL || reduced) pager.scrollToPage(next)
        else pager.animateScrollToPage(if (next == 0) count else next)
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(advance, settled, count, tier, reduced) {
        progress.snapTo(0f)
        if (advance) {
            launch {
                progress.animateTo(1f, tween(HomeCarouselIntervalMs, easing = androidx.compose.animation.core.LinearEasing))
            }
            val next = awaitCarouselAdvance(settled, count)
            scope.launch { move(next) }
        }
    }
    val ink = OndaraTheme.colors.onBackground
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(Modifier.widthIn(max = 800.dp).fillMaxWidth().padding(top = status + HomeHeaderTop + 60.dp)) {
        HorizontalPager(
            state = pager,
            beyondViewportPageCount = if (count > 1) 1 else 0,
            userScrollEnabled = count > 1 && !rolling,
            modifier = Modifier.clip(OndaraTheme.shapes.large)
                .semantics { contentDescription = "Carrusel de Inicio" }.pointerInput(Unit) {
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
                    .carouselPageEffect(pager, page, tier, reduced, blur),
            ) {
                val onNext: (() -> Unit)? = if (count > 1 && !rolling) {
                    { scope.launch { move((settled + 1) % count) } }
                } else null
                if (page % count == 0) RandomPlayHero(state, send, height, onNext)
                else features.getOrNull(page - 1)?.let { Hero(state, send, it, onNext, height) }
            }
        }
        if (count > 1) {
            Row(Modifier.fillMaxWidth().padding(horizontal = HomeInset, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(count) { page ->
                    Box(Modifier.weight(1f).height(3.dp).drawWithContent {
                        drawRect(ink.copy(alpha = .2f))
                        if (page == settled) drawRect(ink, size = Size(size.width * progress.value, size.height))
                    })
                }
            }
        }
    }
}

private fun Modifier.carouselPageEffect(
    pager: PagerState, page: Int, tier: PerformanceTier, reduced: Boolean, blur: Boolean,
): Modifier {
    if (tier == PerformanceTier.MINIMAL) return this
    return graphicsLayer {
        val offset = pager.currentPage - page + pager.currentPageOffsetFraction
        val distance = carouselBlurFraction(offset)
        alpha = 1f - distance * .6f
        scaleX = if (reduced) 1f else 1f - distance * .06f
        scaleY = scaleX
        translationX = if (reduced) 0f else offset.coerceIn(-1f, 1f) * 12.dp.toPx()
        val radius = distance * 16.dp.toPx()
        renderEffect = if (blur && radius > .5f) BlurEffect(radius, radius) else null
    }
}

@Composable
private fun Hero(
    state: HomeUiState, send: (HomeEvent) -> Unit, featured: HomeFeature, onNext: (() -> Unit)?, height: Dp,
) {
    val reduced = OndaraTheme.motion.reduced
    val background = OndaraTheme.colors.background
    val (title, description) = featured.item.display()
    Box(Modifier.fillMaxWidth().height(height)) {
        Artwork(featured.cover, Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp), sizePx = 1080)
        HeroScrims(background)
        Column(Modifier.align(Alignment.BottomStart).padding(start = HomeInset, end = HomeInset, bottom = 64.dp)) {
            val ink = heroInk()
            val label = if (featured.resume) heroLabel(state) else description.ifBlank { featured.shelf.title }
            label?.let { Text(it, style = LabelStyle, color = ink.copy(alpha = 0.8f), maxLines = 1) }
            val resumeTitle = if (featured.resume) (featured.item as MusicItem.SongItem).song.let(::heroTitle) else title
            Text(resumeTitle, style = TitleStyle, color = ink, maxLines = 2)
            Spacer(Modifier.height(11.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (featured.resume) {
                    HeroPill(state.nowPlaying != null && state.isPlaying, reduced) { send(HomeEvent.HeroPlay) }
                } else {
                    OndaraButton("Abrir", { send(HomeEvent.Open(featured.item, featured.shelf)) },
                        style = ButtonStyle.TONAL, icon = OndaraIcons.ChevronRight)
                }
                if (onNext != null) {
                    OndaraIconButton(OndaraIcons.Next, "Siguiente destacado", onNext, tint = ink,
                        container = OndaraTheme.colors.surface.copy(alpha = 0.85f), containerSize = 48.dp, size = 18.dp)
                }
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
private fun HeroPill(playing: Boolean, reduced: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(OndaraTheme.spacing.touch).clip(RoundedCornerShape(50))
            .pressable(haptic = true, onClickLabel = if (playing) "Pausar" else "Reproducir", onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(playing, transitionSpec = { glyphSwap(reduced) }, label = "heroPill") { pause ->
            Row(
                Modifier.height(36.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.88f))
                    .padding(start = 18.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (pause) OndaraIcons.Pause else OndaraIcons.Play, null, tint = PillContent, size = 15.dp)
                Spacer(Modifier.width(9.dp))
                Text(if (pause) "Pausa" else "Reproducir", style = LabelStyle, color = PillContent)
            }
        }
    }
}

private val PillContent = Color(0xFF2F2F2F)

/**
 * Texto sobre el héroe: blanco como la referencia en oscuro; en el modo claro el velo es claro y el texto pasa al color
 * del tema para mantener el contraste.
 */
@Composable
private fun heroInk(): Color = if (OndaraTheme.colors.isDark) Color.White else OndaraTheme.colors.onBackground

private fun <S> AnimatedContentTransitionScope<S>.glyphSwap(reduced: Boolean): ContentTransform =
    if (reduced) fadeIn(snap()) togetherWith fadeOut(snap())
    else (scaleIn(spring(0.55f, 650f), initialScale = 0.6f) + fadeIn(tween(130)))
        .togetherWith(scaleOut(tween(110), targetScale = 0.6f) + fadeOut(tween(90)))
        .using(SizeTransform(clip = false) { _, _ -> spring(0.75f, 520f) })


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
    section("recent", "Escuchado recientemente", recent, send, onExpand = onExpand)
    songSection("ranked", "Más escuchadas", state.mostPlayed, send, onSongMenu, ranked = true, onExpand = onExpand)
    val artist = state.history.firstOrNull()?.artists?.firstOrNull()?.name
    if (artist != null) {
        section("related", artist, state.related.map(MusicItem::SongItem), send, label = "Más como", onExpand = onExpand)
    }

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
                CompactSong(item.song, if (ranked) index + 1 else null,
                    { send(HomeEvent.Open(item, shelf)) }, { onSongMenu(item.song) })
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
    onExpand: ((HomeShelf) -> Unit)? = null,
) {
    if (data.isEmpty()) return
    item(key = key, contentType = "section") {
        val shelf = remember(title, data) { HomeShelf(title, items = data.distinctBy(MusicItem::key)) }
        Column(Modifier.padding(top = 18.dp, bottom = 10.dp)) {
            val onMore = more?.let { { send(HomeEvent.Navigate(it)) } } ?: onExpand?.let { { it(shelf) } }
            SectionTitle(title, label, onMore)
            LazyRow(contentPadding = PaddingValues(horizontal = HomeInset), horizontalArrangement = Arrangement.spacedBy(CardSpacing)) {
                items(shelf.items, key = { it.key }, contentType = { it::class }) { item ->
                    CoverCard(item, wide = wide) {
                        if (stations && item is MusicItem.ArtistItem) send(HomeEvent.Navigate(Nav.Playlist(MixIds.STATION_PREFIX + item.artist.id)))
                        else send(HomeEvent.Open(item, shelf))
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
