// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/theme/CoverThemeColor.kt
package app.ondara.core.ui

import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val coverColors = LruCache<String, Int>(96)

/** El 38 % inferior de una miniatura de 112 px determina el tono que continúa la portada. */
@Composable
fun rememberPlayerCoverColor(url: String?): Color? {
    if (url == null) return null
    val context = LocalContext.current.applicationContext
    return key(url) {
        produceState(coverColors.get(url)?.let { Color(it) }) {
            if (value != null) return@produceState
            val rgb = withContext(Dispatchers.IO) {
                val request = ImageRequest.Builder(context).data(url.thumbnail(112)).size(112).allowHardware(false).build()
                val bitmap = SingletonImageLoader.get(context).execute(request).image?.toBitmap() ?: return@withContext null
                val dominant = Palette.from(bitmap).setRegion(0, (bitmap.height * .62f).toInt(), bitmap.width, bitmap.height)
                    .maximumColorCount(12).generate().swatches.maxByOrNull { it.population }?.rgb ?: return@withContext null
                val hsl = FloatArray(3)
                ColorUtils.colorToHSL(dominant, hsl)
                hsl[1] = (hsl[1] * .9f).coerceAtMost(.62f)
                hsl[2] = (hsl[2] * .5f).coerceIn(.09f, .3f)
                ColorUtils.HSLToColor(hsl).also { coverColors.put(url, it) }
            }
            value = rgb?.let { Color(it) }
        }.value
    }
}
