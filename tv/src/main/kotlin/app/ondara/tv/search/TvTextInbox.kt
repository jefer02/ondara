package app.ondara.tv.search

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Texto que llega de fuera (el teléfono conectado) para escribirlo en Buscar. */
@Singleton
class TvTextInbox @Inject constructor() {
    private val _texts = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val texts: SharedFlow<String> = _texts.asSharedFlow()

    fun post(text: String) {
        _texts.tryEmit(text)
    }
}
