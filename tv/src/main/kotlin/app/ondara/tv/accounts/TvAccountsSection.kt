package app.ondara.tv.accounts

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.tvui.TvDialog
import app.ondara.core.tvui.TvDialogAction
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvInfoRow
import app.ondara.core.tvui.TvOptionRow
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocus

/** Diálogo abierto desde la sección de cuentas. */
@Immutable
sealed interface TvAccountDialog {
    data object SwitchYouTube : TvAccountDialog
    data object SignOutYouTube : TvAccountDialog
    data object SignOutSpotify : TvAccountDialog
}

private val RowWidth = 760.dp

/**
 * Ajustes › Cuentas: estado de YouTube Music y Spotify y lo que se puede hacer con cada una. Solo aparecen las filas que
 * hacen algo (las claves están en [TvAccountKeys.rows]). [now] es la hora con la que se escribe «hace 5 min».
 */
fun LazyListScope.accountsSection(
    state: TvAccountsState,
    actions: TvAccountActions,
    memory: TvFocusMemory,
    now: Long,
    onDialog: (TvAccountDialog) -> Unit,
) {
    val accounts = state.accounts
    val rows = TvAccountKeys.rows(accounts)
    fun row(key: String, title: String, description: String?, onClick: () -> Unit) = item(key = key) {
        TvOptionRow(
            title = title,
            description = description,
            onClick = onClick,
            role = Role.Button,
            modifier = Modifier.widthIn(max = RowWidth).rememberFocus(memory, key),
        )
    }
    item(key = "acct-header") {
        Column(Modifier.widthIn(max = RowWidth).padding(bottom = 10.dp)) {
            Text("Cuentas", style = TvTheme.type.title, color = OndaraTheme.colors.onBackground)
            Text(
                "Inicia sesión en este televisor para ver tu Inicio y tus playlists. La sesión se guarda cifrada aquí y " +
                    "no se comparte con otros aparatos.",
                style = TvTheme.type.secondary,
                color = OndaraTheme.colors.onMuted,
            )
            if (accounts.sessionsLost) {
                Text(
                    "No se pudieron leer las sesiones guardadas en este televisor. Vuelve a iniciar sesión.",
                    style = TvTheme.type.secondary,
                    color = OndaraTheme.colors.onBackground,
                )
            }
        }
    }
    item(key = "acct-yt-status") { TvInfoRow("YouTube Music", youTubeStatus(accounts), Modifier.widthIn(max = RowWidth)) }
    if (TvAccountKeys.YT_LOGIN in rows) {
        row(TvAccountKeys.YT_LOGIN, "Iniciar sesión en YouTube Music", "Tu Inicio personalizado, tus playlists y tus me gusta.") {
            actions.login(TvLoginService.YOUTUBE)
        }
    }
    if (TvAccountKeys.YT_SWITCH in rows) {
        row(TvAccountKeys.YT_SWITCH, "Cambiar de cuenta", "Elige qué cuenta de YouTube Music usa este televisor.") {
            onDialog(TvAccountDialog.SwitchYouTube)
        }
    }
    if (TvAccountKeys.YT_ADD in rows) {
        row(TvAccountKeys.YT_ADD, "Añadir otra cuenta de YouTube Music", "Queda guardada y pasa a ser la activa.") {
            actions.login(TvLoginService.YOUTUBE)
        }
    }
    if (TvAccountKeys.YT_LOGOUT in rows) {
        row(TvAccountKeys.YT_LOGOUT, "Cerrar sesión de YouTube Music", accounts.activeYouTube?.let { "Se borra la sesión de ${it.name} de este televisor." }) {
            onDialog(TvAccountDialog.SignOutYouTube)
        }
    }
    item(key = "acct-sp-status") { TvInfoRow("Spotify", spotifyStatus(accounts), Modifier.widthIn(max = RowWidth).padding(top = 8.dp)) }
    if (TvAccountKeys.SP_LOGIN in rows) {
        row(TvAccountKeys.SP_LOGIN, "Iniciar sesión en Spotify", "Trae tus playlists de Spotify; suenan desde YouTube Music.") {
            actions.login(TvLoginService.SPOTIFY)
        }
    }
    if (TvAccountKeys.SP_LOGOUT in rows) {
        row(TvAccountKeys.SP_LOGOUT, "Cerrar sesión de Spotify", "Se borran la sesión y las playlists de Spotify de este televisor.") {
            onDialog(TvAccountDialog.SignOutSpotify)
        }
    }
    if (TvAccountKeys.SYNC in rows) {
        row(TvAccountKeys.SYNC, "Sincronizar ahora", syncLine(state, now), actions.syncNow)
    }
}

/** Cambiar de cuenta y confirmar el cierre de sesión (nada se borra sin preguntar). */
@Composable
fun TvAccountDialogs(dialog: TvAccountDialog?, state: TvAccountsState, actions: TvAccountActions, onDismiss: () -> Unit) {
    val accounts = state.accounts
    when (dialog) {
        null -> Unit
        TvAccountDialog.SwitchYouTube -> TvDialog(
            title = "Cambiar de cuenta",
            body = "Ondara usará la cuenta que elijas para tu Inicio y tus playlists en este televisor.",
            // La activa primero: el foco entra en ella y OK no cambia nada.
            actions = accounts.youtube.sortedByDescending { it.id == accounts.activeYouTubeId }.map { account ->
                val label = if (account.id == accounts.activeYouTubeId) "${account.name} (en uso)" else account.name
                TvDialogAction(label) {
                    onDismiss()
                    actions.switchYouTube(account.id)
                }
            } + TvDialogAction("Cancelar", onDismiss),
            onDismiss = onDismiss,
        )
        TvAccountDialog.SignOutYouTube -> TvDialog(
            title = "¿Cerrar sesión de YouTube Music?",
            body = "Se borra la sesión de ${accounts.activeYouTube?.name ?: "esta cuenta"} de este televisor. " +
                "Si era la única, también se quitan de aquí las playlists traídas de YouTube Music. Tu cuenta en YouTube no cambia.",
            actions = listOf(
                TvDialogAction("Cancelar", onDismiss),
                TvDialogAction("Cerrar sesión") {
                    onDismiss()
                    actions.signOutYouTube()
                },
            ),
            onDismiss = onDismiss,
        )
        TvAccountDialog.SignOutSpotify -> TvDialog(
            title = "¿Cerrar sesión de Spotify?",
            body = "Se borran de este televisor la sesión y las playlists traídas de Spotify. Tu cuenta de Spotify no cambia.",
            actions = listOf(
                TvDialogAction("Cancelar", onDismiss),
                TvDialogAction("Cerrar sesión") {
                    onDismiss()
                    actions.signOutSpotify()
                },
            ),
            onDismiss = onDismiss,
        )
    }
}
