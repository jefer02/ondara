package app.ondara.core.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.CatalogRepository
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.Song
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AddSongsUiState(
    val query: String = "",
    val results: List<Song> = emptyList(),
    val loading: Boolean = false,
    val offline: Boolean = false,
    val error: String? = null,
)

/** Búsqueda con debounce para el selector de canciones; no pagina porque la hoja muestra las 40 primeras. */
@OptIn(FlowPreview::class)
@HiltViewModel
class AddSongsViewModel @Inject constructor(
    private val catalog: CatalogRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(AddSongsUiState())
    val state: StateFlow<AddSongsUiState> = _state.asStateFlow()
    private val queries = MutableStateFlow("")

    init {
        viewModelScope.launch {
            queries.debounce(SEARCH_DEBOUNCE_MS).distinctUntilChanged().collectLatest { query ->
                if (query.isBlank()) {
                    _state.update { it.copy(results = emptyList(), loading = false, error = null, offline = false) }
                    return@collectLatest
                }
                if (settings.settings.first().offlineMode) {
                    _state.update { it.copy(results = emptyList(), loading = false, offline = true, error = null) }
                    return@collectLatest
                }
                _state.update { it.copy(loading = true, offline = false, error = null) }
                runCatching { catalog.searchSongs(query) }
                    .onSuccess { songs -> _state.update { it.copy(results = songs, loading = false) } }
                    .onFailure { error -> _state.update { it.copy(results = emptyList(), loading = false, error = error.message) } }
            }
        }
    }

    fun onQuery(value: String) {
        queries.value = value
        _state.update { it.copy(query = value) }
    }

    private companion object {
        const val SEARCH_DEBOUNCE_MS = 300L
    }
}

/**
 * Hoja para buscar y añadir canciones a «Tus me gusta» o a una playlist local.
 * [existingIds] evita duplicados: esas filas aparecen marcadas y no se pueden seleccionar.
 */
@Composable
fun AddSongsSheet(
    title: String,
    existingIds: Set<String>,
    onAdd: (List<Song>) -> Unit,
    onDismiss: () -> Unit,
    viewModel: AddSongsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<Map<String, Song>>(emptyMap()) }
    val spacing = OndaraTheme.spacing
    OndaraSheet(onDismiss, title = title) {
        Column(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            OndaraTextField(
                state.query,
                viewModel::onQuery,
                Modifier.fillMaxWidth().padding(horizontal = spacing.screen),
                placeholder = "Busca canciones",
                leading = OndaraIcons.Search,
            )
            Spacer(Modifier.height(spacing.sm))
            when {
                state.offline -> Hint("Modo sin conexión: no se puede buscar en el catálogo.")
                state.error != null -> Hint(state.error.orEmpty())
                state.loading && state.results.isEmpty() -> Hint("Buscando canciones…")
                state.results.isEmpty() && state.query.isNotBlank() -> Hint("Sin resultados para «${state.query}».")
                state.query.isBlank() -> Hint("Escribe el título o el artista de una canción.")
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(state.results, key = { it.id }, contentType = { "song" }) { song ->
                    val already = song.id in existingIds
                    val picked = selected.containsKey(song.id)
                    SongRow(
                        song,
                        onClick = { if (!already) selected = if (picked) selected - song.id else selected + (song.id to song) },
                        trailing = {
                            when {
                                already -> Icon(OndaraIcons.Check, "Ya está en la lista", tint = OndaraTheme.colors.onMuted, size = 20.dp)
                                picked -> Icon(OndaraIcons.Check, "Seleccionada", tint = OndaraTheme.colors.accent, size = 20.dp)
                                else -> Icon(OndaraIcons.Add, "Añadir ${song.title}", tint = OndaraTheme.colors.onMuted, size = 20.dp)
                            }
                        },
                    )
                }
            }
            if (selected.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = spacing.screen, vertical = spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${selected.size} seleccionadas", Modifier.weight(1f), style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted)
                    OndaraButton(
                        if (selected.size == 1) "Añadir canción" else "Añadir ${selected.size} canciones",
                        { onAdd(selected.values.toList()); onDismiss() },
                        icon = OndaraIcons.Add,
                    )
                }
            }
            Spacer(Modifier.height(spacing.xs))
        }
    }
}

@Composable
private fun Hint(text: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted)
        Spacer(Modifier.width(OndaraTheme.spacing.xs))
    }
}
