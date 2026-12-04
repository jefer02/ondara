package app.ondara.core.ui

import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.getValue
import kotlinx.coroutines.CancellationException
import java.io.File
import app.ondara.core.model.UserSettings
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.foundation.Image
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.BrandElevation
import app.ondara.core.designsystem.component.FittedTitle
import app.ondara.core.designsystem.component.ImmersiveHeroScaffold
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.Surface
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MixIds
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.model.PlaylistSource
import app.ondara.core.model.TopPick

/** Lo que el encabezado necesita saber del perfil para pintar el avatar. */
@Immutable
data class ProfileBadge(
    val name: String = "",
    val avatarPath: String = "",
    val hasAccounts: Boolean = false,
    val effect: Boolean = true,
    val pixelBlocks: Int = 48,
    val revision: Long = 0,
) {
    constructor(settings: UserSettings, hasAccounts: Boolean = false) : this(
        settings.profileName, settings.avatarPath, hasAccounts, settings.avatarPixelEffect, settings.avatarPixelBlocks, settings.avatarRevision,
    )
}

val LocalProfileBadge = staticCompositionLocalOf { ProfileBadge() }

/** Iniciales para el avatar generado: primeras letras de hasta dos palabras. O(n) sobre el nombre. */
fun initialsOf(name: String): String =
    name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }

/** Avatar circular: foto elegida por el usuario o iniciales sobre el acento del tema. */
@Composable
fun Avatar(
    profile: ProfileBadge,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    background: Color = OndaraTheme.colors.blockMuted,
    inkColor: Color = OndaraTheme.colors.onBlockMuted,
) {
    val context = LocalContext.current.applicationContext
    val target = OndaraTheme.targetColors
    val ink = target.onBlock.toArgb()
    val paper = target.blockLight.toArgb()
    val (dark, light) = if (ColorMath.luminance(ink) <= ColorMath.luminance(paper)) ink to paper else paper to ink
    val image = if (profile.avatarPath.isBlank()) null else androidx.compose.runtime.key(profile.avatarPath, profile.revision, profile.effect, profile.pixelBlocks, dark, light) {
        val bitmap by produceState<Bitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                try {
                    ProfileAvatarCache.load(File(context.filesDir, "profile"), profile, dark, light)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        }
        bitmap
    }
    Box(modifier.size(size).clip(CircleShape).background(background), contentAlignment = Alignment.Center) {
        if (image != null) {
            val painter = remember(image, profile.effect) {
                BitmapPainter(image.asImageBitmap(), filterQuality = if (profile.effect) FilterQuality.None else FilterQuality.Medium)
            }
            Image(painter, "Foto de perfil", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            val initials = initialsOf(profile.name)
            if (initials.isEmpty()) {
                Icon(OndaraIcons.Person, null, tint = inkColor, size = size * 0.5f)
            } else {
                Text(initials, style = if (size > 60.dp) OndaraTheme.type.display else OndaraTheme.type.label, color = inkColor, maxLines = 1)
            }
        }
    }
}

/**
 * Avatar del encabezado (única acción de las pestañas): abre la hoja de Cuenta.
 * Muestra un punto de acento mientras no haya ninguna cuenta conectada.
 */
@Composable
fun AvatarButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val badge = LocalProfileBadge.current
    val colors = OndaraTheme.colors
    val brand = OndaraTheme.brandBackground
    val surface = if (brand) BrandElevation.FLOATING.surfaceColor else colors.background
    val button = modifier.pressable(haptic = true, onClick = onClick)
        .semantics { contentDescription = if (badge.hasAccounts) "Cuenta" else "Cuenta, sin cuentas conectadas" }
        .size(OndaraTheme.spacing.touch)
    Surface(
        button, shape = if (brand) CircleShape else RectangleShape,
        color = Color.Transparent, hairline = false, elevation = BrandElevation.FLOATING,
        contentAlignment = Alignment.Center,
    ) {
        if (brand) Avatar(badge, background = surface, inkColor = OndaraTheme.targetColors.onBackground) else Avatar(badge)
        if (!badge.hasAccounts) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 5.dp).size(11.dp)
                    .clip(CircleShape).background(colors.accent).border(2.dp, surface, CircleShape),
            )
        }
    }
}

/** Insignia pequeña del origen de una playlist (YouTube / Spotify), monocromática. */
@Composable
fun SourceBadge(source: PlaylistSource, modifier: Modifier = Modifier, size: Dp = 22.dp) {
    if (source == PlaylistSource.ONDARA) return
    val colors = OndaraTheme.colors
    val background = if (OndaraTheme.brandBackground) BrandElevation.FLOATING.surfaceColor else colors.background.copy(alpha = 0.82f)
    Box(
        modifier.size(size).clip(CircleShape).background(background)
            .semantics { contentDescription = if (source == PlaylistSource.YOUTUBE) "De YouTube Music" else "De Spotify" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (source == PlaylistSource.YOUTUBE) OndaraIcons.YouTube else OndaraIcons.Spotify, null, tint = colors.onBackground, size = size * 0.64f)
    }
}

/** Portada de cualquier playlist: generada si es un mix, la suya en otro caso, con insignia de origen. */
@Composable
fun PlaylistCover(
    playlist: Playlist,
    modifier: Modifier = Modifier,
    shape: Shape = OndaraTheme.shapes.artwork,
    sizePx: Int = 360,
    showTitle: Boolean = true,
    mixSurface: Color? = null,
    editorial: Boolean = false,
) {
    val coverImage = if (OndaraTheme.cupertinoChrome && !showTitle) {
        playlist.thumbnailUrl ?: playlist.artworkUrls.firstOrNull()
    } else null
    Box(modifier) {
        if (coverImage != null) {
            Artwork(coverImage, Modifier.fillMaxSize(), shape = shape, sizePx = sizePx)
        } else if (MixIds.isVirtual(playlist.id)) {
            MixCover(
                playlist.id, playlist.title, Modifier.fillMaxSize(), shape,
                playlist.artworkUrls.ifEmpty { listOfNotNull(playlist.thumbnailUrl) }, showTitle, surface = mixSurface, editorial = editorial,
            )
        } else {
            Artwork(playlist.thumbnailUrl, Modifier.fillMaxSize(), shape = shape, sizePx = sizePx)
        }
        SourceBadge(playlist.source, Modifier.align(Alignment.BottomEnd).padding(8.dp))
    }
}

private val TopPickFadeHeight = 56.dp
private val BrandTopPickFadeHeight = 32.dp
private val MonoTopPickRuleHeight = 1.dp

/** Tarjeta vertical de Top Picks con portada, etiqueta y título. */
@Composable
fun TopPickCard(pick: TopPick, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = OndaraTheme.colors
    val brandBackground = OndaraTheme.brandBackground
    val item = pick.item
    val playlist = (item as? MusicItem.PlaylistItem)?.playlist
    val image = playlist?.artworkUrls?.firstOrNull() ?: item.imageUrl()
    if (OndaraTheme.cupertinoChrome) {
        Column(modifier.pressable(onClick = onClick).semantics(mergeDescendants = true) { }) {
            val cover = Modifier.fillMaxWidth().aspectRatio(1f)
            if (playlist != null) PlaylistCover(playlist, cover, sizePx = 720, showTitle = false)
            else Artwork(image, cover, sizePx = 720)
            val type = OndaraTheme.type
            Text(
                item.titleText(), Modifier.padding(top = OndaraTheme.spacing.xs),
                style = type.bodyStrong.copy(fontWeight = type.body.fontWeight), maxLines = 2,
            )
            val label = app.ondara.core.model.distinctPickLabel(pick.label, item.titleText())
            if (label.isNotEmpty()) Text(label, style = OndaraTheme.type.caption, color = colors.onMuted, maxLines = 1)
        }
        return
    }
    val spec = OndaraTheme.spec
    val matte = spec.matteArtworkCards
    val paper = spec.id == "tinta" || spec.id == "vinilo"
    val palette = if (brandBackground || matte) null else rememberArtworkPalette(image)
    val base = when {
        brandBackground -> BrandElevation.FLOATING.surfaceColor
        matte || spec.ditherArtwork -> colors.surface
        palette != null -> lerp(palette.muted, colors.background, 0.65f)
        else -> colors.surfaceHigh
    }
    val panel = if (paper) colors.blockLight else base
    val onPanel = when {
        brandBackground -> OndaraTheme.targetColors.onBackground
        paper -> colors.onBlock
        matte -> colors.onBackground
        else -> remember(base) { Color(ColorMath.onColor(base.toArgb())) }
    }
    val labelInk = when {
        brandBackground -> OndaraTheme.targetColors.onMuted
        spec.id == "neon" || spec.id == "dinamico" -> colors.accent
        matte && !paper -> colors.onMuted
        else -> onPanel
    }
    Surface(
        modifier.pressable(onClick = onClick).semantics(mergeDescendants = true) { },
        shape = OndaraTheme.shapes.large, color = panel, hairline = matte && OndaraTheme.materials.hairline, elevation = BrandElevation.FLOATING,
    ) {
        Column {
            TopPickArtwork(playlist, image, base, brandBackground, matte)
            if (spec.id == "mono") {
                Spacer(Modifier.fillMaxWidth().height(MonoTopPickRuleHeight).background(colors.accent))
            }
            val spacing = OndaraTheme.spacing
            Column(Modifier.fillMaxWidth().padding(horizontal = spacing.lg).padding(top = if (matte) spacing.md else spacing.xs, bottom = spacing.lg)) {
                Label(
                    app.ondara.core.model.distinctPickLabel(pick.label, item.titleText()),
                    color = labelInk,
                )
                Spacer(Modifier.height(spacing.xxs))
                FittedTitle(item.titleText(), style = OndaraTheme.type.title, color = onPanel)
            }
        }
    }
}

@Composable
private fun TopPickArtwork(playlist: Playlist?, image: String?, base: Color, brand: Boolean, matte: Boolean) {
    val editorial = brand || matte
    Box(Modifier.fillMaxWidth().aspectRatio(if (editorial) BRAND_TOP_PICK_ASPECT_RATIO else 1f)) {
        if (playlist != null) {
            PlaylistCover(
                playlist, Modifier.fillMaxSize(), shape = RectangleShape, sizePx = 720, showTitle = false,
                mixSurface = base.takeIf { editorial }, editorial = editorial,
            )
        } else {
            Artwork(image, Modifier.fillMaxSize(), shape = RectangleShape, sizePx = 720)
        }
        val collage = playlist != null && MixIds.isVirtual(playlist.id)
        if (!matte && (!brand || !collage)) {
            val fade = remember(base, brand) {
                Brush.verticalGradient(listOf(if (brand) base.copy(alpha = 0f) else Color.Transparent, base))
            }
            val height = if (brand) BrandTopPickFadeHeight else TopPickFadeHeight
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(height).background(fade))
        }
    }
}

fun MusicItem.imageUrl(): String? = when (this) {
    is MusicItem.SongItem -> song.thumbnailUrl
    is MusicItem.AlbumItem -> album.thumbnailUrl
    is MusicItem.ArtistItem -> artist.thumbnailUrl
    is MusicItem.PlaylistItem -> playlist.thumbnailUrl
}

fun MusicItem.titleText(): String = when (this) {
    is MusicItem.SongItem -> song.title
    is MusicItem.AlbumItem -> album.title
    is MusicItem.ArtistItem -> artist.name
    is MusicItem.PlaylistItem -> playlist.title
}

/** Carrusel horizontal genérico con título y tamaño de tarjeta configurable. */
@Composable
fun <T : Any> Carousel(
    title: String,
    items: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: (() -> Unit)? = null,
    spacing: Dp = OndaraTheme.spacing.md,
    card: @Composable (T) -> Unit,
) {
    Column(modifier.padding(bottom = OndaraTheme.spacing.xl)) {
        app.ondara.core.designsystem.component.SectionTitle(title, action = action, onAction = onAction)
        LazyRow(contentPadding = PaddingValues(horizontal = OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(spacing)) {
            items(items, key = key, contentType = { "card" }) { card(it) }
        }
    }
}

/** Color de página de una pantalla inmersiva y su color de texto con contraste AA garantizado. */
@Immutable
data class ImmersiveColors(val page: Color, val content: Color, val artworkTop: Color = page)

/**
 * Deriva el fondo de una página inmersiva del color dominante de su imagen. Ondara claro usa un
 * tinte HSL. El texto se fuerza a AA (búsqueda binaria, O(log 1/ε)).
 * En los temas mate (sin blur) la página conserva el fondo del tema.
 */
@Composable
fun rememberImmersiveColors(imageUrl: String?): ImmersiveColors {
    val colors = OndaraTheme.colors
    val matte = OndaraTheme.materials.blur.value <= 0f
    val palette = rememberArtworkPalette(imageUrl)
    val dominant = palette?.dominant
    val lightTint = if (dominant != null && !matte && OndaraTheme.brandBackground && !OndaraTheme.targetColors.isDark) {
        rememberLightArtworkTint(dominant, OndaraTheme.targetColors.background)
    } else null
    return remember(dominant, palette?.top, colors.background, colors.onBackground, colors.isDark, matte, lightTint) {
        val page = when {
            lightTint != null -> lightTint
            dominant == null || matte -> colors.background
            else -> lerp(dominant, colors.background, if (colors.isDark) 0.42f else 0.6f)
        }
        ImmersiveColors(page, Color(ColorMath.ensureContrast(colors.onBackground.toArgb(), page.toArgb())), palette?.top ?: page)
    }
}

@Composable
private fun rememberLightArtworkTint(artwork: Color, neutral: Color): Color = remember(artwork, neutral) {
    Color(ColorMath.lightArtworkTint(artwork.toArgb(), neutral.toArgb()))
}

/**
 * Detalle inmersivo (Artista, Álbum, Playlist): envuelve [ImmersiveHeroScaffold] con la portada y el
 * color dominante. [cover] permite sustituir la imagen (portadas generadas de los mixes).
 */
@Composable
fun ImmersiveDetail(
    imageUrl: String?,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    eyebrow: String? = null,
    meta: String? = null,
    cover: (@Composable (Modifier) -> Unit)? = null,
    compactCover: (@Composable (Modifier) -> Unit)? = null,
    topActions: @Composable RowScope.() -> Unit = {},
    centerActions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val immersive = rememberImmersiveColors(imageUrl)
    ImmersiveHeroScaffold(
        title = title,
        pageColor = immersive.page,
        artworkTop = immersive.artworkTop,
        compactCover = compactCover,
        contentColor = immersive.content,
        onBack = onBack,
        hero = { m -> if (cover != null) cover(m) else Artwork(imageUrl, m, shape = RectangleShape, sizePx = 1080) },
        modifier = modifier,
        eyebrow = eyebrow,
        meta = meta,
        topActions = topActions,
        centerActions = centerActions,
        content = content,
    )
}
