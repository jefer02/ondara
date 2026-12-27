package app.ondara.playback.audio

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import com.google.common.util.concurrent.FutureCallback
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream

/**
 * Portada de la canción actual en bytes para los controladores de la sesión.
 *
 * El puente de Wear OS (reloj Galaxy) solo dibuja la portada que llega en `MediaMetadata.artworkData`: ignora los
 * enlaces `https` de `artworkUri`, que es lo único que llevan las canciones de Ondara. Aquí se descarga la portada
 * actual una vez, reducida a [MAX_SIZE] px, y se añade a los metadatos de la sesión. Solo se guarda la última.
 * Se usa desde el hilo principal.
 */
@OptIn(UnstableApi::class)
internal class SessionArtwork(context: Context, sign: (String) -> String? = { null }, private val onLoaded: () -> Unit) {
    private val loader = CoverBitmapLoader(DataSourceBitmapLoader.Builder(context).setMaximumOutputDimension(MAX_SIZE).build(), sign)
    private val main = ContextCompat.getMainExecutor(context)
    private var source: Uri? = null
    private var bytes: ByteArray? = null
    private var pending: ListenableFuture<ByteArray>? = null

    /** [metadata] con la portada en bytes si ya está descargada; si no, la pide y devuelve [metadata] tal cual. */
    fun withArtwork(metadata: MediaMetadata): MediaMetadata {
        val uri = metadata.artworkUri ?: return metadata
        if (metadata.artworkData != null) return metadata
        if (uri != source) load(uri)
        val data = bytes ?: return metadata
        return metadata.buildUpon().setArtworkData(data, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
    }

    private fun load(uri: Uri) {
        pending?.cancel(true)
        source = uri
        bytes = null
        val future = Futures.transform(loader.loadBitmap(uri), ::jpeg, DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get())
        pending = future
        Futures.addCallback(future, object : FutureCallback<ByteArray> {
            override fun onSuccess(result: ByteArray) {
                if (source != uri) return
                bytes = result
                onLoaded()
            }

            override fun onFailure(t: Throwable) = Unit
        }, main)
    }

    private fun jpeg(bitmap: Bitmap): ByteArray =
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }.toByteArray()

    private companion object {
        const val MAX_SIZE = 512
        const val JPEG_QUALITY = 85
    }
}
