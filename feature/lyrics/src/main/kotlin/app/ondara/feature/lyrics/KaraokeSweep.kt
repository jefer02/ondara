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
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import app.ondara.core.model.LyricLine
import java.text.BreakIterator
import java.util.Locale

/** Alinea los tiempos del proveedor con el texto visible, incluidos espacios y signos entre palabras. */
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

    /** O(w) por fotograma, con w palabras de este verso. */
    fun offsetAt(positionMs: Long): Float {
        if (cues.isEmpty()) {
            if (positionMs < startMs) return 0f
            if (positionMs >= endMs || boundaries.size < 2) return length.toFloat()
            val progress = (positionMs - startMs).toFloat() / (endMs - startMs)
            val glyphProgress = progress * boundaries.lastIndex
            val index = glyphProgress.toInt().coerceAtMost(boundaries.lastIndex - 1)
            return boundaries[index] + (boundaries[index + 1] - boundaries[index]) * (glyphProgress - index)
        }
        var passed = 0f
        for (cue in cues) {
            if (positionMs < cue.startMs) return passed
            if (positionMs < cue.endMs) {
                val fraction = (positionMs - cue.startMs).toFloat() / (cue.endMs - cue.startMs).coerceAtLeast(1)
                return cue.start + (cue.end - cue.start) * fraction
            }
            passed = cue.end.toFloat()
        }
        return length.toFloat()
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
private data class WordFragment(val start: Int, val end: Int, val bounds: Rect, val rtl: Boolean)

/** O(n) al medir el verso. Todos los índices UTF-16 del fragmento comparten su geometría. */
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
        fragments.fill(WordFragment(start, end, bounds, direction == ResolvedTextDirection.Rtl), start, end)
    }
    return fragments
}

internal fun Modifier.karaokeSweep(
    timeline: KaraokeTimeline,
    layout: () -> TextLayoutResult?,
    position: () -> Long,
    ink: Color,
    showGlow: Boolean,
    mutedLayer: GraphicsLayer,
    brightLayer: GraphicsLayer,
): Modifier = drawWithCache {
    val result = layout() ?: return@drawWithCache onDrawWithContent { drawContent() }
    val fragments = wordFragments(result, timeline)
    val glowRadius = 9.dp.toPx()
    val glow = Brush.radialGradient(
        listOf(ink.copy(alpha = .28f), ink.copy(alpha = 0f)),
        center = Offset.Zero,
        radius = glowRadius,
    )
    var recorded = false
    var prefixEnd = -1
    var prefix: Path? = null

    onDrawWithContent {
        // Registra los dos tonos solo al cambiar el texto, la fuente o el tamaño disponible.
        if (!recorded) {
            mutedLayer.record { drawText(result, color = ink.copy(alpha = .4f)) }
            brightLayer.record { drawText(result, color = ink) }
            recorded = true
        }
        val offset = timeline.offsetAt(position())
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
        if (prefixEnd != word.start) {
            prefixEnd = word.start
            prefix = if (prefixEnd > 0) result.getPathForRange(0, prefixEnd) else null
        }
        val highlight = showGlow && fraction > 0f && !result.layoutInput.text[word.start].isWhitespace()
        if (highlight) {
            translate(left = x, top = box.center.y) {
                drawCircle(glow, radius = glowRadius, center = Offset.Zero)
            }
        }
        val lift = if (highlight) (kotlin.math.sin(fraction * Math.PI) * 1.5.dp.toPx()).toFloat() else 0f
        if (lift > 0f) {
            clipRect(box.left, box.top, box.right, box.bottom, clipOp = androidx.compose.ui.graphics.ClipOp.Difference) { drawLayer(mutedLayer) }
            translate(top = -lift) {
                clipRect(box.left, box.top, box.right, box.bottom) { drawLayer(mutedLayer) }
            }
        } else drawLayer(mutedLayer)
        prefix?.let { clipPath(it) { drawLayer(brightLayer) } }
        if (fraction > 0f && box.width > 0f) {
            translate(top = -lift) {
                clipRect(if (rtl) x else box.left, box.top, if (rtl) box.right else x, box.bottom) {
                    drawLayer(brightLayer)
                }
            }
        }
    }
}

private fun glyphBounds(result: TextLayoutResult, glyph: IntRange): Rect {
    val first = result.getBoundingBox(glyph.first)
    val last = result.getBoundingBox(glyph.last)
    return Rect(minOf(first.left, last.left), first.top, maxOf(first.right, last.right), first.bottom)
}
