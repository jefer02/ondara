package app.ondara.feature.search

import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ProviderRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Registro vacío: solo YouTube Music. */
internal object NoProviders : ProviderRegistry {
    override val providers: StateFlow<List<MusicProvider>> = MutableStateFlow(emptyList())
}
