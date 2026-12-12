// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/setup/onboarding/TutorialPages.kt (TutorialPage, TutorialStage, TutorialNote, SwipeGlyph,
// tiempos de las notas y marco de teléfono). Aquí el reproductor del marco es el real (OndaraPlayerLayout) con
// canciones de demostración y portadas generadas por Ondara: no se usa ninguna imagen de Mochy.
package app.ondara.feature.player

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.ArtistRef
import app.ondara.core.model.AudioQualityInfo
import app.ondara.core.model.PlayerState
import app.ondara.core.model.Song
import app.ondara.core.model.UserSettings
import app.ondara.core.ui.Nav
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext

/** Tareas del tutorial: cada una corresponde a un gesto real del reproductor (inventario de `tema-reproductor`). */
enum class TutorialTask { HOLD_COVER, SWIPE_COVER, OPEN_LYRICS, CLOSE_LYRICS, TAP_CHEVRON, TAP_CODEC }

const val TUTORIAL_PAGES = 3

/** 1/3 editor del reproductor, 2/3 gestos del reproductor, 3/3 menú del reproductor. */
fun tutorialTasks(page: Int): List<TutorialTask> = when (page) {
    0 -> listOf(TutorialTask.HOLD_COVER)
    1 -> listOf(TutorialTask.SWIPE_COVER, TutorialTask.OPEN_LYRICS, TutorialTask.CLOSE_LYRICS)
    else -> listOf(TutorialTask.TAP_CHEVRON, TutorialTask.TAP_CODEC)
}

/** Qué tarea completa cada señal del reproductor real. Evento, destino o panel: `null` si no completa ninguna. */
internal fun tutorialSignal(event: PlayerEvent? = null, nav: Nav? = null, panel: String? = null, previousPanel: String = ""): TutorialTask? = when {
    nav == Nav.PlayerSettings -> TutorialTask.HOLD_COVER
    nav == Nav.SignalPath -> TutorialTask.TAP_CODEC
    event == PlayerEvent.Next || event == PlayerEvent.Previous -> TutorialTask.SWIPE_COVER
    panel == "Letra" -> TutorialTask.OPEN_LYRICS
    panel == "" && previousPanel == "Letra" -> TutorialTask.CLOSE_LYRICS
    panel == "Menú" -> TutorialTask.TAP_CHEVRON
    else -> null
}

/** Cuántas tareas de la página quedan hechas tras [signal]: solo cuenta la que toca en ese momento. */
fun tutorialAdvance(page: Int, done: Int, signal: TutorialTask?): Int =
    if (signal != null && tutorialTasks(page).getOrNull(done) == signal) done + 1 else done

private val PageColor = Color(0xFF1C1C1C)
private val CardColor = Color(0xFF2C2C2C)
private val Muted = Color(0xFF8C8C8C)
private val ButtonSecondary = Color(0xFF353535)
private val NoteInk = Color(0xFFADADAD)
private val PhoneBezel = 8.dp
private val PhoneOuter = RoundedCornerShape(38.dp)
private val PhoneInner = RoundedCornerShape(30.dp)
private val PhoneBezelColor = Color(0xFF3B3B3B)
private val ButtonSize = 50.dp
private val RiseEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private const val StageMountDelayMs = 420L
private const val NoteMs = 2000L
private const val NoteAfterTaskMs = 500L
private const val NoteAfterDoneMs = 900L
private val TitleTracking = (-0.04).em

/**
 * Tutorial interactivo de 3 pasos sobre el reproductor real en un marco de teléfono. Cada página espera a que el
 * usuario haga sus gestos; «›» se activa al terminar y «Omitir» sale en cualquier momento. Lo usan el onboarding
 * (slot `tutorial`) y Ajustes → Ver tutorial.
 */
@Composable
fun PlayerTutorialRoute(onDone: () -> Unit, viewModel: PlayerSettingsViewModel = androidx.hilt.navigation.compose.hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    PlayerTutorial(onDone, autoMix = state.settings.autoMix, onAutoMix = { viewModel.onEvent(PlayerSettingsEvent.AutoMix(it)) })
}

@Composable
fun PlayerTutorial(onDone: () -> Unit, modifier: Modifier = Modifier, autoMix: Boolean = false, onAutoMix: (Boolean) -> Unit = {}) {
    var page by rememberSaveable { mutableIntStateOf(0) }
    var done by rememberSaveable(page) { mutableIntStateOf(0) }
    val task = tutorialTasks(page).getOrNull(done)
    val label = when (page) { 0 -> "editor del reproductor"; 1 -> "gestos del reproductor"; else -> "menú del reproductor" }
    BoxWithConstraints(modifier.fillMaxSize().background(PageColor)) {
        val side = if (maxWidth < 380.dp) 20.dp else 28.dp
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = 560.dp).fillMaxSize().statusBarsPadding().padding(top = 28.dp)) {
            Row(Modifier.padding(horizontal = side), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("Tutorial", style = TextStyle(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold, letterSpacing = TitleTracking), color = Color.White)
                    Text("Aprende los gestos del reproductor", style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold), color = Muted)
                }
                Text("${page + 1}/$TUTORIAL_PAGES · $label", Modifier.padding(top = 12.dp),
                    style = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.SemiBold), color = Muted)
            }
            if (page == 0) {
                Box(Modifier.padding(horizontal = side, vertical = 6.dp).clip(RoundedCornerShape(16.dp)).background(OndaraTheme.colors.surface)) {
                    AutoMixSetting(autoMix, onAutoMix)
                }
            }
            Spacer(Modifier.height(4.dp))
            // La clave reinicia el escenario (y su reproductor) al cambiar de página.
            androidx.compose.runtime.key(page) {
                TutorialStage(page, task, Modifier.weight(1f).fillMaxWidth().padding(horizontal = side).padding(bottom = ButtonSize + 36.dp)) { signal ->
                    done = tutorialAdvance(page, done, signal)
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).widthIn(max = 560.dp).fillMaxWidth().navigationBarsPadding()
                .padding(horizontal = side + 10.dp).padding(bottom = 18.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.weight(1f).height(ButtonSize).clip(RoundedCornerShape(50)).background(ButtonSecondary).pressable(onClick = onDone),
                contentAlignment = Alignment.Center,
            ) { Text("Omitir", style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold), color = Color.White) }
            OndaraIconButton(
                OndaraIcons.ChevronRight, "Siguiente paso", { if (page + 1 < TUTORIAL_PAGES) page++ else onDone() },
                Modifier.graphicsLayer { alpha = if (task == null) 1f else 0.25f },
                tint = Color.White, size = 26.dp, container = ButtonSecondary, enabled = task == null, containerSize = ButtonSize,
            )
        }
    }
}

/** El reproductor real a tamaño de pantalla, reducido dentro del marco, con la nota que explica cada tarea encima. */
@Composable
private fun TutorialStage(page: Int, task: TutorialTask?, modifier: Modifier, onSignal: (TutorialTask?) -> Unit) {
    val songs = rememberDemoSongs()
    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val screenW = with(density) { window.width.toDp() }.coerceAtLeast(280.dp)
    val screenH = with(density) { window.height.toDp() }.coerceAtLeast(560.dp)
    val reduced = OndaraTheme.motion.reduced
    var mounted by remember { mutableStateOf(false) }
    val rise = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        if (!reduced) delay(StageMountDelayMs)
        mounted = true
        if (reduced) rise.snapTo(1f) else rise.animateTo(1f, tween(560, easing = RiseEasing))
    }
    var noteShown by remember { mutableStateOf(false) }
    LaunchedEffect(mounted, task) {
        if (!mounted) return@LaunchedEffect
        if (task != tutorialTasks(page).first()) delay(if (task == null) NoteAfterDoneMs else NoteAfterTaskMs)
        noteShown = true
        delay(NoteMs)
        // Al terminar la página la nota de «hecho» se queda.
        if (task != null) noteShown = false
    }
    var index by remember { mutableIntStateOf(0) }
    var lastPanel by remember { mutableStateOf("") }
    val signal by rememberUpdatedState(onSignal)
    BoxWithConstraints(modifier.clipToBounds(), contentAlignment = Alignment.TopCenter) {
        val inner = (maxWidth - PhoneBezel * 2).coerceAtLeast(1.dp)
        val fit = inner / screenW
        val phoneH = screenH * fit + PhoneBezel * 2
        if (!mounted || songs == null) return@BoxWithConstraints
        Box(
            Modifier.padding(top = 16.dp).size(maxWidth, phoneH)
                .graphicsLayer { val r = rise.value; alpha = r; translationY = (1f - r) * 28.dp.toPx() }
                .clip(PhoneOuter).background(PhoneBezelColor).padding(PhoneBezel).clip(PhoneInner).background(Color.Black),
        ) {
            Box(Modifier.align(Alignment.Center).requiredSize(screenW, screenH).graphicsLayer { scaleX = fit; scaleY = fit }) {
                val state = remember(index, songs) { demoState(songs, index % songs.size) }
                OndaraPlayerLayout(
                    state = state,
                    onEvent = { event ->
                        if (event == PlayerEvent.Next) index++
                        if (event == PlayerEvent.Previous) index = (index - 1 + songs.size) % songs.size
                        signal(tutorialSignal(event = event))
                    },
                    position = remember { flowOf(DEMO_POSITION_MS) },
                    onCollapse = {},
                    onNavigate = { nav -> signal(tutorialSignal(nav = nav)) },
                    lyrics = remember { demoLyrics() },
                    dragModifier = Modifier, artworkModifier = Modifier, titleModifier = Modifier, playModifier = Modifier,
                    onPanel = { panel ->
                        signal(tutorialSignal(panel = panel, previousPanel = lastPanel))
                        lastPanel = panel
                    },
                )
            }
            TutorialNote(page, task, noteShown)
        }
    }
}

private const val DEMO_POSITION_MS = 42_000L

private fun demoState(songs: List<Song>, index: Int) = PlayerUiState(
    player = PlayerState(queue = songs, currentIndex = index, isPlaying = true, durationMs = 214_000),
    settings = UserSettings(playerLyrics = true),
    streamInfo = AudioQualityInfo("Opus", 128_000),
)

private val DemoLyrics = listOf("Y volvemos a cantar", "sobre la misma onda", "que nos trajo hasta aquí", "otra frecuencia")

/** Letra de demostración: la línea actual para la barra y una vista completa simple para abrir y cerrar. */
private fun demoLyrics() = LyricsSlots(
    full = { modifier, _ ->
        Column(modifier.fillMaxSize().background(Color(0xFF101418)).padding(horizontal = 32.dp, vertical = 120.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            DemoLyrics.forEachIndexed { i, line ->
                Text(line, style = TextStyle(fontSize = 28.sp, fontWeight = FontWeight.Bold), color = Color.White.copy(alpha = if (i == 0) 1f else 0.4f))
            }
        }
    },
    currentLine = { Text(DemoLyrics.first(), it, color = Color.White) },
    preview = { Text(DemoLyrics.first(), it, color = Color.White) },
    syncedLine = { DemoLyrics.first() },
)

/** Nota que cubre el teléfono con lo que hay que hacer; mientras se ve, el reproductor no recibe toques. */
@Composable
private fun TutorialNote(page: Int, task: TutorialTask?, shown: Boolean) {
    val reduced = OndaraTheme.motion.reduced
    val visible = animateFloatAsState(if (shown) 1f else 0f, if (reduced) tween(0) else tween(if (shown) 240 else 420), label = "tutorialNote")
    val gone by remember { derivedStateOf { visible.value == 0f } }
    if (gone && !shown) return
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = visible.value }.background(CardColor)
            .then(if (shown) Modifier.pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(noteOf(page, task), transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "tutorialNoteText") { note ->
            Column(Modifier.padding(horizontal = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (note.arrow != null) SwipeGlyph(note.arrow) else Icon(note.icon, null, tint = NoteInk, size = 36.dp)
                Spacer(Modifier.height(12.dp))
                Text(note.text, style = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, letterSpacing = TitleTracking),
                    color = NoteInk, textAlign = TextAlign.Center)
            }
        }
    }
}

private data class Note(val text: String, val icon: androidx.compose.ui.graphics.vector.ImageVector = OndaraIcons.Check, val arrow: Float? = null)

/** Textos de las notas; los gestos son los del reproductor de Ondara. */
internal fun noteText(page: Int, task: TutorialTask?): String = noteOf(page, task).text

private fun noteOf(page: Int, task: TutorialTask?): Note = when (task) {
    TutorialTask.HOLD_COVER -> Note("Mantén pulsada la portada para abrir el editor del reproductor", OndaraIcons.Settings)
    TutorialTask.SWIPE_COVER -> Note("Desliza la portada hacia un lado para cambiar de canción", arrow = 180f)
    TutorialTask.OPEN_LYRICS -> Note("Toca la tarjeta de abajo o deslízala hacia arriba para abrir la letra", arrow = -90f)
    TutorialTask.CLOSE_LYRICS -> Note("Desliza el tirador hacia abajo o toca Atrás para cerrar la letra", arrow = 90f)
    TutorialTask.TAP_CHEVRON -> Note("Toca el chevron junto al corazón para abrir el menú de la canción", OndaraIcons.ChevronDown)
    TutorialTask.TAP_CODEC -> Note("Toca la insignia del códec para ver la ruta de la señal", OndaraIcons.Wave)
    null -> Note(
        when (page) {
            0 -> "¡Bien! Así personalizas el reproductor"
            1 -> "¡Listo! Ya sabes moverte por el reproductor"
            else -> "¡Perfecto! Ya conoces los menús"
        },
    )
}

/** Punto del dedo con una flecha, girada [degrees] desde la derecha (como la referencia). */
@Composable
private fun SwipeGlyph(degrees: Float) {
    Canvas(Modifier.size(56.dp).graphicsLayer { rotationZ = degrees }) {
        val r = 11.dp.toPx()
        val cy = size.height / 2f
        val stroke = 2.6.dp.toPx()
        drawCircle(NoteInk, radius = r, center = Offset(r + 2.dp.toPx(), cy))
        val tail = r * 2f + 4.dp.toPx()
        val tip = size.width - 3.dp.toPx()
        val head = 8.dp.toPx()
        drawLine(NoteInk, Offset(tail, cy), Offset(tip, cy), stroke, StrokeCap.Round)
        drawLine(NoteInk, Offset(tip - head, cy - head), Offset(tip, cy), stroke, StrokeCap.Round)
        drawLine(NoteInk, Offset(tip - head, cy + head), Offset(tip, cy), stroke, StrokeCap.Round)
    }
}

/**
 * Canciones de demostración ficticias con portadas propias: degradados de malla con colores de la marca, generados
 * una vez en la caché (sin imágenes de terceros).
 */
@Composable
private fun rememberDemoSongs(): List<Song>? {
    val context = LocalContext.current.applicationContext
    val songs by produceState<List<Song>?>(null) { value = withContext(Dispatchers.IO) { demoSongs(context) } }
    return songs
}

private val DemoPalettes = listOf(
    intArrayOf(0xFF071A20.toInt(), 0xFFE8E8EC.toInt(), 0xFF2A7F8F.toInt()),
    intArrayOf(0xFF1B1035.toInt(), 0xFF8E6CFF.toInt(), 0xFFFF9F6B.toInt()),
    intArrayOf(0xFF0E2A1E.toInt(), 0xFF46C68A.toInt(), 0xFFE8D36A.toInt()),
)

private fun demoSongs(context: Context): List<Song> {
    val titles = listOf("Otra frecuencia" to "Marea Alta", "Luz de noviembre" to "Bruma", "Órbita lenta" to "Los Faros")
    val dir = File(context.cacheDir, "tutorial").apply { mkdirs() }
    return titles.mapIndexed { i, (title, artist) ->
        val file = File(dir, "demo_$i.png")
        if (!file.exists()) file.outputStream().use { meshCover(DemoPalettes[i]).compress(Bitmap.CompressFormat.PNG, 100, it) }
        Song("tutorial-$i", title, listOf(ArtistRef(null, artist)), durationSec = 214, thumbnailUrl = file.toURI().toString())
    }
}

/** Degradado de malla de 512 px: base en diagonal y dos focos de color. */
internal fun meshCover(colors: IntArray, edge: Int = 512): Bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888).apply {
    val canvas = AndroidCanvas(this)
    val e = edge.toFloat()
    canvas.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, e, e, colors[0], colors[2], Shader.TileMode.CLAMP) })
    val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    glow.shader = RadialGradient(e * 0.3f, e * 0.35f, e * 0.6f, colors[1], colors[1] and 0x00FFFFFF, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, e, e, glow)
    glow.shader = RadialGradient(e * 0.8f, e * 0.8f, e * 0.5f, colors[2], colors[2] and 0x00FFFFFF, Shader.TileMode.CLAMP)
    canvas.drawRect(0f, 0f, e, e, glow)
}
