package app.ondara.tv.player

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.Skeleton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.LyricLine
import app.ondara.core.model.Lyrics
import app.ondara.core.tvui.TvTheme

/** Estado de la letra de la canción actual. */
sealed interface TvLyricsState {
    /** Buscando la letra en los proveedores. */
    data object Loading : TvLyricsState

    /** Nadie tiene letra para esta canción. */
    data object None : TvLyricsState

    data class Ready(val lyrics: Lyrics) : TvLyricsState
}

/**
 * Panel de letra de «Reproduciendo» en la TV. Fondo transparente: quien lo llama pone el vídeo o la portada y los
 * velos. Nunca recibe foco: la letra sigue sola a la canción.
 *
 * [position] se actualiza cada ~500 ms; aquí solo se lee dentro de `derivedStateOf`, así que un tic no recompone el
 * panel: solo lo hace el cambio de línea activa (sincronizada) o un salto del 2 % (sin sincronizar).
 */
@Composable
fun TvLyricsPanel(state: TvLyricsState, position: State<Long>, durationMs: Long, modifier: Modifier = Modifier) {
    when (state) {
        TvLyricsState.Loading -> LyricsSkeleton(modifier)
        TvLyricsState.None -> NoLyrics(modifier)
        is TvLyricsState.Ready ->
            if (state.lyrics.synced && state.lyrics.lines.isNotEmpty()) {
                SyncedLyrics(state.lyrics, position, modifier)
            } else {
                UnsyncedLyrics(state.lyrics, position, durationMs, modifier)
            }
    }
}

/**
 * Letra sincronizada. Todas las líneas se miden con el estilo `title` (28 sp) y las inactivas se encogen con
 * `graphicsLayer` hasta el tamaño de `headline` (22 sp, nunca menos de 18 sp). Así el cambio de línea no mide de nuevo
 * ningún texto ni cambia la altura de las filas (el ancla no salta durante el desplazamiento) y la animación es solo de
 * capa, barata en una Mali-G31.
 *
 * El ancla: un relleno superior del 38 % del alto hace que `scrollToItem(i)` deje la línea `i` justo ahí, también la
 * primera (antes de empezar, índice -1, se ancla la línea 0) y la última (relleno inferior con el resto del alto).
 */
@Composable
private fun SyncedLyrics(lyrics: Lyrics, position: State<Long>, modifier: Modifier) {
    val active by remember(lyrics, position) { derivedStateOf { lyrics.activeLineIndex(position.value) } }
    val list = remember(lyrics) { LazyListState() }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val anchor = maxHeight * ANCHOR_FRACTION
        FollowActiveLine(list, target = active.coerceAtLeast(0))
        LazyColumn(
            state = list,
            userScrollEnabled = false,
            contentPadding = PaddingValues(top = anchor, bottom = maxHeight - anchor),
            verticalArrangement = Arrangement.spacedBy(LINE_GAP),
            modifier = Modifier
                .fillMaxSize()
                .focusProperties { canFocus = false }
                .semantics { contentDescription = "Letra" },
        ) {
            itemsIndexed(lyrics.lines, key = { index, _ -> index }, contentType = { _, _ -> LINE_CONTENT }) { i, line ->
                SyncedLine(line, lyricLineAlpha(i, active), active = i == active)
            }
        }
    }
}

/**
 * Lleva la línea [target] al ancla. Si ya está a la vista se desliza con `tween` (2 × `screenMs`, salida suave); si
 * está lejos (salto en la canción) o con movimiento reducido, se corta sin animación.
 */
@Composable
private fun FollowActiveLine(list: LazyListState, target: Int) {
    val glideMs = TvTheme.effects.screenMs * 2
    LaunchedEffect(list, target) {
        val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == target }
        if (glideMs == 0 || item == null) {
            list.scrollToItem(target)
        } else {
            // El desplazamiento de un elemento es relativo al final del relleno superior, es decir, al ancla.
            list.animateScrollBy(item.offset.toFloat(), tween(glideMs, easing = FastOutSlowInEasing))
        }
    }
}

/**
 * Una línea sincronizada y su traducción. Alfa y escala solo se aplican en `graphicsLayer` (lambda), así que la
 * animación redibuja la capa sin recomponer ni medir. `ModulateAlpha` evita una textura fuera de pantalla por línea.
 */
@Composable
private fun SyncedLine(line: LyricLine, targetAlpha: Float, active: Boolean) {
    val type = TvTheme.type
    val colors = OndaraTheme.colors
    val fadeMs = TvTheme.effects.focusMs * 2
    val inactiveScale = type.headline.fontSize.value / type.title.fontSize.value
    val alpha = animateFloatAsState(targetAlpha, tween(fadeMs, easing = LinearOutSlowInEasing), label = "lyricAlpha")
    val scale = animateFloatAsState(
        if (active) 1f else inactiveScale,
        tween(fadeMs, easing = FastOutSlowInEasing),
        label = "lyricScale",
    )
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = line.text.ifBlank { INSTRUMENTAL },
            style = type.title,
            color = colors.onBackground,
            maxLines = LINE_MAX_LINES,
            modifier = Modifier.graphicsLayer {
                this.alpha = alpha.value
                scaleX = scale.value
                scaleY = scale.value
                transformOrigin = LINE_ORIGIN
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        )
        val translation = line.translation
        if (!translation.isNullOrBlank()) {
            Text(
                text = translation,
                style = type.secondary,
                color = colors.onMuted,
                maxLines = TRANSLATION_MAX_LINES,
                modifier = Modifier.graphicsLayer {
                    this.alpha = alpha.value
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                },
            )
        }
    }
}

/**
 * Letra sin tiempos: el texto entero, desplazándose despacio para que la ventana visible siga a `posición / duración`.
 * El destino solo cambia en saltos del 2 % ([UNSYNCED_STEPS]), y el deslizamiento dura más que un salto de línea para
 * que se lea tranquilo.
 */
@Composable
private fun UnsyncedLyrics(lyrics: Lyrics, position: State<Long>, durationMs: Long, modifier: Modifier) {
    val type = TvTheme.type
    val colors = OndaraTheme.colors
    val scroll = rememberScrollState()
    val step by remember(position, durationMs) {
        derivedStateOf { (unsyncedScrollFraction(position.value, durationMs) * UNSYNCED_STEPS).toInt() }
    }
    val glideMs = TvTheme.effects.screenMs * UNSYNCED_GLIDE_FACTOR
    val maxScroll = scroll.maxValue
    LaunchedEffect(lyrics, step, maxScroll) {
        // Hasta la primera medida `maxValue` vale Int.MAX_VALUE: no hay adónde ir todavía.
        if (maxScroll == Int.MAX_VALUE) return@LaunchedEffect
        val target = (maxScroll.toLong() * step / UNSYNCED_STEPS).toInt()
        if (glideMs == 0) scroll.scrollTo(target) else scroll.animateScrollTo(target, tween(glideMs))
    }
    Column(modifier.fillMaxSize()) {
        Text("Letra sin sincronizar", style = type.label, color = colors.onMuted)
        Spacer(Modifier.height(LINE_GAP))
        Column(
            verticalArrangement = Arrangement.spacedBy(LINE_GAP),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .focusProperties { canFocus = false }
                .verticalScroll(scroll, enabled = false)
                .semantics { contentDescription = "Letra" },
        ) {
            lyrics.lines.forEach { line ->
                Text(
                    text = line.text,
                    style = type.headline,
                    color = colors.onBackground.copy(alpha = UNSYNCED_ALPHA),
                    maxLines = LINE_MAX_LINES,
                )
            }
            Spacer(Modifier.height(LINE_GAP))
        }
    }
}

/** Mientras se busca: barras de anchos distintos donde irá la letra. Nunca una rueda girando. */
@Composable
private fun LyricsSkeleton(modifier: Modifier) {
    Column(
        verticalArrangement = Arrangement.spacedBy(LINE_GAP, Alignment.CenterVertically),
        modifier = modifier.fillMaxSize(),
    ) {
        SKELETON_WIDTHS.forEach { width ->
            Skeleton(Modifier.fillMaxWidth(width).height(SKELETON_HEIGHT), RoundedCornerShape(percent = 50))
        }
    }
}

/** Sin letra: un mensaje tranquilo, centrado en vertical y alineado a la izquierda como las líneas. */
@Composable
private fun NoLyrics(modifier: Modifier) {
    val type = TvTheme.type
    val colors = OndaraTheme.colors
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = modifier.fillMaxSize().padding(end = LINE_GAP),
    ) {
        Text(
            "Sin letra para esta canción",
            style = type.headline,
            color = colors.onBackground.copy(alpha = NONE_TITLE_ALPHA),
        )
        Spacer(Modifier.height(MESSAGE_GAP))
        Text("Puedes seguir viendo el video o la portada.", style = type.secondary, color = colors.onMuted)
    }
}

/**
 * Alfa de la línea [index] con la línea activa [active] (-1 = antes de la primera). La activa brilla entera, la
 * siguiente se anticipa y el resto se apaga con la distancia: eso hace de desvanecido de bordes sin degradados encima
 * del vídeo. Pasadas: 0,24 → 0,12. Siguiente: 0,55. Más adelante: 0,42 → 0,18.
 */
internal fun lyricLineAlpha(index: Int, active: Int): Float {
    val distance = index - active
    return when {
        distance == 0 -> 1f
        distance == 1 -> NEXT_ALPHA
        distance > 1 -> (UPCOMING_ALPHA - (distance - 2) * UPCOMING_STEP).coerceAtLeast(UPCOMING_FLOOR)
        else -> (PAST_ALPHA - (-distance - 1) * PAST_STEP).coerceAtLeast(PAST_FLOOR)
    }
}

/** Fracción de la canción ya sonada, en 0..1, para desplazar la letra sin tiempos. 0 si la duración no se conoce. */
internal fun unsyncedScrollFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0L) 0f else (positionMs.toDouble() / durationMs).toFloat().coerceIn(0f, 1f)

/** Las líneas encogidas se anclan a la izquierda y al centro vertical, para que el texto no se separe del borde. */
private val LINE_ORIGIN = TransformOrigin(0f, 0.5f)
private val LINE_GAP = 18.dp
private val MESSAGE_GAP = 8.dp
private val SKELETON_HEIGHT = 22.dp
private val SKELETON_WIDTHS = listOf(0.78f, 0.62f, 0.85f, 0.54f, 0.70f, 0.40f)

private const val ANCHOR_FRACTION = 0.38f
private const val LINE_MAX_LINES = 3
private const val TRANSLATION_MAX_LINES = 2
private const val LINE_CONTENT = "line"
private const val INSTRUMENTAL = "♪"

private const val NEXT_ALPHA = 0.55f
private const val UPCOMING_ALPHA = 0.42f
private const val UPCOMING_STEP = 0.06f
private const val UPCOMING_FLOOR = 0.18f
private const val PAST_ALPHA = 0.24f
private const val PAST_STEP = 0.04f
private const val PAST_FLOOR = 0.12f

private const val UNSYNCED_ALPHA = 0.8f
private const val UNSYNCED_STEPS = 50
private const val UNSYNCED_GLIDE_FACTOR = 4
private const val NONE_TITLE_ALPHA = 0.85f
