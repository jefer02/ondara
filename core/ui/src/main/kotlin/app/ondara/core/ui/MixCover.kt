package app.ondara.core.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import app.ondara.core.designsystem.component.FittedTitle
import app.ondara.core.designsystem.component.Label
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.grain
import app.ondara.core.designsystem.component.twoToneDither
import app.ondara.core.designsystem.theme.ColorMath
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.ThemeSpec
import app.ondara.core.model.MixIds
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val COVER_WIDTH_PX = 480
private const val EDITORIAL_HEIGHT_PX = 400
internal const val BRAND_TOP_PICK_ASPECT_RATIO = COVER_WIDTH_PX.toFloat() / EDITORIAL_HEIGHT_PX
private const val EDITORIAL_COVER_SCALE = 0.68f
private const val EDITORIAL_TOP_INSET = 0.08f

private const val COVER_SHADOW_RADIUS_PX = 14f
private const val COVER_SHADOW_OFFSET_Y_PX = 6f
private const val COVER_SHADOW_COLOR = 0x2406222A

/** Estos temas mantienen un fondo mate detrás de las carátulas y del texto editorial. */
internal val ThemeSpec.matteArtworkCards: Boolean
    get() = when (id) {
        "mono", "vinilo", "neon", "dinamico", "tinta" -> true
        else -> false
    }

private data class CoverKey(
    val id: String,
    val urls: List<String>,
    val background: Int?,
    val ink: Boolean,
    val theme: String,
    val editorial: Boolean,
    val shaded: Boolean,
)

private val covers = object : LruCache<CoverKey, Bitmap>(16 * 1024 * 1024) {
    override fun sizeOf(key: CoverKey, value: Bitmap): Int = value.byteCount
}

/** Permite rasterizar las portadas en el mismo hilo en las capturas con imágenes en memoria. */
val LocalMixCoverDispatcher = staticCompositionLocalOf<CoroutineDispatcher> { Dispatchers.IO }

/**
 * Pila de carátulas reales, cacheada por id, imágenes y tema. O(p) al generar p píxeles,
 * O(1) en aciertos de caché (hasta cuatro URLs); memoria acotada a 16 MiB.
 * El texto permanece vectorial para respetar la tipografía y escala accesible del sistema.
 */
@Composable
fun MixCover(
    id: String,
    title: String,
    modifier: Modifier = Modifier,
    shape: Shape = OndaraTheme.shapes.artwork,
    artworkUrls: List<String> = emptyList(),
    showTitle: Boolean = true,
    surface: Color? = null,
    editorial: Boolean = false,
) {
    val colors = OndaraTheme.colors
    val spec = OndaraTheme.spec
    val ink = spec.ditherArtwork
    val context = LocalContext.current.applicationContext
    val dispatcher = LocalMixCoverDispatcher.current
    val tinted = surface == null && !spec.matteArtworkCards
    val palette = if (tinted) rememberArtworkPalette(artworkUrls.firstOrNull()) else null
    val base = surface ?: if (ink || !tinted) colors.surface else lerp(palette?.muted ?: colors.surface, colors.background, 0.85f)
    val key = CoverKey(
        id, artworkUrls.take(4), base.toArgb().takeIf { tinted }, ink, spec.id,
        editorial = editorial,
        shaded = surface != null && OndaraTheme.brandBackground && !OndaraTheme.targetColors.isDark && !OndaraTheme.lite,
    )
    val bitmap by produceState<Bitmap?>(null, key, dispatcher) {
        value = null
        value = withContext(dispatcher) {
            // LruCache es seguro entre hilos; sin candado global, cada portada descarga en paralelo
            // (una generación duplicada ocasional es inocua y más barata que serializar todas).
            covers.get(key) ?: run {
                val images = key.urls.mapNotNull { url ->
                    val request = ImageRequest.Builder(context).data(url.thumbnail(COVER_WIDTH_PX)).allowHardware(false).build()
                    (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
                }
                if (images.isEmpty()) null else renderCover(images, key).also { covers.put(key, it) }
            }
        }
    }
    Box(modifier.clip(shape).background(if (spec.matteArtworkCards) base else surface ?: colors.surface)) {
        val ready = bitmap
        if (ready == null) Skeleton(Modifier.fillMaxSize(), shape)
        else {
            if (tinted && OndaraTheme.blurEffects && !ink) {
                Artwork(key.urls.firstOrNull(), Modifier.fillMaxSize().blur(OndaraTheme.spacing.xxl))
                Box(Modifier.fillMaxSize().background(base.copy(alpha = 0.85f)))
            }
            val treatment = if (tinted) {
                Modifier.grain(spec.grain).drawWithContent {
                    drawContent()
                    drawRect(Brush.radialGradient(listOf(Color.Transparent, base.copy(alpha = 0.4f)), radius = size.maxDimension))
                }
            } else Modifier
            Image(
                ready.asImageBitmap(), null,
                Modifier.fillMaxSize().then(treatment).then(
                    if (ink) Modifier.twoToneDither(colors.onBlock, colors.blockLight) else Modifier,
                ),
            )
        }
        if (showTitle) MixCoverTitle(id, title, base, Modifier.align(Alignment.BottomStart))
    }
}

@Composable
private fun MixCoverTitle(id: String, title: String, base: Color, modifier: Modifier) {
    val spec = OndaraTheme.spec
    val colors = OndaraTheme.colors
    val type = OndaraTheme.type
    val paper = spec.id == "vinilo" || spec.id == "tinta"
    val panel = if (paper) colors.blockLight else base
    val ink = when {
        paper -> colors.onBlock
        spec.matteArtworkCards -> colors.onBackground
        else -> Color(ColorMath.onColor(base.toArgb()))
    }
    val labelInk = when (spec.id) {
        "neon", "dinamico" -> colors.accent
        "mono" -> colors.onMuted
        else -> ink
    }
    val station = id.startsWith(MixIds.STATION_PREFIX)
    val label = if (station) "Radio · Ondara" else "Mix · Ondara"
    val width = if (spec.matteArtworkCards) Modifier.fillMaxWidth() else Modifier
    Column(modifier.then(width).background(panel).padding(OndaraTheme.spacing.sm)) {
        Label(label, color = labelInk)
        FittedTitle(title, style = type.display, color = ink, shortTitle = shortMixTitle(id, title))
    }
}

internal fun shortMixTitle(id: String, title: String): String {
    val prefix = if (id.startsWith(MixIds.STATION_PREFIX)) "Radio de " else "Mix "
    return title.removePrefix(prefix).ifBlank { title }
}

/** Rasteriza hasta cuatro discos en O(p). El fondo opcional se reduce a 8 px para evitar RenderEffect. */
private fun renderCover(images: List<Bitmap>, key: CoverKey): Bitmap {
    val edge = COVER_WIDTH_PX
    val height = if (key.editorial) EDITORIAL_HEIGHT_PX else edge
    val output = Bitmap.createBitmap(edge, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (key.background != null && (android.os.Build.VERSION.SDK_INT < 31 || key.ink)) {
        val tiny = Bitmap.createScaledBitmap(images.first(), 8, 8, true)
        canvas.drawBitmap(tiny, null, Rect(0, 0, edge, height), paint)
        tiny.recycle()
        paint.color = key.background
        paint.alpha = 210
        canvas.drawRect(0f, 0f, edge.toFloat(), height.toFloat(), paint)
    }
    paint.alpha = 255
    val shadow = if (key.shaded) Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        setShadowLayer(COVER_SHADOW_RADIUS_PX, 0f, COVER_SHADOW_OFFSET_Y_PX, COVER_SHADOW_COLOR)
    } else null
    images.asReversed().forEachIndexed { index, bitmap ->
        val main = index == images.lastIndex
        val side = edge * when {
            main && key.editorial -> EDITORIAL_COVER_SCALE
            main -> 0.65f
            else -> 0.44f
        }
        val left = if (main) edge * 0.08f else edge * (0.46f - index * 0.08f)
        val inset = if (key.editorial) EDITORIAL_TOP_INSET else 0.12f
        val top = edge * (if (main) inset else inset + index * 0.12f)
        val bounds = RectF(left, top, left + side, top + side)
        val sourceSide = minOf(bitmap.width, bitmap.height)
        val x = (bitmap.width - sourceSide) / 2
        val y = (bitmap.height - sourceSide) / 2
        canvas.save()
        canvas.rotate(if (main) -5f else 8f - index * 5f, bounds.centerX(), bounds.centerY())
        if (shadow != null) canvas.drawRect(bounds, shadow)
        canvas.drawBitmap(bitmap, Rect(x, y, x + sourceSide, y + sourceSide), bounds, paint)
        canvas.restore()
    }
    return output
}
