package app.ondara.feature.connect

import app.ondara.connect.ConnectRemotePlayback
import app.ondara.core.domain.RemotePlayback
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Solo el teléfono muestra en su reproductor lo que suena en un televisor. El enlace vive aquí (y no en `:connect`,
 * que también usa la TV) para que la TV no cree el mando del teléfono.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class ConnectModule {
    @Binds
    abstract fun remotePlayback(impl: ConnectRemotePlayback): RemotePlayback
}
