package app.ondara.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.LocalSnackbar
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraChip
import app.ondara.core.designsystem.component.OndaraDialog
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.designsystem.component.ScreenScaffold
import app.ondara.core.designsystem.component.SettingRow
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.provider.PlainPasswordOverHttpException
import app.ondara.core.domain.provider.ServerRepository
import app.ondara.core.model.ServerConfig
import app.ondara.core.model.ServerKind
import app.ondara.core.ui.CollectEffects
import app.ondara.core.ui.MviViewModel
import app.ondara.core.ui.Nav
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

data class ServersUiState(
    val servers: List<ServerConfig> = emptyList(),
    /** Id del servidor que se está probando/guardando ("" = el formulario nuevo). */
    val busy: String? = null,
    val formError: String? = null,
    /** Aviso pendiente antes de guardar un servidor sin cifrar. */
    val confirm: InsecureConfirm? = null,
)

/** Avisos de conexión sin cifrar: primero al guardar un `http://`; después, si además pediría la contraseña tal cual. */
sealed interface InsecureConfirm {
    val config: ServerConfig
    val secret: String?

    data class Cleartext(override val config: ServerConfig, override val secret: String?) : InsecureConfirm
    data class PlainPassword(override val config: ServerConfig, override val secret: String?) : InsecureConfirm
}

sealed interface ServersEvent {
    data class Save(val config: ServerConfig, val secret: String?) : ServersEvent
    data class Remove(val id: String) : ServersEvent
    data class Toggle(val id: String, val enabled: Boolean) : ServersEvent
    data class Test(val id: String) : ServersEvent
    data object ClearError : ServersEvent
    data object AcceptInsecure : ServersEvent
    data object CancelInsecure : ServersEvent
}

sealed interface ServersEffect {
    data class Message(val text: String) : ServersEffect
    data object Saved : ServersEffect
}

@HiltViewModel
class ServersViewModel @Inject constructor(private val repository: ServerRepository) :
    MviViewModel<ServersUiState, ServersEvent, ServersEffect>(ServersUiState()) {

    init {
        viewModelScope.launch { repository.servers.collect { list -> setState { copy(servers = list) } } }
    }

    override fun onEvent(event: ServersEvent) {
        when (event) {
            is ServersEvent.Save -> save(event.config, event.secret)
            is ServersEvent.Remove -> viewModelScope.launch {
                runCatching { repository.remove(event.id) }
                    .onSuccess { emit(ServersEffect.Message("Servidor eliminado")) }
                    .onFailure { emit(ServersEffect.Message(it.message ?: "No se pudo eliminar el servidor")) }
            }
            is ServersEvent.Toggle -> viewModelScope.launch { repository.setEnabled(event.id, event.enabled) }
            is ServersEvent.Test -> test(event.id)
            ServersEvent.ClearError -> setState { copy(formError = null) }
            ServersEvent.AcceptInsecure -> state.value.confirm?.let { pending ->
                setState { copy(confirm = null) }
                when (pending) {
                    is InsecureConfirm.Cleartext -> save(pending.config, pending.secret, cleartextAccepted = true)
                    is InsecureConfirm.PlainPassword ->
                        save(pending.config.copy(plainPasswordOverHttp = true), pending.secret, cleartextAccepted = true)
                }
            }
            ServersEvent.CancelInsecure -> setState { copy(confirm = null) }
        }
    }

    private fun save(config: ServerConfig, secret: String?, cleartextAccepted: Boolean = false) = viewModelScope.launch {
        validate(config, secret)?.let { setState { copy(formError = it) }; return@launch }
        val previous = state.value.servers.firstOrNull { it.id == config.id }?.baseUrl
        if (!cleartextAccepted && needsCleartextWarning(config.baseUrl, previous)) {
            setState { copy(confirm = InsecureConfirm.Cleartext(config, secret), formError = null) }
            return@launch
        }
        setState { copy(busy = config.id, formError = null) }
        repository.save(config, secret?.takeIf(String::isNotEmpty))
            .onSuccess { emit(ServersEffect.Message("Conectado: $it")); emit(ServersEffect.Saved) }
            .onFailure { error ->
                if (error is PlainPasswordOverHttpException) setState { copy(confirm = InsecureConfirm.PlainPassword(config, secret)) }
                else setState { copy(formError = error.message ?: "No se pudo conectar") }
            }
        setState { copy(busy = null) }
    }

    private fun test(id: String) = viewModelScope.launch {
        setState { copy(busy = id) }
        repository.test(id)
            .onSuccess { emit(ServersEffect.Message("Conexión correcta: $it")) }
            .onFailure { emit(ServersEffect.Message(it.message ?: "No se pudo conectar")) }
        setState { copy(busy = null) }
    }

    companion object {
        /** Validación local antes de tocar la red. O(1). */
        fun validate(config: ServerConfig, secret: String?): String? = when {
            config.name.isBlank() -> "Ponle un nombre"
            config.baseUrl.isBlank() -> "Falta la dirección del servidor"
            config.kind != ServerKind.ADDON && config.username.isBlank() -> "Falta el usuario"
            config.kind != ServerKind.ADDON && config.id.isBlank() && secret.isNullOrEmpty() -> "Falta la contraseña"
            else -> null
        }

        /** Hay que avisar si la dirección es `http://` y no es la misma que ya se aceptó al guardarlo. O(l). */
        fun needsCleartextWarning(url: String, previous: String?): Boolean =
            isCleartext(url) && (previous == null || !isCleartext(previous) || !sameAddress(url, previous))

        private fun sameAddress(a: String, b: String) = a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)
    }
}

/** `true` si [url] usa `http://` (sin esquema, Ondara usa `https://`). O(1). */
internal fun isCleartext(url: String): Boolean = url.trim().startsWith("http://", ignoreCase = true)

internal const val CLEARTEXT_WARNING = "La conexión con este servidor no está cifrada (http://). Quien comparta tu red " +
    "puede ver lo que escuchas y copiar el acceso al servidor. Úsalo solo en una red de confianza, como la de tu casa."

private const val PLAIN_PASSWORD_WARNING = "Además, este servidor no admite el inicio de sesión con token: Ondara tendría " +
    "que enviar tu contraseña tal cual en cada petición, sin cifrar. Cualquiera en la red podría leerla. Si puedes, " +
    "activa HTTPS en el servidor o usa una contraseña que no uses en ningún otro sitio."

@Composable
fun ServersScreen(onNavigate: (Nav) -> Unit, modifier: Modifier = Modifier, viewModel: ServersViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    var editing by remember { mutableStateOf<ServerConfig?>(null) }
    CollectEffects(viewModel.effects) { effect ->
        when (effect) {
            is ServersEffect.Message -> snackbar?.show(effect.text)
            ServersEffect.Saved -> editing = null
        }
    }
    ServersContent(state, viewModel::onEvent, onBack = { onNavigate(Nav.Back) }, onEdit = { editing = it }, modifier)
    editing?.let { config ->
        ServerForm(config, state, viewModel::onEvent) { editing = null; viewModel.onEvent(ServersEvent.ClearError) }
    }
    when (state.confirm) {
        null -> Unit
        is InsecureConfirm.Cleartext -> OndaraDialog(
            "Conexión sin cifrar", { viewModel.onEvent(ServersEvent.CancelInsecure) }, "Conectar sin cifrar",
            { viewModel.onEvent(ServersEvent.AcceptInsecure) }, text = CLEARTEXT_WARNING,
        )
        is InsecureConfirm.PlainPassword -> OndaraDialog(
            "¿Enviar la contraseña sin cifrar?", { viewModel.onEvent(ServersEvent.CancelInsecure) }, "Enviar sin cifrar",
            { viewModel.onEvent(ServersEvent.AcceptInsecure) }, text = PLAIN_PASSWORD_WARNING,
        )
    }
}

@Composable
internal fun ServersContent(
    state: ServersUiState,
    onEvent: (ServersEvent) -> Unit,
    onBack: () -> Unit,
    onEdit: (ServerConfig) -> Unit,
    modifier: Modifier = Modifier,
) {
    ScreenScaffold("Servidores", modifier, onBack = onBack, subtitle = "Tu música sin pérdida desde servidores propios") {
        item(key = "intro", contentType = "text") {
            Text(
                "Conecta Navidrome, Jellyfin, Gonic, Airsonic, Ampache u otro servidor compatible con Subsonic/OpenSubsonic. " +
                    "Con la calidad «Lossless» se reproduce el archivo original (FLAC/ALAC) sin transcodificar. " +
                    "Las contraseñas se guardan cifradas en este dispositivo.",
                style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted,
                modifier = Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
            )
        }
        state.servers.forEach { server ->
            item(key = "server-${server.id}", contentType = "setting") {
                SettingRow(
                    server.name,
                    subtitle = listOfNotNull(kindLabel(server.kind), server.serverVersion, server.baseUrl).joinToString(" · "),
                    icon = if (server.kind == ServerKind.ADDON) OndaraIcons.Wave else OndaraIcons.Library,
                    onClick = { onEdit(server) },
                ) {
                    if (state.busy == server.id) Skeleton(Modifier.height(OndaraTheme.spacing.lg).width(OndaraTheme.spacing.xxl))
                    else OndaraSwitch(server.enabled, { onEvent(ServersEvent.Toggle(server.id, it)) })
                }
            }
        }
        item(key = "add", contentType = "actions") {
            Row(Modifier.fillMaxWidth().padding(OndaraTheme.spacing.screen), horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                OndaraButton("Añadir servidor", { onEdit(ServerConfig("", ServerKind.SUBSONIC, "", "")) }, icon = OndaraIcons.Add)
                OndaraButton("Añadir extensión", { onEdit(ServerConfig("", ServerKind.ADDON, "", "")) }, style = ButtonStyle.TONAL)
            }
        }
        item(key = "addon-note", contentType = "text") {
            Text(
                "Las extensiones son servicios web de terceros (protocolo manifest/search/stream). Ondara no incluye ninguna, " +
                    "no ejecuta su código y solo reproduce las URLs de audio que devuelven. Usa solo servicios a cuyo contenido tengas derecho.",
                style = OndaraTheme.type.caption, color = OndaraTheme.colors.onMuted,
                modifier = Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
            )
        }
    }
}

@Composable
private fun ServerForm(initial: ServerConfig, state: ServersUiState, onEvent: (ServersEvent) -> Unit, onDismiss: () -> Unit) {
    var kind by remember { mutableStateOf(initial.kind) }
    var name by remember { mutableStateOf(initial.name) }
    var url by remember { mutableStateOf(initial.baseUrl) }
    var user by remember { mutableStateOf(initial.username) }
    var secret by remember { mutableStateOf("") }
    val isNew = initial.id.isBlank()
    OndaraSheet(onDismiss, title = if (isNew) "Nuevo servidor" else initial.name) {
        Column(Modifier.padding(horizontal = OndaraTheme.spacing.lg), verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
            if (initial.kind != ServerKind.ADDON) {
                Row(horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                    OndaraChip("Subsonic / Navidrome", kind == ServerKind.SUBSONIC, { kind = ServerKind.SUBSONIC })
                    OndaraChip("Jellyfin", kind == ServerKind.JELLYFIN, { kind = ServerKind.JELLYFIN })
                }
            }
            OndaraTextField(name, { name = it }, Modifier.fillMaxWidth(), placeholder = "Nombre (p. ej. Mi Navidrome)")
            OndaraTextField(url, { url = it }, Modifier.fillMaxWidth(), placeholder = if (kind == ServerKind.ADDON) "https://extension.ejemplo/manifest.json" else "https://musica.ejemplo:4533")
            if (kind != ServerKind.ADDON) OndaraTextField(user, { user = it }, Modifier.fillMaxWidth(), placeholder = "Usuario")
            OndaraTextField(
                secret, { secret = it }, Modifier.fillMaxWidth(), password = true,
                placeholder = when {
                    kind == ServerKind.ADDON -> "Token (opcional)"
                    !isNew -> "Contraseña (vacío = sin cambios)"
                    kind == ServerKind.JELLYFIN -> "Contraseña o token:<API key>"
                    else -> "Contraseña"
                },
            )
            state.formError?.let { Text(it, style = OndaraTheme.type.caption, color = OndaraTheme.colors.error) }
            Row(horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm)) {
                val busy = state.busy == initial.id
                OndaraButton(if (busy) "Probando…" else "Probar y guardar", {
                    onEvent(ServersEvent.Save(initial.copy(kind = kind, name = name.trim(), baseUrl = url.trim(), username = user.trim()), secret.takeIf(String::isNotEmpty)))
                }, enabled = !busy)
                if (!isNew) {
                    OndaraButton("Probar", { onEvent(ServersEvent.Test(initial.id)) }, style = ButtonStyle.TONAL, enabled = !busy)
                    OndaraButton("Eliminar", { onEvent(ServersEvent.Remove(initial.id)); onDismiss() }, style = ButtonStyle.TONAL)
                }
            }
            Spacer(Modifier.height(OndaraTheme.spacing.lg))
        }
    }
}

internal fun kindLabel(kind: ServerKind) = when (kind) {
    ServerKind.SUBSONIC -> "Subsonic"
    ServerKind.JELLYFIN -> "Jellyfin"
    ServerKind.ADDON -> "Extensión"
}
