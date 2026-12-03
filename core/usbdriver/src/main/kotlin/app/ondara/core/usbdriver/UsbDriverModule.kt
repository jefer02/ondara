package app.ondara.core.usbdriver

import app.ondara.core.usbaudio.IsoStreamFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object UsbDriverModule {
    @Provides
    fun provideIsoStreamFactory(): IsoStreamFactory = IsoStreamFactory { NativeIsoStream() }
}
