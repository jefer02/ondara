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
import androidx.compose.runtime.mutableLongStateOf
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
import app.ondara.connect.RemoteTv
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
import app.ondara.core.ui.Artwork
import kotlinx.coroutines.delay

/**
 * Estado de la interfaz de Ondara Connect en el teléfono: si el selector o el mando están abiertos. La app lo crea
 * con [rememberConnectController] y lo usa para el botón de dispositivos, la mini barra y las capas.
 */
@Stable
class ConnectController internal constructor(internal val viewModel: ConnectViewModel) {
    internal var sheetOpen by mutableStateOf(false)
    internal var remoteOpen by mutableStateOf(false)

    fun openDevices() {
        sheetOpen = true
    }

    fun openRemote() {
        remoteOpen = true
    }
}

@Composable
fun rememberConnectController(viewModel: ConnectViewModel = hiltViewModel()): ConnectController = remember(viewModel) { ConnectController(viewModel) }

/**
 * `true` mientras la música va al televisor (conectado, o reconectando tras un corte): la app cambia su
 * mini-reproductor por [ConnectMiniBar] y su reproductor completo por el del televisor ([ConnectRemoteScreen]).
 */
@Composable
fun ConnectController.isConnected(): Boolean {
    val nowPlaying by viewModel.nowPlaying.collectAsStateWithLifecycle()
    return nowPlaying != null
}

/**
 * Mini barra mientras la música suena en la TV: portada y título de lo que suena allí, «Sonando en …» con el icono
 * de dispositivo resaltado, play/pausa del televisor y el progreso en vivo. Tocarla abre el reproductor del
 * televisor. Misma altura que el mini-reproductor normal para no mover las listas.
 */
@Composable
fun ConnectMiniBar(controller: ConnectController, modifier: Modifier = Modifier) {
    val nowPlaying by controller.viewModel.nowPlaying.collectAsStateWithLifecycle()
    val current = nowPlaying ?: return
    val tv = current.tv
    val track = current.track
    val colors = OndaraTheme.colors
    GlassSurface(
        modifier.fillMaxWidth().height(MINI_HEIGHT)
            .pressable(onClickLabel = "Abrir el reproductor del televisor", onClick = controller::openRemote),
        shape = RoundedCornerShape(18.dp),
    ) {
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize().padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Artwork(track?.artworkUrl, Modifier.size(42.dp), shape = RoundedCornerShape(6.dp), sizePx = 240, contentDescription = null)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        track?.title?.ifBlank { null } ?: if (current.received) "Nada sonando" else "Conectando con ${tv.name}…",
                        style = OndaraTheme.type.bodyStrong,
                        maxLines = 1,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(OndaraIcons.Cast, null, tint = colors.accent, size = 14.dp)
                        Spacer(Modifier.width(4.dp))
                        Text(current.label, style = OndaraTheme.type.caption, color = colors.accent, maxLines = 1)
                    }
                }
                OndaraIconButton(OndaraIcons.Cast, "${current.label}. Cambiar de dispositivo", controller::openDevices, tint = colors.accent, size = 20.dp)
                val playing = current.playing
                OndaraIconButton(
                    if (playing) OndaraIcons.Pause else OndaraIcons.Play,
                    if (playing) "Pausar en ${tv.name}" else "Reproducir en ${tv.name}",
                    { if (playing) controller.viewModel.pause() else controller.viewModel.play() },
                    enabled = track != null && !current.reconnecting,
                    haptic = true,
                )
            }
            if (track != null) RemoteProgress(current.remote, Modifier.align(Alignment.BottomCenter).padding(horizontal = 14.dp))
        }
    }
}

/** Progreso en vivo (extrapolado entre avisos de la TV). Solo se redibuja la línea, no la barra entera. */
@Composable
private fun RemoteProgress(remote: RemoteTv?, modifier: Modifier = Modifier) {
    val position = rememberRemotePosition(remote)
    val duration = remote?.state?.durationMs ?: 0
    val played = OndaraTheme.colors.accent
    val rest = OndaraTheme.colors.onMuted.copy(alpha = 0.25f)
    Canvas(modifier.fillMaxWidth().height(2.dp)) {
        drawRect(rest)
        if (duration > 0) drawRect(played, size = Size(size.width * (position().toFloat() / duration).coerceIn(0f, 1f), size.height))
    }
}

/** Selector, código y mando. Va encima de todo en la raíz de la app. */
@Composable
fun ConnectOverlays(controller: ConnectController) {
    val viewModel = controller.viewModel
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val context = LocalContext.current
    LaunchedEffect(viewModel) {
        viewModel.notices.collect { text ->
            if (snackbar != null) snackbar.show(text) else Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
    val nowPlaying by viewModel.nowPlaying.collectAsStateWithLifecycle()
    // Al conectarse se cierra la hoja y se sigue donde se estaba (como Spotify): lo que se toque ya suena en la TV.
    // La app abre el reproductor del televisor si se eligió desde el reproductor completo. Al soltarla se cierra.
    LaunchedEffect(state is PhoneConnectState.Connected) {
        if (state is PhoneConnectState.Connected) controller.sheetOpen = false
    }
    LaunchedEffect(nowPlaying == null) {
        if (nowPlaying == null) controller.remoteOpen = false
    }
    nowPlaying?.let { current ->
        if (controller.remoteOpen) {
            ConnectRemoteScreen(viewModel, current, onClose = { controller.remoteOpen = false }, onDevices = controller::openDevices)
        }
    }
    val awaiting = state as? PhoneConnectState.AwaitingCode
    when {
        awaiting != null -> CodeSheet(awaiting, viewModel)
        controller.sheetOpen -> DevicesSheet(viewModel, state, onDismiss = { controller.sheetOpen = false })
    }
}

@Composable
private fun DevicesSheet(viewModel: ConnectViewModel, state: PhoneConnectState, onDismiss: () -> Unit) {
    val tvs by viewModel.tvs.collectAsStateWithLifecycle()
    val searching by viewModel.searching.collectAsStateWithLifecycle()
    val hasQueue by viewModel.phoneHasQueue.collectAsStateWithLifecycle()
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
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    val connectedTv = (state as? PhoneConnectState.Connected)?.tv ?: (state as? PhoneConnectState.Connecting)?.takeIf { it.reconnecting }?.tv
    OndaraSheet(onDismiss, title = "Conectar a un dispositivo") {
        DeviceRow(
            icon = OndaraIcons.Headphones,
            title = "Este teléfono",
            subtitle = if (connectedTv == null) "Sonando aquí · toca para elegir Bluetooth u otra salida" else "Volver a escuchar aquí",
            active = connectedTv == null,
            onClick = {
                if (connectedTv != null) viewModel.disconnect() else openAudioOutput(context)
                onDismiss()
            },
        )
        Spacer(Modifier.height(spacing.md))
        Text(
            "Televisores con Ondara TV",
            Modifier.padding(horizontal = spacing.screen, vertical = spacing.sm),
            style = OndaraTheme.type.label,
            color = colors.onMuted,
        )
        (state as? PhoneConnectState.Failed)?.let { failed -> FailureCard(failed, viewModel) }
        tvs.forEach { row ->
            DeviceRow(
                icon = OndaraIcons.Cast,
                title = row.device.name,
                subtitle = when {
                    row.connected -> "Conectado"
                    row.connecting -> "Conectando…"
                    row.device.paired && hasQueue -> "Toca para pasar lo que suena a este televisor"
                    row.device.paired -> "Emparejado · toca para escuchar allí"
                    else -> "Nuevo · se pedirá un código que aparece en el televisor"
                },
                active = row.connected,
                onClick = { if (row.connected) onDismiss() else viewModel.choose(row) },
                onLongClickLabel = if (row.device.paired) "Olvidar este televisor" else null,
                onLongClick = if (row.device.paired) ({ viewModel.forget(row.device) }) else null,
            )
        }
        when {
            tvs.isNotEmpty() -> Unit
            searching && !waitedLong -> repeat(2) {
                Skeleton(Modifier.padding(horizontal = spacing.screen, vertical = spacing.xs).fillMaxWidth().height(52.dp))
            }
            else -> Text(
                "No encontramos ningún televisor. Abre Ondara TV en el televisor y conecta los dos a la misma red Wi-Fi.",
                Modifier.padding(horizontal = spacing.screen, vertical = spacing.md),
                style = OndaraTheme.type.body,
                color = colors.onMuted,
            )
        }
        Spacer(Modifier.height(spacing.lg))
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
    onLongClickLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = OndaraTheme.colors
    val spacing = OndaraTheme.spacing
    Row(
        Modifier.fillMaxWidth()
            .pressable(haptic = true, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = spacing.screen, vertical = spacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (active) colors.accent else colors.onBackground, size = 26.dp)
        Spacer(Modifier.width(spacing.lg))
        Column(Modifier.weight(1f)) {
            Text(title, style = OndaraTheme.type.bodyStrong, color = if (active) colors.accent else colors.onBackground, maxLines = 1)
            Text(subtitle, style = OndaraTheme.type.caption, color = colors.onMuted, maxLines = 2)
        }
        if (active) Icon(OndaraIcons.Check, null, tint = colors.accent, size = 20.dp)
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

/** Posición extrapolada entre los avisos de la TV (1 por segundo). Solo se recompone quien la lee. */
@Composable
internal fun rememberRemotePosition(remote: RemoteTv?): () -> Long {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(remote?.state?.playing, remote?.positionAtMs) {
        while (remote?.state?.playing == true) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(POSITION_TICK_MS)
        }
        now = android.os.SystemClock.elapsedRealtime()
    }
    return { remote?.positionNow(now) ?: 0L }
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
private const val POSITION_TICK_MS = 500L
