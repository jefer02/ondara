package app.ondara.feature.connect

import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.connect.PhoneConnectState
import app.ondara.core.designsystem.component.ButtonStyle
import app.ondara.core.designsystem.component.GlassSurface
import app.ondara.core.designsystem.component.LocalSnackbar
import app.ondara.core.designsystem.component.OndaraButton
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.lifecycle.compose.LifecycleStartEffect
import app.ondara.core.domain.RemoteSession
import app.ondara.core.domain.RemoteVolume
import app.ondara.core.designsystem.component.OndaraSlider
import app.ondara.core.designsystem.component.OndaraTextField
import app.ondara.core.ui.MenuAction
import app.ondara.core.ui.PlayingBars
import kotlin.math.roundToInt

/**
 * Estado de la interfaz de Ondara Connect en el teléfono: si el selector o «Buscar en el televisor» están abiertos.
 * La app lo crea con [rememberConnectController] y lo usa para el botón de dispositivos y las capas. Ya no hay un
 * reproductor aparte para la TV (decisión 169): el reproductor de siempre muestra lo que suena allí.
 */
@Stable
class ConnectController internal constructor(internal val viewModel: ConnectViewModel) {
    internal var sheetOpen by mutableStateOf(false)
    internal var searchOpen by mutableStateOf(false)

    fun openDevices() {
        sheetOpen = true
    }
}

@Composable
fun rememberConnectController(viewModel: ConnectViewModel = hiltViewModel()): ConnectController = remember(viewModel) { ConnectController(viewModel) }

/**
 * `true` con un televisor conectado en el que no suena nada (o del que aún no llegó el estado): el reproductor de
 * siempre no tiene qué mostrar, así que la app pone [ConnectIdleBar] en lugar del mini-reproductor.
 */
@Composable
fun ConnectController.idleOnTv(): Boolean {
    val session by viewModel.session.collectAsStateWithLifecycle()
    return session.let { it != null && it.player?.current == null }
}

/** Mini barra con la TV conectada y nada sonando allí: «Nada sonando en …» y el icono de dispositivo resaltado. */
@Composable
fun ConnectIdleBar(controller: ConnectController, modifier: Modifier = Modifier) {
    val session by controller.viewModel.session.collectAsStateWithLifecycle()
    val current = session ?: return
    val colors = OndaraTheme.colors
    GlassSurface(
        modifier.fillMaxWidth().height(MINI_HEIGHT)
            .pressable(onClickLabel = "Elegir dispositivo", onClick = controller::openDevices),
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(Modifier.fillMaxSize().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(OndaraIcons.Cast, null, tint = colors.accent, size = 24.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        current.reconnecting -> current.label
                        current.player == null -> "Conectando con ${current.deviceName}…"
                        else -> "Nada sonando en ${current.deviceName}"
                    },
                    style = OndaraTheme.type.bodyStrong,
                    maxLines = 1,
                )
                Text("Busca o toca una canción y sonará allí", style = OndaraTheme.type.caption, color = colors.onMuted, maxLines = 1)
            }
            OndaraIconButton(OndaraIcons.Cast, "${current.label}. Cambiar de dispositivo", controller::openDevices, tint = colors.accent, size = 20.dp)
        }
    }
}

/**
 * Selector, código, «Buscar en el televisor» y el aviso de volumen. Va encima de todo en la raíz de la app.
 * [volumeKeyAt] cambia cada vez que una tecla de volumen movió el de la TV: se enseña «Volumen de …» un momento.
 */
@Composable
fun ConnectOverlays(controller: ConnectController, volumeKeyAt: Long = 0L) {
    val viewModel = controller.viewModel
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { text ->
            if (snackbar != null) snackbar.show(text) else Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
    // Con la app a la vista se recupera la última TV si allí suena algo (decisión 178); en segundo plano, nada.
    LifecycleStartEffect(viewModel) {
        viewModel.onVisible()
        onStopOrDispose { viewModel.onHidden() }
    }
    // Al conectarse se cierra la hoja y se sigue donde se estaba (como Spotify): lo que se toque ya suena en la TV.
    LaunchedEffect(state is PhoneConnectState.Connected) {
        if (state is PhoneConnectState.Connected) controller.sheetOpen = false
    }
    val sessionState by viewModel.session.collectAsStateWithLifecycle()
    val session = sessionState
    LaunchedEffect(session == null) {
        if (session == null) controller.searchOpen = false
    }
    val awaiting = state as? PhoneConnectState.AwaitingCode
    when {
        awaiting != null -> CodeSheet(awaiting, viewModel)
        controller.searchOpen && session != null -> SearchOnTvSheet(session.deviceName, viewModel, onDismiss = { controller.searchOpen = false })
        controller.sheetOpen -> DevicesSheet(
            viewModel,
            state,
            session,
            onSearch = {
                controller.sheetOpen = false
                controller.searchOpen = true
            },
            onDismiss = { controller.sheetOpen = false },
        )
    }
    TvVolumeHud(session, volumeKeyAt)
}

/**
 * Selector como el de Spotify (decisión 176): arriba «Dispositivo actual» (nombre en acento, barras animadas si
 * suena y el volumen de la TV); debajo «Elegir dispositivo» con «Este teléfono» primero y luego los televisores.
 * «Desconectar», «Olvidar» y «Buscar en el televisor» van en el menú de tres puntos de cada fila.
 */
@Composable
private fun DevicesSheet(
    viewModel: ConnectViewModel,
    state: PhoneConnectState,
    session: RemoteSession?,
    onSearch: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tvs by viewModel.tvs.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val context = LocalContext.current
    DisposableEffect(viewModel) {
        viewModel.startDiscovery()
        onDispose { viewModel.stopDiscovery() }
    }
    var waitedLong by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(EMPTY_AFTER_MS)
        waitedLong = true
    }
    var menuFor by remember { mutableStateOf<TvRow?>(null) }
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val current = tvs.firstOrNull { it.connected }
    OndaraSheet(onDismiss) {
        SectionLabel("Dispositivo actual")
        if (session != null) {
            DeviceRow(
                icon = OndaraIcons.Cast,
                title = current?.device?.name ?: session.deviceName,
                subtitle = listOfNotNull(if (session.reconnecting) "Reconectando…" else "Ondara TV", current?.detail).joinToString(" · "),
                active = true,
                playing = session.player?.isPlayingOrBuffering == true && !session.reconnecting,
                onClick = onDismiss,
                onMenu = current?.let { row -> { menuFor = row } },
            )
            session.volume?.let { volume -> TvVolumeSlider(session.deviceName, volume, viewModel::setVolume) }
        } else {
            DeviceRow(
                icon = OndaraIcons.Headphones,
                title = "Este teléfono",
                subtitle = "Toca para elegir Bluetooth u otra salida",
                active = true,
                playing = false,
                onClick = {
                    openAudioOutput(context)
                    onDismiss()
                },
            )
        }
        Spacer(Modifier.height(spacing.md))
        SectionLabel("Elegir dispositivo")
        if (session != null) {
            DeviceRow(
                icon = OndaraIcons.Headphones,
                title = "Este teléfono",
                subtitle = "Escuchar en este teléfono",
                active = false,
                onClick = {
                    viewModel.takeBack()
                    onDismiss()
                },
            )
        }
        (state as? PhoneConnectState.Failed)?.let { failed -> FailureCard(failed, viewModel) }
        val others = tvs.filterNot { it.connected }
        others.forEach { row ->
            DeviceRow(
                icon = OndaraIcons.Cast,
                title = row.device.name,
                subtitle = listOfNotNull(
                    when {
                        row.connecting -> "Conectando…"
                        row.device.paired -> "Emparejado"
                        else -> "Nuevo · pide código"
                    },
                    row.detail,
                ).joinToString(" · "),
                active = false,
                onClick = { viewModel.choose(row) },
                onMenu = if (row.device.paired) ({ menuFor = row }) else null,
            )
        }
        when {
            others.isNotEmpty() -> Unit
            searching && !waitedLong -> repeat(2) {
                Skeleton(Modifier.padding(horizontal = spacing.screen, vertical = spacing.xs).fillMaxWidth().height(52.dp))
            }
            else -> Text(
                if (session != null) {
                    "No hay más televisores con Ondara TV en esta red Wi-Fi."
                } else {
                    "No encontramos ningún televisor. Abre Ondara TV en el televisor y conecta los dos a la misma red Wi-Fi."
                },
                Modifier.padding(horizontal = spacing.screen, vertical = spacing.md),
                style = OndaraTheme.type.body,
                color = colors.onMuted,
            )
        }
        Spacer(Modifier.height(spacing.lg))
    }
    menuFor?.let { row ->
        DeviceMenu(
            row,
            onSearch = if (row.connected) onSearch else null,
            onDisconnect = if (row.connected) ({ viewModel.disconnect() }) else null,
            onForget = if (row.device.paired) ({ viewModel.forget(row.device) }) else null,
            onDismiss = { menuFor = null },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    val spacing = OndaraTheme.spacing
    Text(
        text,
        Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm),
        style = OndaraTheme.type.label,
        color = OndaraTheme.colors.onMuted,
    )
}

/** Menú de tres puntos de un televisor: lo que no es el gesto principal de la fila. */
@Composable
private fun DeviceMenu(
    row: TvRow,
    onSearch: (() -> Unit)?,
    onDisconnect: (() -> Unit)?,
    onForget: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    OndaraSheet(onDismiss, title = row.device.name) {
        onSearch?.let { search ->
            MenuAction(OndaraIcons.Search, "Buscar en el televisor", {
                onDismiss()
                search()
            })
        }
        onDisconnect?.let { disconnect ->
            // Suelta la TV sin pararla; para seguir aquí está «Este teléfono».
            MenuAction(OndaraIcons.Close, "Desconectar", {
                onDismiss()
                disconnect()
            })
        }
        onForget?.let { forget ->
            MenuAction(OndaraIcons.Delete, "Olvidar este televisor", {
                onDismiss()
                forget()
            })
        }
        Spacer(Modifier.height(OndaraTheme.spacing.lg))
    }
}

/** Volumen de la TV (solo si la TV deja cambiarlo; con volumen fijo no se enseña). */
@Composable
private fun TvVolumeSlider(tvName: String, volume: RemoteVolume, onVolume: (Int) -> Unit) {
    val spacing = OndaraTheme.spacing
    Row(Modifier.fillMaxWidth().padding(horizontal = spacing.screen, vertical = spacing.xs), verticalAlignment = Alignment.CenterVertically) {
        OndaraIconButton(OndaraIcons.Speaker, "Bajar el volumen de $tvName", { onVolume(volume.level - 1) }, enabled = volume.level > 0, size = 20.dp)
        OndaraSlider(
            value = if (volume.max > 0) volume.level.toFloat() / volume.max else 0f,
            onSeek = { onVolume((it * volume.max).roundToInt()) },
            modifier = Modifier.weight(1f),
            description = "Volumen de $tvName",
        )
        OndaraIconButton(OndaraIcons.Add, "Subir el volumen de $tvName", { onVolume(volume.level + 1) }, enabled = volume.level < volume.max, size = 20.dp)
    }
}

/** «Volumen de …» un momento tras cada tecla de volumen (las teclas mueven el de la TV durante la sesión). */
@Composable
private fun TvVolumeHud(session: RemoteSession?, volumeKeyAt: Long) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(volumeKeyAt) {
        if (volumeKeyAt == 0L) return@LaunchedEffect
        visible = true
        delay(VOLUME_HUD_MS)
        visible = false
    }
    val volume = session?.volume
    if (!visible || volume == null) return
    val colors = OndaraTheme.colors
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 12.dp), contentAlignment = Alignment.TopCenter) {
        GlassSurface(Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(horizontal = 24.dp), shape = RoundedCornerShape(18.dp)) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(OndaraIcons.Cast, null, tint = colors.accent, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Volumen de ${session.deviceName}", Modifier.weight(1f), style = OndaraTheme.type.caption, maxLines = 1)
                    Text("${volume.level}", style = OndaraTheme.type.caption, color = colors.onMuted)
                }
                Spacer(Modifier.height(8.dp))
                val played = colors.accent
                val rest = colors.onMuted.copy(alpha = 0.25f)
                Canvas(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))) {
                    drawRect(rest)
                    if (volume.max > 0) drawRect(played, size = Size(size.width * volume.level / volume.max, size.height))
                }
            }
        }
    }
}

/** Escribe en Buscar del televisor (lo que se busca en el teléfono ya suena allí; esto es para la pantalla grande). */
@Composable
private fun SearchOnTvSheet(tvName: String, viewModel: ConnectViewModel, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun send() {
        if (viewModel.searchOnTv(text)) onDismiss()
    }
    OndaraSheet(onDismiss, title = "Buscar en $tvName", scrollContent = false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen)) {
            OndaraTextField(
                value = text,
                onValueChange = { text = it.take(SEARCH_MAX) },
                modifier = Modifier.focusRequester(focus),
                placeholder = "Qué buscar en el televisor",
                leading = OndaraIcons.Search,
                imeAction = ImeAction.Search,
                onImeAction = ::send,
                trailing = { if (text.isNotBlank()) OndaraIconButton(OndaraIcons.ChevronRight, "Enviar al televisor", ::send) },
            )
            Spacer(Modifier.height(OndaraTheme.spacing.xl))
        }
    }
}

@Composable
private fun FailureCard(failed: PhoneConnectState.Failed, viewModel: ConnectViewModel) {
    val spacing = OndaraTheme.spacing
    Column(
        Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm).fillMaxWidth()
            .clip(OndaraTheme.shapes.medium)
            .padding(vertical = spacing.sm),
    ) {
        Text(failed.message, style = OndaraTheme.type.body, color = OndaraTheme.colors.onBackground)
        Spacer(Modifier.height(spacing.sm))
        Row(horizontalArrangement = Arrangement.spacedBy(spacing.sm)) {
            if (failed.canPair) OndaraButton("Emparejar de nuevo", { viewModel.repair(failed.tv) })
            OndaraButton("Cerrar", viewModel::dismissFailure, style = ButtonStyle.TONAL)
        }
    }
}

@Composable
private fun DeviceRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
    playing: Boolean = false,
    onMenu: (() -> Unit)? = null,
) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    Row(
        Modifier.fillMaxWidth()
            .pressable(haptic = true, onClick = onClick)
            .padding(start = spacing.screen, end = if (onMenu != null) spacing.xs else spacing.screen, top = spacing.md, bottom = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (active) colors.accent else colors.onBackground, size = 26.dp)
        Spacer(Modifier.width(spacing.lg))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (playing) {
                    PlayingBars(Modifier.size(14.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(title, style = OndaraTheme.type.bodyStrong, color = if (active) colors.accent else colors.onBackground, maxLines = 1)
            }
            Text(subtitle, style = OndaraTheme.type.caption, color = colors.onMuted, maxLines = 2)
        }
        onMenu?.let { OndaraIconButton(OndaraIcons.More, "Más opciones de $title", it, size = 20.dp) }
    }
}

/** El usuario escribe el código que muestra la TV; con 6 dígitos se envía solo. */
@Composable
private fun CodeSheet(state: PhoneConnectState.AwaitingCode, viewModel: ConnectViewModel) {
    var code by remember(state.tv.id, state.expiresAtMs) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    OndaraSheet(viewModel::cancel, title = "Código del televisor", scrollContent = false) {
        Column(Modifier.fillMaxWidth().padding(horizontal = spacing.screen), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "Escribe el código de 6 dígitos que aparece en ${state.tv.name}.",
                style = OndaraTheme.type.body,
                color = colors.onMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(spacing.xl))
            BasicTextField(
                value = code,
                onValueChange = { input ->
                    val digits = input.filter(Char::isDigit).take(CODE_LENGTH)
                    code = digits
                    if (digits.length == CODE_LENGTH && !state.sending) viewModel.submitCode(digits)
                },
                enabled = !state.sending,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (code.length == CODE_LENGTH) viewModel.submitCode(code) }),
                textStyle = TextStyle(
                    fontSize = 40.sp,
                    letterSpacing = 12.sp,
                    textAlign = TextAlign.Center,
                    color = colors.onBackground,
                    fontFeatureSettings = "tnum",
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth().focusRequester(focus)
                    .semantics { contentDescription = "Código de emparejamiento" },
                decorationBox = { field ->
                    Box(
                        Modifier.fillMaxWidth().clip(OndaraTheme.shapes.control).padding(vertical = spacing.md),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (code.isEmpty()) Text("······", style = TextStyle(fontSize = 40.sp, letterSpacing = 12.sp), color = colors.onMuted)
                        field()
                    }
                },
            )
            Spacer(Modifier.height(spacing.md))
            Text(
                if (state.sending) "Comprobando…" else "El código cambia en cada intento y caduca en dos minutos.",
                style = OndaraTheme.type.caption,
                color = colors.onMuted,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(spacing.xl))
            OndaraButton("Cancelar", viewModel::cancel, style = ButtonStyle.TONAL)
            Spacer(Modifier.height(spacing.xl))
        }
    }
}

internal fun openAudioOutput(context: Context) {
    val actions = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) add("android.settings.MEDIA_ROUTE")
        add("android.settings.panel.action.MEDIA_OUTPUT")
        add("com.android.settings.panel.action.MEDIA_OUTPUT")
    }
    for (action in actions) {
        try {
            context.startActivity(Intent(action).putExtra("package_name", context.packageName))
            return
        } catch (_: Exception) { /* Prueba el siguiente panel del sistema. */ }
    }
    Toast.makeText(context, "No hay selector de salida de audio disponible", Toast.LENGTH_SHORT).show()
}

private val MINI_HEIGHT = 56.dp
private const val CODE_LENGTH = 6
private const val EMPTY_AFTER_MS = 6_000L
private const val VOLUME_HUD_MS = 1_500L
private const val SEARCH_MAX = 120
