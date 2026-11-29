package app.ondara.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SectionTitle
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.domain.provider.MusicProvider
import app.ondara.core.domain.provider.ProviderRegistry
import app.ondara.core.model.MusicItem
import app.ondara.core.model.Playlist
import app.ondara.core.ui.MusicItemRow
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import app.ondara.core.ui.SongRowSkeleton
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Playlists de un servidor, o el error con el que respondió. */
internal data class ServerShelf(val name: String, val playlists: List<Playlist> = emptyList(), val error: String? = null)

internal data class ServerLibraryUiState(val loading: Boolean = true, val shelves: List<ServerShelf> = emptyList())

@HiltViewModel
internal class ServerLibraryViewModel @Inject constructor(private val registry: ProviderRegistry) :
    MviViewModel<ServerLibraryUiState, Unit, Nothing>(ServerLibraryUiState()) {
    init {
        viewModelScope.launch {
            registry.providers.collect { providers ->
                val servers = providers.filter { it.id.startsWith("srv.") }
                setState { copy(loading = servers.isNotEmpty()) }
                val shelves = coroutineScope { servers.map { async { shelf(it) } }.awaitAll() }
                setState { ServerLibraryUiState(loading = false, shelves = shelves) }
            }
        }
    }

    /** Cada servidor por separado y con tope de tiempo: uno caído no deja la pantalla cargando. */
    private suspend fun shelf(provider: MusicProvider): ServerShelf = try {
        withTimeoutOrNull(TIMEOUT_MS) { ServerShelf(provider.displayName, provider.playlists()) }
            ?: ServerShelf(provider.displayName, error = "No respondió a tiempo")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        ServerShelf(provider.displayName, error = e.message ?: "No se pudo conectar")
    }

    override fun onEvent(event: Unit) = Unit

    private companion object { const val TIMEOUT_MS = 8_000L }
}

/**
 * Biblioteca › Servidores: playlists de cada servidor o extensión configurado. Los álbumes y artistas remotos se
 * abren desde la búsqueda o desde una canción (se resuelven en vivo contra el servidor).
 */
@Composable
internal fun ServerLibraryScreen(onNavigate: (Nav) -> Unit, modifier: Modifier, vm: ServerLibraryViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    ScreenScaffold("Servidores", modifier = modifier, onBack = { onNavigate(Nav.Back) }) {
        if (state.loading) {
            items(4) { SongRowSkeleton() }
        } else if (state.shelves.isEmpty()) {
            item(key = "empty") {
                EmptyState(OndaraIcons.Library, "Sin servidores",
                    message = "Añade Navidrome, Jellyfin u otro servidor compatible para escuchar tu música sin pérdida.",
                    action = "Añadir servidor", onAction = { onNavigate(Nav.Servers) })
            }
        }
        state.shelves.forEach { shelf ->
            item(key = "server:${shelf.name}") { SectionTitle(shelf.name) }
            when {
                shelf.error != null -> item(key = "error:${shelf.name}") {
                    EmptyState(OndaraIcons.Library, shelf.error, action = "Revisar servidor", onAction = { onNavigate(Nav.Servers) })
                }
                shelf.playlists.isEmpty() -> item(key = "none:${shelf.name}") {
                    EmptyState(OndaraIcons.Playlist, "Este servidor no tiene playlists",
                        message = "Busca para encontrar sus álbumes y artistas.")
                }
                else -> items(shelf.playlists.size, key = { "pl:${shelf.playlists[it].id}" }) { index ->
                    val playlist = shelf.playlists[index]
                    MusicItemRow(MusicItem.PlaylistItem(playlist), { onNavigate(Nav.Playlist(playlist.id)) })
                }
            }
        }
    }
}
