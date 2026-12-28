package app.ondara.tv.search

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.MusicItem
import app.ondara.core.tvui.ProvideColumnPivot
import app.ondara.core.tvui.TvBackdrop
import app.ondara.core.tvui.TvCardSize
import app.ondara.core.tvui.TvFocusMemory
import app.ondara.core.tvui.TvIconButton
import app.ondara.core.tvui.TvMessage
import app.ondara.core.tvui.TvSkeletonRow
import app.ondara.core.tvui.TvSpacing
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.focusBorderColor
import app.ondara.core.tvui.rememberFocus
import app.ondara.core.tvui.rememberFocusProgress
import app.ondara.core.tvui.rememberFocusedState
import app.ondara.core.tvui.rememberTvFocusMemory
import app.ondara.core.tvui.tvClickable
import app.ondara.core.tvui.tvFocusFrame
import app.ondara.tv.browse.TvBrowseHost
import app.ondara.tv.browse.TvDetailRoute
import app.ondara.tv.browse.TvDetailViewModel
import app.ondara.tv.browse.TvTileRow
import app.ondara.tv.browse.TvTileShelf
import app.ondara.tv.browse.detailRef
import app.ondara.tv.browse.rememberTvBrowseStack

@Composable
fun TvSearchScreen(
    onContentReady: () -> Unit,
    onMessage: (String) -> Unit,
    viewModel: TvSearchViewModel = hiltViewModel(),
    details: TvDetailViewModel = hiltViewModel(),
) {
    val query = viewModel.query.collectAsStateWithLifecycle()
    val panel by viewModel.panel.collectAsStateWithLifecycle()
    val stack = rememberTvBrowseStack()
    LaunchedEffect(viewModel) { viewModel.messages.collect(onMessage) }
    LaunchedEffect(details) { details.messages.collect(onMessage) }
    val voice = rememberVoiceSearch(viewModel::external, onMessage)
    val actions = remember(viewModel, details, stack, voice) {
        TvSearchActions(
            key = viewModel::key,
            submit = viewModel::submit,
            item = { item ->
                viewModel.opened(item)
                item.detailRef()?.let {
                    details.recordOpened(item)
                    stack.push(it)
                }
            },
            retry = viewModel::retry,
            voice = voice,
        )
    }
    TvBrowseHost(
        stack,
        root = { TvSearchContent(query, panel, actions, onContentReady) },
        detail = { ref, back -> TvDetailRoute(ref, details, open = stack::push, back = back) },
    )
}

/** Acciones de Buscar. Clase estable: pasarla no recompone. [voice] `null` = el televisor no ofrece dictado. */
@Immutable
class TvSearchActions(
    val key: (TvKey) -> Unit = {},
    val submit: (String) -> Unit = {},
    /** Canción o vídeo → suena; álbum, playlist o artista → se abre su detalle. */
    val item: (MusicItem) -> Unit = {},
    val retry: () -> Unit = {},
    val voice: (() -> Unit)? = null,
)

private const val VOICE_KEY = "search/voice"
private const val RETRY_KEY = "search/retry"

/**
 * Buscar sin ViewModel (también lo usan las pruebas). Arriba, el campo y el teclado con las sugerencias (o las
 * búsquedas recientes) a la derecha; debajo, los resultados en filas por tipo. Atrás desde los resultados o las
 * sugerencias vuelve a la última tecla; desde el teclado, a la barra lateral.
 */
@Composable
fun TvSearchContent(query: State<String>, panel: TvSearchPanel, actions: TvSearchActions, onContentReady: () -> Unit) {
    val memory = rememberTvFocusMemory()
    val list = rememberLazyListState()
    val keyboard = remember { TvKeyboardFocus() }
    var inScreen by remember { mutableStateOf(false) }
    var inKeyboard by remember { mutableStateOf(false) }
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(Unit) { onContentReady() }
    BackHandler(enabled = inScreen && !inKeyboard) {
        if (!memory.focus(keyboard.lastId)) memory.focus(TvKeyboard.key(TvKeyboard.first).id)
    }
    TvBackdrop(tint = null) {
        ProvideColumnPivot(0.3f) {
            LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { inScreen = it.hasFocus }
                    // Teclado físico o botones numéricos del mando: lo que nadie usó se escribe en la consulta.
                    .onKeyEvent { event -> typed(event)?.let { currentActions.key(it) } != null }
                    .focusProperties { onEnter = { memory.restore() || memory.focus(keyboard.lastId) } }
                    .focusGroup(),
                contentPadding = PaddingValues(top = TvSpacing.safeVertical, bottom = TvSpacing.safeVertical + 40.dp),
                verticalArrangement = Arrangement.spacedBy(TvSpacing.rowGap),
            ) {
                item(key = "header", contentType = "header") {
                    SearchHeader(query, panel, actions, memory, keyboard, onKeyboardFocus = { inKeyboard = it })
                }
                below(panel, actions, memory)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.below(panel: TvSearchPanel, actions: TvSearchActions, memory: TvFocusMemory) {
    val submitted = panel.submitted
    val results = panel.results
    when {
        submitted != null && results.failed -> item(key = "failed") {
            Centered {
                TvMessage(
                    OndaraIcons.Wave,
                    "No se pudo buscar",
                    "Revisa la conexión del televisor e inténtalo de nuevo.",
                    action = "Reintentar",
                    onAction = actions.retry,
                    actionModifier = Modifier.rememberFocus(memory, RETRY_KEY),
                )
            }
        }
        submitted != null && results.empty -> item(key = "empty") {
            Centered {
                TvMessage(OndaraIcons.Search, "Sin resultados", "No encontramos nada para «$submitted». Prueba con otras palabras o revisa cómo se escribe.")
            }
        }
        submitted != null -> items(results.slots, key = { it.key }, contentType = { it::class }) { slot ->
            when (slot) {
                is TvResultSlot.Ready -> TvTileRow(slot.shelf, memory, onClick = { actions.item(it.item) })
                is TvResultSlot.Pending -> TvSkeletonRow(cardWidth = if (slot.kind.wide) TvCardSize.Wide.width else TvCardSize.Square.width)
            }
        }
        panel.typed.isNotEmpty() && panel.matches.isNotEmpty() -> item(key = "matches") {
            TvTileRow(TvTileShelf("matches", "Coincidencias", panel.matches), memory, onClick = { actions.item(it.item) })
        }
        panel.typed.isEmpty() && panel.recent.isNotEmpty() -> item(key = "recent") {
            TvTileRow(TvTileShelf("recent", "Abiertos hace poco", panel.recent), memory, onClick = { actions.item(it.item) })
        }
    }
}

@Composable
private fun SearchHeader(
    query: State<String>,
    panel: TvSearchPanel,
    actions: TvSearchActions,
    memory: TvFocusMemory,
    keyboard: TvKeyboardFocus,
    onKeyboardFocus: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal)) {
        Column(Modifier.width(KEYBOARD_WIDTH)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TvQueryField(query, Modifier.weight(1f).height(FIELD_HEIGHT))
                val voice = actions.voice
                if (voice != null) {
                    Spacer(Modifier.width(12.dp))
                    TvIconButton(OndaraIcons.Mic, "Buscar por voz", voice, Modifier.rememberFocus(memory, VOICE_KEY))
                }
            }
            Spacer(Modifier.height(18.dp))
            TvKeyboardGrid(memory, keyboard, actions.key, onKeyboardFocus)
        }
        Spacer(Modifier.width(32.dp))
        SidePanel(panel, actions, memory, Modifier.weight(1f))
    }
}

private val FIELD_HEIGHT = 60.dp

/** Sugerencias mientras se escribe; con la consulta vacía, las búsquedas recientes. OK busca ese texto. */
@Composable
private fun SidePanel(panel: TvSearchPanel, actions: TvSearchActions, memory: TvFocusMemory, modifier: Modifier) {
    val colors = OndaraTheme.colors
    val entries = panel.sideList
    Column(modifier.padding(top = 4.dp)) {
        Text(
            if (panel.showingHistory) "Búsquedas recientes" else "Sugerencias",
            style = TvTheme.type.headline,
            color = colors.onBackground,
            maxLines = 1,
        )
        Spacer(Modifier.height(10.dp))
        if (entries.isEmpty()) {
            Text(
                when {
                    !panel.showingHistory -> "Sigue escribiendo o pulsa Buscar."
                    actions.voice != null -> "Escribe con el control o pulsa el micrófono para dictar."
                    else -> "Escribe con el control. Lo que busques aparecerá aquí."
                },
                style = TvTheme.type.body,
                color = colors.onMuted,
            )
        } else {
            Column(
                Modifier.focusRestorer().focusGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                entries.forEach { text ->
                    SideEntry(
                        text,
                        if (panel.showingHistory) OndaraIcons.History else OndaraIcons.Search,
                        onClick = { actions.submit(text) },
                        modifier = Modifier.rememberFocus(memory, "side/$text"),
                    )
                }
            }
        }
    }
}

@Composable
private fun SideEntry(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val idle = colors.surface.copy(alpha = 0f)
    val active = colors.surfaceHigh
    val border = focusBorderColor
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .tvClickable(onClick = onClick, onFocus = { focused = it }, label = text)
            .tvFocusFrame(progress, RoundedCornerShape(12.dp), glow = false, borderColor = border, scale = 1f, border = 2.dp)
            .drawBehind { drawRoundRect(lerp(idle, active, progress.value), cornerRadius = CornerRadius(12.dp.toPx())) }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.onMuted, size = 20.dp)
        Spacer(Modifier.size(12.dp))
        Text(text, style = TvTheme.type.body, color = colors.onBackground, maxLines = 1)
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(start = TvSpacing.contentStart, end = TvSpacing.safeHorizontal), contentAlignment = Alignment.Center) {
        content()
    }
}

/** Tecla física sin usar → tecla del teclado en pantalla. Letras (también Ñ), números, `&'-`, espacio y borrar. */
private fun typed(event: KeyEvent): TvKey? {
    if (event.type != KeyEventType.KeyDown) return null
    return when (event.key) {
        Key.Spacebar -> TvKey.Space
        Key.Backspace -> TvKey.Delete
        else -> {
            val cp = event.utf16CodePoint
            val char = if (cp in 1..Char.MAX_VALUE.code) cp.toChar() else return null
            if (char.isLetterOrDigit() || char in "&'-") TvKey.Char(char.uppercaseChar()) else null
        }
    }
}

/**
 * Dictado con el reconocedor del sistema (`RecognizerIntent`). Devuelve `null` si el televisor no lo ofrece: entonces
 * no se muestra el botón (muchos Fire TV y cajas genéricas no lo tienen). El micrófono lo gestiona el reconocedor.
 */
@Composable
fun rememberVoiceSearch(onText: (String) -> Unit, onMessage: (String) -> Unit): (() -> Unit)? {
    val context = LocalContext.current
    val available = remember(context) { voiceAvailable(context) }
    val currentText by rememberUpdatedState(onText)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(currentText)
        }
    }
    val currentMessage by rememberUpdatedState(onMessage)
    return remember(available, launcher) {
        if (!available) {
            null
        } else {
            {
                try {
                    launcher.launch(voiceIntent())
                } catch (_: ActivityNotFoundException) {
                    currentMessage("La búsqueda por voz no está disponible en este televisor.")
                }
            }
        }
    }
}

private fun voiceIntent() = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Di qué quieres escuchar")
    .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)

private fun voiceAvailable(context: Context): Boolean = runCatching {
    val pm = context.packageManager
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
    val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
    } else {
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    }
    found.isNotEmpty()
}.getOrDefault(false)
