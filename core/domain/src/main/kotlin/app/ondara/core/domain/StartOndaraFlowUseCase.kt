package app.ondara.core.domain

import app.ondara.core.model.MusicItem
import app.ondara.core.model.PlaybackContext
import app.ondara.core.model.Song
import javax.inject.Inject
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map

/**
 * Arranca Ondara Flow desde cualquier pantalla con la misma semilla que la pestaña Radio:
 * lo que suena, si no la canción más escuchada y, como último recurso, la primera del catálogo.
 *
 * Devuelve `false` si no hay ninguna canción de la que partir (sin historial y sin red), para que
 * cada pantalla decida cómo avisar.
 */
class StartOndaraFlowUseCase @Inject constructor(
    private val player: PlayerController,
    private val library: LibraryRepository,
    private val catalog: CatalogRepository,
    private val buildFlowQueue: BuildFlowQueueUseCase,
) {
    suspend operator fun invoke(origin: String): Boolean {
        val queue = player.pendingPlayback.load {
            val seed = player.state.value.current?.takeUnless(Song::isLocal)
                ?: library.mostPlayed(1).firstOrNull()
                ?: catalogSeed()
                ?: return@load null
            buildFlowQueue(seed, emptyList()).ifEmpty { listOf(seed) }
        } ?: return false
        player.play(queue, 0, context = PlaybackContext(origin, "Ondara Flow"))
        return true
    }

    /** Primera canción del catálogo, incluida la caché sin conexión. O(n) sobre la estantería. */
    private suspend fun catalogSeed(): Song? = catalog.home().map { res ->
        val feed = when (res) {
            is Resource.Success -> res.data
            is Resource.Error -> res.cached
            Resource.Loading -> null
        }
        feed?.shelves?.asSequence()?.flatMap { it.items.asSequence() }
            ?.filterIsInstance<MusicItem.SongItem>()?.firstOrNull()?.song
    }.filterNotNull().firstOrNull()
}
