package app.ondara.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.EmptyState
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.OndaraFlowCover
import app.ondara.core.designsystem.component.SpotifyChip
import app.ondara.core.designsystem.component.SpotifyGutter
import app.ondara.core.designsystem.component.SpotifySectionTitle
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.HomeShelf
import app.ondara.core.model.MusicItem
import app.ondara.core.model.isOndaraFlow
import app.ondara.core.model.ondaraFlowItem
import app.ondara.core.ui.Artwork
import app.ondara.core.ui.AvatarButton
import app.ondara.core.ui.MusicCard
import app.ondara.core.ui.Nav
import app.ondara.core.ui.PlaylistCover

private enum class HomeFeed(val label: String) {
    ALL("Todas"),
    MUSIC("Música"),
    REPLAY("Tu Replay"),
    NEWS("Novedades"),
}

@Composable
internal fun SpotifyHomeContent(
    state: HomeUiState,
    send: (HomeEvent) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState,
) {
    var feed by rememberSaveable { mutableStateOf(HomeFeed.ALL) }
    val shelfItems = remember(state) { state.shelves.flatMap { it.items } }
    val pool = remember(state, feed, shelfItems) {
        val chosen = when (feed) {
            HomeFeed.ALL -> state.personal.topPicks.map { it.item } + state.personal.mixes.map { MusicItem.PlaylistItem(it) }
            HomeFeed.MUSIC -> state.personal.topPicks.map { it.item }
            HomeFeed.REPLAY -> state.personal.replay.map { MusicItem.SongItem(it) }
            HomeFeed.NEWS -> releaseItems(state)
        }
        val base = chosen.distinctBy { it.key }.ifEmpty { shelfItems }
        // Ondara ocupa el segundo hueco del tema Spotify, donde Spotify pone su DJ.
        val showFlow = feed == HomeFeed.ALL || feed == HomeFeed.MUSIC
        (if (showFlow) base.withOndaraFlow() else base).take(8)
    }
    val open: (MusicItem, String) -> Unit = { item, title ->
        send(HomeEvent.Open(item, HomeShelf(title, items = listOf(item))))
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalBottomInset.current + OndaraTheme.spacing.xxl),
    ) {
        item(key = "__spotify-home-header", contentType = "header") {
            // Spotify 2026: sin título «Inicio»; avatar y píldoras de filtro en la misma fila (REFERENCIAS_SPOTIFY §4.5).
            Row(
                Modifier.statusBarsPadding().padding(top = OndaraTheme.spacing.sm, bottom = OndaraTheme.spacing.sm).fillMaxWidth()
                    .semantics { heading(); contentDescription = "Inicio" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.width(SpotifyGutter - OndaraTheme.spacing.xs))
                AvatarButton(onClick = { send(HomeEvent.Navigate(Nav.Account)) })
                LazyRow(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(start = OndaraTheme.spacing.xs, end = SpotifyGutter),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(HomeFeed.entries.toList(), key = { it.name }) { option ->
                        SpotifyChip(option.label, feed == option, { feed = option })
                    }
                }
            }
        }
        if (state.loading && pool.isEmpty()) items(2, key = { "grid-skeleton-$it" }, contentType = { "skeleton" }) {
            Row(Modifier.padding(horizontal = SpotifyGutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                repeat(2) {
                    androidx.compose.foundation.layout.Box(
                        Modifier.weight(1f).height(SpotifyTileHeight).clip(OndaraTheme.shapes.small)
                            .background(OndaraTheme.colors.surfaceHigh),
                    )
                }
            }
        }
        if (pool.isNotEmpty()) items(pool.chunked(2), key = { "grid-${it.first().key}" }, contentType = { "tile-row" }) { row ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = SpotifyGutter, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm),
            ) {
                row.forEach { item ->
                    SpotifyHomeTile(item, Modifier.weight(1f)) {
                        if (item.isOndaraFlow) send(HomeEvent.StartFlow) else open(item, "Para ti")
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        if (feed == HomeFeed.ALL || feed == HomeFeed.MUSIC) {
            spotifyShelf("picks", "Elegido para ti", state.personal.topPicks.map { it.item }, open)
            spotifyShelf("for-you", "Canciones que podrían gustarte", state.personal.forYou.map { MusicItem.SongItem(it.song) }, open)
        }
        spotifyShelf("mixes", "Hecho para ti", state.personal.mixes.map { MusicItem.PlaylistItem(it) }, open)
        spotifyShelf("recent", "Escuchado recientemente", state.recent, open)
        if (feed != HomeFeed.NEWS) spotifyShelf("forgotten", "Joyas olvidadas", state.personal.forgotten.map { MusicItem.SongItem(it) }, open)
        spotifyShelf("playlists", "Tus playlists", state.playlists.map { MusicItem.PlaylistItem(it) }, open)
        spotifyShelf("releases", "Lanzamientos recientes", releaseItems(state), open)
        spotifyShelf("stations", "Estaciones para ti", state.personal.stations.map { MusicItem.ArtistItem(it) }, open)
        if (!state.loading && state.error != null) item(key = "error", contentType = "error") {
            EmptyState(OndaraIcons.Wave, "Sin conexión", message = state.error, action = "Reintentar", onAction = { send(HomeEvent.Refresh) })
        }
    }
}

private fun releaseItems(state: HomeUiState): List<MusicItem> =
    state.personal.releases.ifEmpty { state.catalogReleases }

/** Mete a Ondara justo después del primer acceso, como Spotify hace con su DJ. */
private fun List<MusicItem>.withOndaraFlow(): List<MusicItem> {
    val clean = filterNot { it.isOndaraFlow }
    return if (clean.isEmpty()) listOf(ondaraFlowItem()) else listOf(clean.first(), ondaraFlowItem()) + clean.drop(1)
}

/** Alto de los accesos rápidos 2×4 (48 dp medidos en la app de 2026). */
private val SpotifyTileHeight = 48.dp

private fun LazyListScope.spotifyShelf(
    key: String,
    title: String,
    items: List<MusicItem>,
    onOpen: (MusicItem, String) -> Unit,
) {
    val data = items.distinctBy { it.key }
    if (data.isEmpty()) return
    item(key = key, contentType = "shelf") {
        Column(Modifier.padding(bottom = OndaraTheme.spacing.lg)) {
            SpotifySectionTitle(title)
            LazyRow(
                contentPadding = PaddingValues(horizontal = SpotifyGutter),
                horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.md),
            ) {
                items(data, key = { it.key }, contentType = { it::class }) { item ->
                    MusicCard(item, { onOpen(item, title) }, size = 150.dp)
                }
            }
        }
    }
}

@Composable
private fun SpotifyHomeTile(item: MusicItem, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.clip(OndaraTheme.shapes.small).background(OndaraTheme.colors.surfaceHigh)
            .pressable(haptic = true, onClick = onClick)
            .height(SpotifyTileHeight),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            item.isOndaraFlow -> OndaraFlowCover(Modifier.size(SpotifyTileHeight))
            item is MusicItem.PlaylistItem -> PlaylistCover(
                item.playlist, Modifier.size(SpotifyTileHeight), shape = OndaraTheme.shapes.small, showTitle = false,
            )
            else -> Artwork(item.thumbnail(), Modifier.size(SpotifyTileHeight), shape = OndaraTheme.shapes.small, sizePx = 144)
        }
        Text(
            item.title(),
            Modifier.weight(1f).padding(horizontal = OndaraTheme.spacing.sm),
            style = OndaraTheme.type.bodyStrong.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 2,
        )
    }
}

private fun MusicItem.thumbnail(): String? = when (this) {
    is MusicItem.SongItem -> song.thumbnailUrl
    is MusicItem.AlbumItem -> album.thumbnailUrl
    is MusicItem.ArtistItem -> artist.thumbnailUrl
    is MusicItem.PlaylistItem -> playlist.thumbnailUrl
}

private fun MusicItem.title(): String = when (this) {
    is MusicItem.SongItem -> song.title
    is MusicItem.AlbumItem -> album.title
    is MusicItem.ArtistItem -> artist.name
    is MusicItem.PlaylistItem -> playlist.title
}
