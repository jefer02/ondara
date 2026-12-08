package app.ondara.feature.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.PlayerLayout
import app.ondara.core.domain.PlayerController
import app.ondara.core.domain.SettingsRepository
import app.ondara.core.model.PlayerState
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlayerSettingsUiState(val settings: UserSettings = UserSettings(), val player: PlayerState = PlayerState())
sealed interface PlayerSettingsEvent {
    data class Layout(val themeId: String, val value: PlayerLayout?) : PlayerSettingsEvent
    data class Video(val enabled: Boolean) : PlayerSettingsEvent
    data class Wifi(val enabled: Boolean) : PlayerSettingsEvent
    data class Dither(val enabled: Boolean) : PlayerSettingsEvent
    data class AutoMix(val enabled: Boolean) : PlayerSettingsEvent
    data class Lyrics(val enabled: Boolean) : PlayerSettingsEvent
}

@HiltViewModel
class PlayerSettingsViewModel @Inject constructor(
    private val settings: SettingsRepository, private val player: PlayerController,
) : MviViewModel<PlayerSettingsUiState, PlayerSettingsEvent, Nothing>(PlayerSettingsUiState()) {
    init {
        viewModelScope.launch { settings.settings.collect { setState { copy(settings = it) } } }
        viewModelScope.launch { player.state.collect { setState { copy(player = it) } } }
    }
    fun positionFlow(): Flow<Long> = player.positionFlow(500)

    override fun onEvent(event: PlayerSettingsEvent) {
        viewModelScope.launch {
            settings.update {
                when (event) {
                    is PlayerSettingsEvent.Layout -> {
                        val choices = it.playerLayoutByTheme
                        val updated = event.value?.let { layout -> choices + (event.themeId to layout.name) }
                            ?: (choices - event.themeId)
                        it.copy(playerLayoutByTheme = updated)
                    }
                    is PlayerSettingsEvent.Video -> it.copy(videoBackground = event.enabled, videoBackgroundExplicit = true)
                    is PlayerSettingsEvent.Wifi -> it.copy(videoWifiOnly = event.enabled)
                    is PlayerSettingsEvent.Dither -> it.copy(ditherVideo = event.enabled)
                    is PlayerSettingsEvent.AutoMix -> it.copy(autoMix = event.enabled)
                    is PlayerSettingsEvent.Lyrics -> it.copy(playerLyrics = event.enabled)
                }
            }
        }
    }
}

/** Selector observable: persiste cada elección sin una acción adicional de aplicar. */
@Composable
fun PlayerSettingsScreen(
    onNavigate: (Nav) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlayerSettingsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val positionFlow = remember(viewModel) { viewModel.positionFlow() }
    PlayerSettingsContent(state, viewModel::onEvent, onNavigate, positionFlow, modifier)
}

/** Contenido comprobable sin Hilt; O(l) para los l layouts disponibles. */
@Composable
internal fun PlayerSettingsContent(
    state: PlayerSettingsUiState,
    onEvent: (PlayerSettingsEvent) -> Unit,
    onNavigate: (Nav) -> Unit,
    positionFlow: Flow<Long>,
    modifier: Modifier = Modifier,
) {
    val spacing = OndaraTheme.spacing
    val theme = OndaraTheme.spec
    val selectedLayout = playerLayoutOverride(state.settings, theme.id)
    val first = if (OndaraTheme.mochyChrome) PlayerLayout.MOCHY else PlayerLayout.CINEMATIC
    val options = remember(first) { listOf(null, first) + (PlayerLayout.entries - first) }
    ScreenScaffold("Reproductor", modifier, onBack = { onNavigate(Nav.Back) }) {
        item(key = "layouts", contentType = "selector") {
            Column {
                Text("Layout para ${theme.name}", Modifier.padding(horizontal = spacing.screen), style = OndaraTheme.type.bodyStrong)
                LazyRow(
                    Modifier.testTag("selector-layout"),
                    contentPadding = PaddingValues(horizontal = spacing.screen, vertical = spacing.sm),
                    horizontalArrangement = Arrangement.spacedBy(spacing.sm),
                ) {
                    items(options, key = { it?.name ?: UserSettings.PLAYER_LAYOUT_THEME }, contentType = { "layout" }) { layout ->
                        val label = layout?.displayName ?: "Según el tema (${theme.playerLayout.displayName})"
                        OndaraChip(label, selectedLayout == layout, { onEvent(PlayerSettingsEvent.Layout(theme.id, layout)) },
                            Modifier.heightIn(min = spacing.touch))
                    }
                }
            }
        }
        item(key = "preview", contentType = "preview") {
            if (state.player.current == null) {
                Text("Reproduce una canción para ver este diseño", Modifier.padding(spacing.screen), style = OndaraTheme.type.body)
            } else {
                LayoutPreview(state, positionFlow, Modifier.padding(spacing.screen))
            }
        }
        item(key = "autoMix", contentType = "switch") {
            AutoMixSetting(state.settings.autoMix) { onEvent(PlayerSettingsEvent.AutoMix(it)) }
        }
        item(key = "lyrics", contentType = "switch") {
            SettingRow("Letra en el reproductor", subtitle = "La línea que suena, en todos los diseños", trailing = {
                OndaraSwitch(state.settings.playerLyrics, { onEvent(PlayerSettingsEvent.Lyrics(it)) })
            })
        }
        item(key = "video", contentType = "switch") {
            SettingRow("Clip de fondo en Ondara y Cine", trailing = {
                OndaraSwitch(state.settings.videoBackground &&
                    (state.settings.videoBackgroundExplicit || OndaraTheme.tier != app.ondara.core.model.PerformanceTier.MINIMAL), { onEvent(PlayerSettingsEvent.Video(it)) })
            })
        }
        item(key = "wifi", contentType = "switch") {
            SettingRow("Clip de YouTube solo con Wi-Fi", trailing = {
                OndaraSwitch(state.settings.videoWifiOnly, { onEvent(PlayerSettingsEvent.Wifi(it)) })
            })
        }
        if (theme.ditherArtwork) item(key = "dither", contentType = "switch") {
            SettingRow("Tramado de dos tonos en el clip", trailing = {
                OndaraSwitch(state.settings.ditherVideo, { onEvent(PlayerSettingsEvent.Dither(it)) })
            })
        }
    }
}

/** Reutiliza el reproductor real a escala de una ventana de referencia; O(1) en espacio y disposición. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun LayoutPreview(state: PlayerSettingsUiState, position: Flow<Long>, modifier: Modifier = Modifier) {
    val lyrics = remember { LyricsSlots(full = { _, _ -> }, currentLine = {}, preview = {}) }
    val previewState = PlayerUiState(player = state.player, settings = state.settings)
    val theme = OndaraTheme.spec
    val layout = resolvePlayerLayout(state.settings, theme)
    Box(modifier.fillMaxWidth().clip(OndaraTheme.shapes.large).background(OndaraTheme.colors.background)
        .clearAndSetSemantics { contentDescription = "Vista previa del diseño seleccionado" }) {
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                key(theme.id, layout) {
                    SharedTransitionLayout {
                        val shared = this
                        AnimatedVisibility(visible = true) {
                            FullPlayer(previewState, {}, position, {}, {}, lyrics, shared, this, Modifier, active = false)
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val viewportWidth = 393.dp.roundToPx()
            val viewportHeight = 851.dp.roundToPx()
            val scale = constraints.maxWidth.toFloat() / viewportWidth
            val placeable = measurables.single().measure(Constraints.fixed(viewportWidth, viewportHeight))
            layout(constraints.maxWidth, (viewportHeight * scale).toInt()) {
                placeable.placeWithLayer(0, 0) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }
            }
        }
        // La miniatura muestra el layout real; los controles se utilizan en el reproductor abierto.
        Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures {} })
    }
}

@Composable
internal fun AutoMixSetting(enabled: Boolean, onChange: (Boolean) -> Unit) {
    SettingRow("Auto Mix", subtitle = "Enlaza el final de una canción con la entrada de la siguiente para escuchar la cola sin cortes.", trailing = {
        OndaraSwitch(enabled, onChange, Modifier.semantics { contentDescription = "Auto Mix" })
    })
}
