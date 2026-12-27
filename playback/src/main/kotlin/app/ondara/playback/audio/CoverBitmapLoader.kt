package app.ondara.playback.audio

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import app.ondara.core.model.ArtworkRef
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Cargador de portadas de la sesión que entiende las referencias `ondara-cover://` de los servidores propios: las
 * firma con [sign] justo antes de descargar y la URL firmada no sale de aquí. Lo demás va a [delegate]. O(1) más la
 * descarga.
 */
@OptIn(UnstableApi::class)
internal class CoverBitmapLoader(
    private val delegate: BitmapLoader,
    private val sign: (String) -> String?,
) : BitmapLoader by delegate {
    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> {
        if (uri.scheme != ArtworkRef.SCHEME) return delegate.loadBitmap(uri)
        val signed = runCatching { sign(uri.toString()) }.getOrNull()
            ?: return Futures.immediateFailedFuture(IllegalStateException("portada de un servidor no disponible"))
        return delegate.loadBitmap(Uri.parse(signed))
    }
}
