package app.ondara.core.ui

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Brush
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PerformanceTier
import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Precision
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Portada muy desenfocada sin `RenderEffect`: para Android < 12 y el modo ligero.
 *
 * Se decodifica a [SOFT_PX] px (Coil reduce al decodificar, también las miniaturas de YouTube que no aceptan
 * tamaño en la URL), se desenfoca **una vez** en CPU con Dual-Kawase y se cachea. Al
 * estirarla a pantalla completa con filtrado bilineal queda suave porque ya no tiene detalle fino. Coste:
 * O(p) con p = 64² píxeles por portada, cero por fotograma.
 *
 * [allowMinimal]: la TV la usa también en el nivel mínimo, porque es una sola imagen fija sin coste por fotograma.
 */
@Composable
fun SoftBlurArtwork(url: String?, modifier: Modifier = Modifier, colorFilter: ColorFilter? = null, allowMinimal: Boolean = false) {
    if (OndaraTheme.blurDisabled || (!allowMinimal && OndaraTheme.tier == PerformanceTier.MINIMAL)) {
        val palette = OndaraTheme.artwork
        Box(modifier.background(Brush.verticalGradient(listOf(palette.top, palette.dominant, palette.muted))))
        return
    }
    val context = LocalContext.current.applicationContext
    val bitmap by key(url) {
        produceState(url?.let(softCache::get)) {
            if (url == null || value != null) return@produceState
            value = withContext(Dispatchers.Default) {
                runCatching {
                    val request = ImageRequest.Builder(context).data(artworkCandidates(url, SOFT_PX).first())
                        .size(SOFT_PX).precision(Precision.INEXACT).allowHardware(false).build()
                    val source = (SingletonImageLoader.get(context).execute(request) as? SuccessResult)?.image?.toBitmap()
                        ?: return@runCatching null
                    softBlur(source).also { softCache.put(url, it) }
                }.getOrNull()
            }
        }
    }
    Box(modifier) {
        bitmap?.let {
            Image(
                it.asImageBitmap(), null, Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, filterQuality = FilterQuality.Low, colorFilter = colorFilter,
            )
        } ?: Box(Modifier.fillMaxSize())
    }
}

private const val SOFT_PX = 64
private val softCache = LruCache<String, Bitmap>(12)

/** Escala a ≤ 64 px y aplica Dual-Kawase en O(w·h). */
internal fun softBlur(source: Bitmap): Bitmap {
    val scale = SOFT_PX.toFloat() / maxOf(source.width, source.height)
    val small = if (scale < 1f) {
        Bitmap.createScaledBitmap(source, maxOf(1, (source.width * scale).toInt()), maxOf(1, (source.height * scale).toInt()), true)
    } else source.copy(Bitmap.Config.ARGB_8888, false)
    val w = small.width
    val h = small.height
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    return Bitmap.createBitmap(dualKawase(pixels, w, h), w, h, Bitmap.Config.ARGB_8888)
}
