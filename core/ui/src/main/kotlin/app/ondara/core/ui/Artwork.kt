package app.ondara.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import app.ondara.core.designsystem.component.twoToneDither
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.fillMaxSize
import app.ondara.core.designsystem.component.Skeleton
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraBrand
import app.ondara.core.designsystem.theme.ArtworkPalette
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ArtworkFadeMs
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.request.crossfade
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val SIZE_PARAM = Regex("""=w\d+-h\d+""")

/** Pide a los servidores de Google la miniatura a [px] píxeles (evita descargar de más en listas). */
fun String.thumbnail(px: Int): String = if (SIZE_PARAM.containsMatchIn(this)) SIZE_PARAM.replace(this, "=w$px-h$px") else this

private val YTIMG = Regex("""^https?://i\d?\.ytimg\.com/vi(?:_webp)?/([\w-]{11})/""")

/**
 * URLs a probar, en orden, para una portada de [px] píxeles. Las miniaturas de vídeos de YouTube
 * (`hqdefault`: 480×360 con franjas negras) se sustituyen en tamaños grandes por `maxresdefault`
 * (1280×720) y luego `hq720`; si no existen se vuelve a la original. O(1).
 */
fun artworkCandidates(url: String, px: Int): List<String> {
    val id = YTIMG.find(url)?.groupValues?.get(1) ?: return listOf(url.thumbnail(px))
    if (px < LARGE_PX) return listOf(url)
    return listOf("https://i.ytimg.com/vi/$id/maxresdefault.jpg", "https://i.ytimg.com/vi/$id/hq720.jpg", url).distinct()
}

private const val LARGE_PX = 480

/** `false` si el usuario desactivó las portadas tramadas (ajuste); solo afecta a los temas que las usan. */
val LocalDitherArtwork = staticCompositionLocalOf { true }

/**
 * Portada con marcador de posición del tema. `contentDescription = null` cuando el texto contiguo ya la describe.
 *
 * En los temas con `ditherArtwork` (Tinta) se pinta con el tramado de dos tonos del tema; con
 * [playing] (la portada de lo que suena) vuelve a color con un fundido de 300 ms.
 */
@Composable
fun Artwork(
    url: String?,
    modifier: Modifier = Modifier,
    shape: Shape = OndaraTheme.shapes.small,
    sizePx: Int = 240,
    contentDescription: String? = null,
    playing: Boolean = false,
    colorFilter: ColorFilter? = null,
) {
    val colors = OndaraTheme.colors
    val dither = OndaraTheme.spec.ditherArtwork && LocalDitherArtwork.current
    val crossfade = !OndaraTheme.lite && !OndaraTheme.motion.reduced
    val sizePx = sizePx.coerceAtMost(OndaraTheme.tier.maxArtworkPx)
    Box(modifier.clip(shape).background(colors.surfaceHigh), contentAlignment = Alignment.Center) {
        if (url == null) {
            Icon(OndaraBrand.Mark, null, tint = colors.onMuted.copy(alpha = .6f), size = 20.dp)
        } else {
            var loaded by remember(url) { mutableStateOf(false) }
            val candidates = remember(url, sizePx) { artworkCandidates(url, sizePx) }
            var attempt by remember(url, sizePx) { mutableStateOf(0) }
            if (!loaded) Skeleton(Modifier.fillMaxSize(), shape)
            val context = LocalContext.current
            val motion = OndaraTheme.motion
            val amount by animateFloatAsState(if (playing) 0f else 1f, motion.artworkDither(), label = "Tramado")
            AsyncImage(
                model = remember(candidates, attempt, crossfade, sizePx) {
                    ImageRequest.Builder(context).data(candidates[attempt]).size(sizePx).crossfade(if (crossfade) ArtworkFadeMs else 0).build()
                },
                contentDescription = contentDescription,
                modifier = Modifier.matchParentSize().then(
                    if (dither) Modifier.twoToneDither(colors.onBlock, colors.blockLight, amount = { amount }) else Modifier,
                ),
                contentScale = ContentScale.Crop,
                colorFilter = colorFilter,
                onSuccess = { loaded = true },
                // Si falla, se quita el shimmer: queda el fondo del tema en vez de una carga eterna.
                onError = { if (attempt < candidates.lastIndex) attempt++ else loaded = true },
            )
        }
    }
}

/**
 * Extrae la paleta de una portada con androidx.palette (sobre una versión de 96 px, fuera del hilo
 * principal). Devuelve `null` mientras carga o si no hay imagen.
 */
@Composable
fun rememberArtworkPalette(url: String?): ArtworkPalette? {
    val context = LocalContext.current.applicationContext
    if (url == null) return null
    return androidx.compose.runtime.key(url) {
        val palette by produceState<ArtworkPalette?>(null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    val request = ImageRequest.Builder(context).data(url.thumbnail(96)).size(96).allowHardware(false).build()
                    val bitmap = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
                        ?: return@runCatching null
                    val swatches = Palette.from(bitmap).clearFilters().maximumColorCount(12).generate()
                    val dominant = swatches.getDominantColor(0xFF202020.toInt())
                    val top = Palette.from(bitmap).clearFilters().maximumColorCount(8)
                        .setRegion(0, 0, bitmap.width, (bitmap.height / 4).coerceAtLeast(1)).generate()
                        .getDominantColor(dominant)
                    ArtworkPalette(
                        dominant = Color(dominant),
                        top = Color(top),
                        vibrant = Color(swatches.getVibrantColor(swatches.getLightVibrantColor(swatches.getMutedColor(dominant)))),
                        muted = Color(swatches.getDarkMutedColor(swatches.getMutedColor(dominant))),
                        light = Color(swatches.getLightMutedColor(swatches.getLightVibrantColor(dominant))),
                    )
                }.getOrNull()
            }
        }
        palette
    }
}
