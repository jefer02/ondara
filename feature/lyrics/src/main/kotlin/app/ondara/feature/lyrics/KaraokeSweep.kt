package app.ondara.feature.lyrics

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.ondara.core.model.LyricLine
import app.ondara.core.designsystem.theme.LyricsEffectsTokens
import java.text.BreakIterator
import java.util.Locale

/** Alinea los tiempos del proveedor con el texto visible, incluidos espacios y signos entre palabras. */
internal fun lyricProgress(positionMs: Long, startMs: Long, endMs: Long): Float = when {
    positionMs < startMs -> 0f
    positionMs >= endMs -> 1f
    else -> ((positionMs.toDouble() - startMs) / (endMs.toDouble() - startMs)).toFloat()
}

internal class KaraokeTimeline(line: LyricLine) {
    private data class Cue(val start: Int, val end: Int, val startMs: Long, val endMs: Long)
    private val length = line.text.length
    private val startMs = line.startMs
    private val endMs = line.endMs
    private val cues = buildList {
        var cursor = 0
        for (word in line.words) {
            if (cursor >= length || word.text.isBlank()) continue
            val exact = line.text.indexOf(word.text, cursor)
            val trimmed = word.text.trim()
            val start = if (exact >= 0) exact else line.text.indexOf(trimmed, cursor, ignoreCase = true).takeIf { it >= 0 } ?: cursor
            val end = (start + if (exact >= 0) word.text.length else trimmed.length).coerceAtMost(length)
            add(Cue(start, end, word.startMs, word.endMs))
            cursor = end
        }
    }
    val hasWordTiming: Boolean get() = cues.isNotEmpty()

    private val boundaries = BreakIterator.getCharacterInstance(Locale.ROOT).let { iterator ->
        iterator.setText(line.text)
        buildList {
            var offset = iterator.first()
            while (offset != BreakIterator.DONE) {
                add(offset)
                offset = iterator.next()
            }
        }
    }.toIntArray()

    /** O(w) en el peor caso. Devuelve -1 durante las pausas entre palabras. */
    fun activeWordIndex(positionMs: Long): Int {
        for (index in cues.indices) {
            val cue = cues[index]
            if (positionMs < cue.startMs) return -1
            if (positionMs < cue.endMs) return index
        }
        return -1
    }

    fun flashAt(positionMs: Long, durationMs: Int): Float {
        val word = activeWordIndex(positionMs)
        if (word < 0) return 0f
        val start = cues[word].startMs
        return 1f - lyricProgress(positionMs, start, start + durationMs)
    }

    fun waveAt(positionMs: Long, durationMs: Int): Float = lyricProgress(positionMs, startMs, startMs + durationMs)

    /** O(w) por fotograma, con w palabras de este verso. */
    fun offsetAt(positionMs: Long): Float {
        if (cues.isEmpty()) return lineOffsetAt(positionMs)
        var passed = 0f
        for (cue in cues) {
            if (positionMs < cue.startMs) return passed
            if (positionMs < cue.endMs) {
                val fraction = lyricProgress(positionMs, cue.startMs, cue.endMs)
                return cue.start + (cue.end - cue.start) * fraction
            }
            passed = cue.end.toFloat()
        }
        return length.toFloat()
    }

    private fun lineOffsetAt(positionMs: Long): Float {
        if (positionMs < startMs) return 0f
        if (positionMs >= endMs || boundaries.size < 2) return length.toFloat()
        val glyphProgress = lyricProgress(positionMs, startMs, endMs) * boundaries.lastIndex
        val index = glyphProgress.toInt().coerceAtMost(boundaries.lastIndex - 1)
        return boundaries[index] + (boundaries[index + 1] - boundaries[index]) * (glyphProgress - index)
    }

    /** Límites del grafema que cruza el cursor, sin separar marcas combinadas ni pares sustitutos. */
    fun glyphAt(offset: Int): IntRange {
        val index = glyphIndex(offset)
        return boundaries[index] until boundaries[index + 1]
    }

    fun glyphs(): List<IntRange> = (0 until boundaries.lastIndex).map {
        boundaries[it] until boundaries[it + 1]
    }

    private fun glyphIndex(offset: Int): Int = boundaries.binarySearch(offset).let { if (it >= 0) it else -it - 2 }
}

/** Fragmento visible de una palabra. Una palabra puede continuar en otro renglón o cambiar de dirección. */
private data class WordFragment(val start: Int, val end: Int, val bounds: Rect, val rtl: Boolean, val prefix: Path?)

/**
 * Geometría de O(n) más O(n·w) al preparar los contornos de w fragmentos.
 * Las rutas de recorte se guardan con el layout y se reutilizan durante el dibujo.
 */
private fun wordFragments(result: TextLayoutResult, timeline: KaraokeTimeline): Array<WordFragment?> {
    val text = result.layoutInput.text.text
    val words = BreakIterator.getWordInstance(Locale.ROOT).apply { setText(text) }
    val fragments = arrayOfNulls<WordFragment>(text.length)
    val glyphs = timeline.glyphs()
    var i = 0
    while (i < glyphs.size) {
        val start = glyphs[i].first
        val limit = words.following(start)
        val row = result.getLineForOffset(start)
        val direction = result.getBidiRunDirection(start)
        var bounds = glyphBounds(result, glyphs[i])
        i++
        while (i < glyphs.size && glyphs[i].first < limit &&
            result.getLineForOffset(glyphs[i].first) == row && result.getBidiRunDirection(glyphs[i].first) == direction) {
            val next = glyphBounds(result, glyphs[i])
            bounds = Rect(minOf(bounds.left, next.left), minOf(bounds.top, next.top),
                maxOf(bounds.right, next.right), maxOf(bounds.bottom, next.bottom))
            i++
        }
        val end = glyphs[i - 1].last + 1
        val prefix = if (start > 0) result.getPathForRange(0, start) else null
        fragments.fill(WordFragment(start, end, bounds, direction == ResolvedTextDirection.Rtl, prefix), start, end)
    }
    return fragments
}

internal fun Modifier.karaokeSweep(
    timeline: KaraokeTimeline,
    layout: () -> TextLayoutResult?,
    position: () -> Long,
    ink: Color,
    effects: LyricsEffectsTokens?,
    light: Boolean,
    mutedLayer: GraphicsLayer,
    brightLayer: GraphicsLayer,
): Modifier = drawWithCache {
    val result = layout() ?: return@drawWithCache onDrawWithContent { drawContent() }
    val fragments = wordFragments(result, timeline)
    val decoration = effects?.let { CachedLyricsEffects(this, ink, it, light) }
    val firstWordCenter = fragments.firstOrNull()?.bounds?.center ?: Offset.Zero
    var recorded = false

    onDrawWithContent {
        // Registra los dos tonos solo al cambiar el texto, la fuente o el tamaño disponible.
        if (!recorded) {
            mutedLayer.record { drawText(result, color = ink.copy(alpha = .58f)) }
            brightLayer.record { drawText(result, color = ink) }
            recorded = true
        }
        val now = position()
        decoration?.drawWave(this, timeline, now, firstWordCenter)
        val offset = timeline.offsetAt(now)
        if (offset <= 0f) {
            drawLayer(mutedLayer)
            return@onDrawWithContent
        }
        if (offset >= result.layoutInput.text.length) {
            drawLayer(brightLayer)
            return@onDrawWithContent
        }

        val word = fragments[offset.toInt()] ?: return@onDrawWithContent drawLayer(mutedLayer)
        val box = word.bounds
        val fraction = (offset - word.start) / (word.end - word.start)
        val rtl = word.rtl
        val x = if (rtl) box.right - box.width * fraction else box.left + box.width * fraction
        val lift = if (decoration != null && !result.layoutInput.text[word.start].isWhitespace()) {
            decoration.drawHighlight(this, timeline, now, x, box)
        } else 0f
        drawUnsungWord(mutedLayer, box, lift)
        word.prefix?.let { clipPath(it) { drawLayer(brightLayer) } }
        drawSungWord(brightLayer, box, lift, fraction, x, rtl)
    }
}

/** Guarda los pinceles con el layout. El dibujo solo cambia geometría y opacidad. */
private class CachedLyricsEffects(density: Density, val ink: Color, tokens: LyricsEffectsTokens, val light: Boolean) {
    private val glowRadius = with(density) { 9.dp.toPx() }
    private val flashRadius = with(density) { 21.dp.toPx() }
    private val waveStart = with(density) { 3.dp.toPx() }
    private val waveLength = with(density) { 28.dp.toPx() }
    private val stroke = with(density) { Stroke(1.dp.toPx()) }
    private val liftHeight = with(density) { 1.5.dp.toPx() }
    private val edge = glow(tokens.edge, glowRadius)
    private val flash = glow(tokens.flash, if (light) glowRadius else flashRadius)
    private val flashMs = tokens.flashMs.coerceIn(1, 1_000)
    private val waveMs = tokens.waveMs.coerceIn(1, 2_000)
    private val wave = tokens.wave.coerceIn(0f, 1f)

    private fun glow(strength: Float, radius: Float): Brush? = if (strength > 0f) {
        Brush.radialGradient(listOf(ink.copy(alpha = strength.coerceAtMost(1f)), ink.copy(alpha = 0f)),
            center = Offset.Zero, radius = radius)
    } else null

    fun drawWave(scope: DrawScope, timeline: KaraokeTimeline, now: Long, center: Offset) {
        if (wave <= 0f) return
        val progress = timeline.waveAt(now, waveMs)
        if (progress <= 0f || progress >= 1f) return
        val alpha = wave * (1f - progress)
        scope.drawCircle(ink, waveStart + waveLength * progress, center, alpha = alpha, style = stroke)
        if (!light) scope.drawCircle(ink, waveStart + waveLength * .65f * progress, center, alpha = alpha * .45f, style = stroke)
    }

    fun drawHighlight(scope: DrawScope, timeline: KaraokeTimeline, now: Long, x: Float, box: Rect): Float {
        val pulse = if (flash != null) timeline.flashAt(now, flashMs) else 0f
        if (light) {
            val brush = edge ?: flash
            val alpha = if (edge == null) pulse else .5f + pulse * .5f
            if (brush != null && alpha > 0f) scope.drawGlow(brush, x, box.center.y, glowRadius, alpha)
            return 0f
        }
        if (edge != null) scope.drawGlow(edge, x, box.center.y, glowRadius, 1f)
        if (flash != null && pulse > 0f) scope.drawGlow(flash, box.center.x, box.center.y, flashRadius, pulse)
        return liftHeight * pulse
    }

    private fun DrawScope.drawGlow(brush: Brush, x: Float, y: Float, radius: Float, alpha: Float) {
        translate(left = x, top = y) { drawCircle(brush, radius = radius, center = Offset.Zero, alpha = alpha) }
    }
}

private fun DrawScope.drawUnsungWord(layer: GraphicsLayer, box: Rect, lift: Float) {
    if (lift <= 0f) {
        drawLayer(layer)
        return
    }
    clipRect(box.left, box.top, box.right, box.bottom, clipOp = androidx.compose.ui.graphics.ClipOp.Difference) {
        drawLayer(layer)
    }
    translate(top = -lift) {
        clipRect(box.left, box.top, box.right, box.bottom) { drawLayer(layer) }
    }
}

private fun DrawScope.drawSungWord(layer: GraphicsLayer, box: Rect, lift: Float, fraction: Float, x: Float, rtl: Boolean) {
    if (fraction <= 0f || box.width <= 0f) return
    translate(top = -lift) {
        clipRect(if (rtl) x else box.left, box.top, if (rtl) box.right else x, box.bottom) {
            drawLayer(layer)
        }
    }
}

private fun glyphBounds(result: TextLayoutResult, glyph: IntRange): Rect {
    val first = result.getBoundingBox(glyph.first)
    val last = result.getBoundingBox(glyph.last)
    return Rect(minOf(first.left, last.left), first.top, maxOf(first.right, last.right), first.bottom)
}
