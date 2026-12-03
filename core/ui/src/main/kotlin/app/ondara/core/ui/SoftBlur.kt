package app.ondara.core.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
 * tamaño en la URL), se desenfoca **una vez** en CPU con tres pasadas de caja (≈ gaussiana) y se cachea. Al
 * estirarla a pantalla completa con filtrado bilineal queda suave porque ya no tiene detalle fino. Coste:
 * O(p) con p = 64² píxeles por portada (~1 ms), cero por fotograma.
 */
@Composable
fun SoftBlurArtwork(url: String?, modifier: Modifier = Modifier, colorFilter: ColorFilter? = null) {
    val context = LocalContext.current.applicationContext
    val bitmap by produceState(url?.let(softCache::get), url) {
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
private const val SOFT_RADIUS = 5
private val softCache = LruCache<String, Bitmap>(12)

/** Escala a ≤ 64 px y aplica 3 pasadas de desenfoque de caja separable. O(w·h) por pasada. */
internal fun softBlur(source: Bitmap): Bitmap {
    val scale = SOFT_PX.toFloat() / maxOf(source.width, source.height)
    val small = if (scale < 1f) {
        Bitmap.createScaledBitmap(source, maxOf(1, (source.width * scale).toInt()), maxOf(1, (source.height * scale).toInt()), true)
    } else source.copy(Bitmap.Config.ARGB_8888, false)
    val w = small.width
    val h = small.height
    val pixels = IntArray(w * h)
    small.getPixels(pixels, 0, w, 0, 0, w, h)
    val buffer = IntArray(w * h)
    repeat(3) {
        boxBlur(pixels, buffer, w, h, SOFT_RADIUS, horizontal = true)
        boxBlur(buffer, pixels, w, h, SOFT_RADIUS, horizontal = false)
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
}

/** Media móvil de ventana 2r+1 con bordes extendidos; O(n) independiente de r. */
internal fun boxBlur(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
    val lines = if (horizontal) h else w
    val length = if (horizontal) w else h
    val window = 2 * r + 1
    for (line in 0 until lines) {
        fun at(i: Int): Int {
            val c = i.coerceIn(0, length - 1)
            return src[if (horizontal) line * w + c else c * w + line]
        }
        var a = 0
        var rr = 0
        var g = 0
        var b = 0
        for (i in -r..r) {
            val p = at(i)
            a += p ushr 24; rr += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
        }
        for (i in 0 until length) {
            dst[if (horizontal) line * w + i else i * w + line] =
                ((a / window) shl 24) or ((rr / window) shl 16) or ((g / window) shl 8) or (b / window)
            val add = at(i + r + 1)
            val drop = at(i - r)
            a += (add ushr 24) - (drop ushr 24)
            rr += ((add shr 16) and 0xFF) - ((drop shr 16) and 0xFF)
            g += ((add shr 8) and 0xFF) - ((drop shr 8) and 0xFF)
            b += (add and 0xFF) - (drop and 0xFF)
        }
    }
}
