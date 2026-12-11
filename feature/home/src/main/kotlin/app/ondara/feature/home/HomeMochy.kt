// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/HomeScreen.kt, ui/component/HeroCarousel.kt (HeroScrims, HeroText, HeroPill, heroLabelSwap,
// heroGlyphSwap, heroHeight), HomeCards.kt (HomeSectionTitle, HomeCoverCard, medidas del Figma) y ScrollAwayCover.kt.
package app.ondara.feature.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MixIds
import app.ondara.core.model.MoodCategory
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Song
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.MusicCard
import app.ondara.core.ui.Nav
import app.ondara.core.ui.ShelfSkeleton
import app.ondara.core.ui.display

// Medidas del Figma de la referencia (HomeCards.kt, HeroCarousel.kt).
private val HomeInset = 36.dp
private val CardSpacing = 15.dp
private val CardSize = 137.dp
private val CardCorner = 25.dp
private const val HeroHeightFraction = 0.6f
private const val HeroDim = 0.36f
private val Tracking = (-0.06).em

// ScrollAwayCover: al irse sube un 20 % extra, crece un 22 %, se oscurece y se funde.
private const val CoverFollow = 0.2f
private const val CoverZoom = 0.22f
private const val CoverFadeFrom = 0.2f
private const val CoverFadeTo = 0.85f
private const val CoverDim = 0.22f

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

/**
 * Inicio del tema Ondara (v8): héroe a pantalla completa con la canción que suena (o «Continuar»), logo y avatar
 * arriba, y secciones con carátulas de 137 dp. Novedades y Radio viven aquí como secciones con acceso a su pantalla.
 */
@Composable
internal fun MochyHomeContent(state: HomeUiState, send: (HomeEvent) -> Unit, modifier: Modifier, listState: LazyListState) {
    val density = LocalDensity.current
    val heroHeight = (LocalConfiguration.current.screenHeightDp * HeroHeightFraction).dp
    val heroPx = with(density) { heroHeight.toPx() }
    val progress by remember(listState, heroPx) {
        derivedStateOf { heroProgress(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, heroPx) }
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(), state = listState,
            contentPadding = PaddingValues(bottom = LocalBottomInset.current + OndaraTheme.spacing.xxl),
        ) {
            item(key = "hero", contentType = "hero") { Hero(state, send, heroHeight) { progress } }
            item(key = FeaturedSectionsKey, contentType = FeaturedSectionsKey) {
                FeaturedSections(state, send, listState, heroHeight)
            }
            if (!state.connected && state.settings?.accountsBannerDismissed == false) {
                item(key = "accounts", contentType = "banner") { MochyAccountsNote(send) }
            }
            if (state.loading && state.shelves.isEmpty()) items(3, key = { "skeleton-$it" }, contentType = { "skeleton" }) { ShelfSkeleton() }
            mochySections(state, send)
            if (!state.loading && state.error != null) item(key = "error", contentType = "error") {
                EmptyState(OndaraIcons.Wave, "Sin conexión", message = state.error, action = "Reintentar", onAction = { send(HomeEvent.Refresh) })
            }
        }
        TopBar(send) { progress }
    }
}

/** Logo arriba a la izquierda y avatar a la derecha; al irse el héroe aparece «Inicio» sobre un velo del fondo. */
@Composable
private fun BoxScope.TopBar(send: (HomeEvent) -> Unit, progress: () -> Float) {
    val colors = OndaraTheme.colors
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth()
            .drawWithCache {
                val veil = Brush.verticalGradient(0f to colors.background, 0.7f to colors.background.copy(alpha = 0.9f), 1f to Color.Transparent)
                onDrawBehind {
                    val p = smoothstep(0.75f, 1f, progress())
                    if (p > 0f) drawRect(veil, alpha = p)
                }
            }
            .padding(top = status + 8.dp, start = 24.dp, end = 16.dp, bottom = 12.dp),
    ) {
        Icon(
            OndaraIcons.Wave, null, tint = heroInk(), size = 30.dp,
            modifier = Modifier.align(Alignment.CenterStart).graphicsLayer { alpha = 1f - smoothstep(0.6f, 0.9f, progress()) },
        )
        Text(
            "Inicio",
            Modifier.align(Alignment.CenterStart).semantics { heading() }.graphicsLayer {
                val p = smoothstep(0.75f, 1f, progress())
                alpha = p
                translationY = (1f - p) * 12.dp.toPx()
            },
            style = OndaraTheme.type.display.copy(fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = Tracking),
            color = colors.onBackground,
        )
        Box(Modifier.align(Alignment.CenterEnd)) { AvatarButton(onClick = { send(HomeEvent.Navigate(Nav.Account)) }) }
    }
}

@Composable
private fun Hero(state: HomeUiState, send: (HomeEvent) -> Unit, height: Dp, progress: () -> Float) {
    val song = state.heroSong
    val reduced = OndaraTheme.motion.reduced
    val background = OndaraTheme.colors.background
    Box(
        Modifier.fillMaxWidth().height(height)
            .graphicsLayer {
                val p = progress()
                translationY = p * size.height * CoverFollow
                val zoom = 1f + p * CoverZoom
                scaleX = zoom
                scaleY = zoom
                transformOrigin = TransformOrigin(0.5f, 0.35f)
                alpha = 1f - smoothstep(CoverFadeFrom, CoverFadeTo, p)
                compositingStrategy = if (p > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithContent {
                drawContent()
                val p = progress()
                if (p > 0f) {
                    drawRect(Color.Black.copy(alpha = CoverDim * p))
                    val clear = 0.1f + 0.45f * smoothstep(0f, 0.8f, p)
                    val top = size.height * (1f - clear)
                    drawRect(
                        Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = top, endY = size.height),
                        topLeft = Offset(0f, top), size = Size(size.width, size.height - top), blendMode = BlendMode.DstIn,
                    )
                }
            },
    ) {
        // Fundido de 300 ms entre portadas al cambiar de canción (crossfade(300) de la referencia).
        Crossfade(song?.thumbnailUrl, Modifier.fillMaxSize(), animationSpec = if (reduced) snap() else tween(300), label = "heroCover") { url ->
            if (url != null) Artwork(url, Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp), sizePx = 1080)
            else Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(OndaraTheme.colors.accent.copy(alpha = 0.55f), background))))
        }
        HeroScrims(background)
        Column(Modifier.align(Alignment.BottomStart).padding(start = HomeInset, end = HomeInset, bottom = 64.dp)) {
            val ink = heroInk()
            heroLabel(state)?.let { Text(it, style = LabelStyle, color = ink.copy(alpha = 0.69f), maxLines = 1) }
            AnimatedContent(song?.let(::heroTitle) ?: "Tu música, en otra frecuencia.", transitionSpec = { labelSwap(reduced) }, label = "heroTitle") { text ->
                Text(text, style = TitleStyle, color = ink, maxLines = 2)
            }
            if (song != null) {
                Spacer(Modifier.height(11.dp))
                HeroPill(state.nowPlaying != null && state.isPlaying, reduced) { send(HomeEvent.HeroPlay) }
            }
        }
    }
}

/**
 * Velo de la referencia en una sola pasada: la portada al 64 % sobre el fondo, más los degradados de arriba (logo) y
 * de abajo (texto y paso a las secciones). En la referencia es negro; aquí es el fondo del tema, para que el paso a
 * las secciones no deje una franja en el modo claro.
 */
@Composable
internal fun BoxScope.HeroScrims(base: Color) {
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

/** Píldora clara de 33 dp: glifo de 15 dp y «Pausa»/«Reproducir» en gris oscuro sobre blanco al 64 %. */
@Composable
private fun HeroPill(playing: Boolean, reduced: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.height(33.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.64f))
            .pressable(haptic = true, onClickLabel = if (playing) "Pausar" else "Reproducir", onClick = onClick),
    ) {
        AnimatedContent(playing, transitionSpec = { glyphSwap(reduced) }, label = "heroPill") { pause ->
            Row(Modifier.height(33.dp).padding(start = 21.dp, end = 17.dp), verticalAlignment = Alignment.CenterVertically) {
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

private fun <S> AnimatedContentTransitionScope<S>.labelSwap(reduced: Boolean): ContentTransform =
    if (reduced) fadeIn(snap()) togetherWith fadeOut(snap())
    else (slideInVertically(spring(0.8f, 420f)) { it / 3 } + fadeIn(tween(220)))
        .togetherWith(slideOutVertically(tween(160)) { -it / 3 } + fadeOut(tween(140)))

/**
 * Secciones en el orden de la referencia. Las de Novedades y Radio llevan chevron hacia su pantalla completa, que ya no
 * es pestaña en este tema. O(s) elementos de lista.
 */
private fun LazyListScope.mochySections(state: HomeUiState, send: (HomeEvent) -> Unit) {
    val songsOnly = state.recent.filter { it is MusicItem.SongItem || it is MusicItem.AlbumItem || it is MusicItem.PlaylistItem }
    section("recent", "Escuchado recientemente", songsOnly, send)
    section("picks", "Top Picks para ti", state.personal.topPicks.map { it.item }, send)
    state.shelves.firstOrNull()?.let { shelf -> section("try", shelf.title, shelf.items, send, label = "Prueba algo nuevo") }
    section("mixes", "Hecho para ti", state.personal.mixes.map { MusicItem.PlaylistItem(it) }, send)
    section("news", "Novedades", state.personal.releases.ifEmpty { state.catalogReleases }, send, more = Nav.News)
    section("stations", "Estaciones para ti", state.personal.stations.map { MusicItem.ArtistItem(it) }, send, label = "Radio",
        more = Nav.Radio, stations = true)
    if (state.connected) section("playlists", "Tus listas", state.playlists.map { MusicItem.PlaylistItem(it) }, send)
    state.shelves.drop(1).forEachIndexed { i, shelf -> section("shelf-$i", shelf.title, shelf.items, send) }
    if (state.moods.isNotEmpty()) item(key = "moods", contentType = "moods") { MoodsRow(state.moods, state.moodArtwork, send) }
}

private fun LazyListScope.section(
    key: String, title: String, data: List<MusicItem>, send: (HomeEvent) -> Unit,
    label: String? = null, more: Nav? = null, stations: Boolean = false,
) {
    if (data.isEmpty()) return
    item(key = key, contentType = "section") {
        val shelf = remember(title, data) { app.ondara.core.model.HomeShelf(title, items = data.distinctBy(MusicItem::key)) }
        Column(Modifier.padding(top = 18.dp, bottom = 10.dp)) {
            SectionTitle(title, label, more?.let { { send(HomeEvent.Navigate(it)) } })
            LazyRow(contentPadding = PaddingValues(horizontal = HomeInset), horizontalArrangement = Arrangement.spacedBy(CardSpacing)) {
                items(shelf.items, key = { it.key }, contentType = { it::class }) { item ->
                    CoverCard(item) {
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
private fun CoverCard(item: MusicItem, onClick: () -> Unit) {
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
        app.ondara.core.designsystem.component.OndaraIconButton(OndaraIcons.Close, "Descartar invitación", { send(HomeEvent.DismissBanner) },
            tint = ink.copy(alpha = 0.55f), size = 18.dp)
    }
}
