package app.ondara

import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.model.ArtworkRef
import coil3.ImageLoader
import coil3.Uri
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.request.Options
import coil3.toUri
import java.io.IOException

/**
 * Portadas `ondara-cover://` de los servidores propios. Firma la URL justo antes de descargar y delega en el fetcher de
 * red de Coil con la referencia como clave de caché en disco: la imagen se reutiliza aunque la firma cambie en cada
 * petición, y la URL con credenciales no sale de aquí. O(1) más la descarga.
 */
internal class ServerArtworkFetcher(
    private val ref: String,
    private val options: Options,
    private val loader: ImageLoader,
    private val servers: () -> ServerRepository,
) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val repository = servers().also { it.awaitLoaded() }
        val signed = repository.artworkUrl(ref) ?: throw IOException("El servidor de esta portada ya no está configurado")
        val (delegate) = loader.components.newFetcher(signed.toUri(), options.copy(diskCacheKey = options.diskCacheKey ?: ref), loader)
            ?: throw IOException("Sin cargador para la portada")
        return delegate.fetch()
    }

    class Factory(private val servers: () -> ServerRepository) : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == ArtworkRef.SCHEME) ServerArtworkFetcher(data.toString(), options, imageLoader, servers) else null
    }
}
