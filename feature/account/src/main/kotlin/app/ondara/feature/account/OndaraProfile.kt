package app.ondara.feature.account

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.Hairline
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.LocalOndaraColors
import app.ondara.core.ui.Nav
import app.ondara.core.ui.ProfileBadge

@Composable
internal fun OndaraProfile(
    state: ProfileUiState,
    event: (ProfileEvent) -> Unit,
    onNavigate: (Nav) -> Unit,
    onChooseAvatar: () -> Unit,
    onShowCard: () -> Unit,
    modifier: Modifier,
    identityModifier: Modifier,
    accounts: @Composable () -> Unit,
) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val type = OndaraTheme.type
    val settings = state.settings
    val name = settings.profileName
    val since = settings.joinedAtMs.takeIf { it > 0 } ?: state.firstPlay
    val joined = remember(since) { since?.let { joinedText(it) } }
    val version = rememberAppVersion()
    var showStats by rememberSaveable { mutableStateOf(false) }

    ScreenScaffold("Perfil", modifier, onBack = { event(ProfileEvent.Back) }, actions = {
        OndaraIconButton(OndaraIcons.Edit, "Editar perfil", { event(ProfileEvent.Edit) })
        OndaraIconButton(OndaraIcons.Share, "Compartir perfil", { event(ProfileEvent.Share) })
    }) {
        item(key = "identity") {
            Column(
                Modifier.padding(horizontal = spacing.screen).padding(bottom = spacing.xl),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                if (name.isNotBlank()) {
                    Text("Hola, $name", Modifier.semantics { heading() }, style = type.display, maxLines = 2)
                }
                ProfileIdentity(
                    ProfileBadge(settings), settings.profileTag.takeIf { it > 0 }?.toString() ?: "—",
                    joined, onChooseAvatar, identityModifier,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
                    if (name.isBlank()) {
                        OndaraButton("Agregar nombre", { event(ProfileEvent.Edit) }, style = ButtonStyle.TONAL)
                    }
                    OndaraButton("Ver mi tarjeta", onShowCard, style = ButtonStyle.TONAL)
                }
            }
        }
        item(key = "stats") {
            Column(
                Modifier.padding(horizontal = spacing.screen).padding(bottom = spacing.lg).fillMaxWidth()
                    .clip(OndaraTheme.shapes.large).background(colors.surface)
                    .pressable(enabled = !state.loading, onClick = { showStats = true }).padding(spacing.xl),
                verticalArrangement = Arrangement.spacedBy(spacing.md),
            ) {
                Text("Escucha este mes", style = type.bodyStrong, color = colors.onMuted)
                if (state.loading) {
                    Skeleton(Modifier.fillMaxWidth(0.35f).height(40.dp))
                } else {
                    Text("${state.stats.minutesThisMonth} min", style = type.hero)
                    Hairline()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Ver estadísticas", Modifier.weight(1f), style = type.bodyStrong)
                        Icon(OndaraIcons.ChevronRight, null)
                    }
                }
            }
        }
        item(key = "accounts") { Column(Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm)) { accounts() } }
        item(key = "app") {
            Column(
                Modifier.padding(horizontal = spacing.screen).fillMaxWidth().clip(OndaraTheme.shapes.large)
                    .background(colors.surface).padding(vertical = spacing.sm),
            ) {
                CompositionLocalProvider(LocalOndaraColors provides colors.copy(accent = colors.onMuted)) {
                    SettingRow("Apariencia", icon = OndaraIcons.Wave, onClick = { onNavigate(Nav.Themes) })
                }
                SettingRow("Audio y ajustes rápidos", onClick = { onNavigate(Nav.Hub) })
                SettingRow("Ajustes", onClick = { onNavigate(Nav.Settings) })
                SettingRow("Descargas", onClick = { onNavigate(Nav.Downloads) })
                SettingRow("Novedades", onClick = { onNavigate(Nav.News) })
                SettingRow("Radio", onClick = { onNavigate(Nav.Radio) })
                SettingRow("Acerca de Ondara", subtitle = version.takeIf { it.isNotBlank() }?.let { "Versión $it" },
                    onClick = { onNavigate(Nav.About) })
            }
        }
        item(key = "error") {
            Column(Modifier.padding(horizontal = spacing.screen)) { ErrorMessage(state.error) }
        }
    }
    if (showStats) OndaraSheet({ showStats = false }, title = "Estadísticas de escucha") {
        SettingRow("Minutos este mes", subtitle = state.stats.minutesThisMonth.toString())
        SettingRow("Género más escuchado", subtitle = state.stats.topGenre ?: "Por descubrir")
        val song = state.stats.songOfTheDay
        SettingRow("Canción del día", subtitle = song?.title ?: "Aparecerá cuando escuches música",
            onClick = song?.let { { showStats = false; event(ProfileEvent.Play) } })
    }
}
