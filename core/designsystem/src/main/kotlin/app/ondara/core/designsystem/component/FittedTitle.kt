package app.ondara.core.designsystem.component

import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.theme.LocalContentColor

private const val TitleLines = 2
private const val Ellipsis = "…"
private val TitleMinimum = 11.sp
private val TitleStep = 0.5.sp
private val WordSpacing = Regex("\\s+")

private fun TextLayoutResult.fitsWholeWords(): Boolean {
    if (hasVisualOverflow) return false
    val text = layoutInput.text.text
    return (0 until lineCount - 1).none { line ->
        val end = getLineEnd(line)
        text.getOrNull(end - 1)?.isLetterOrDigit() == true && text.getOrNull(end)?.isLetterOrDigit() == true
    }
}

private data class WholeWordAutoSize(val min: TextUnit, val max: TextUnit) : TextAutoSize {
    private val steps = TextAutoSize.StepBased(minFontSize = min, maxFontSize = max, stepSize = TitleStep)

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = with(steps) { getFontSize(constraints, text) }
        // Android puede partir una palabra larga sin guion aunque se desactive la separación silábica.
        while (size > min && !performLayout(constraints, text, size).fitsWholeWords()) {
            size = (size.value - TitleStep.value).coerceAtLeast(min.value).sp
        }
        return size
    }
}

/**
 * Ajusta títulos en dos líneas y conserva el nombre accesible si hay que abreviarlos.
 * O(n(k + p)) al medir n caracteres, k tamaños y hasta p palabras al abreviar.
 */
@Composable
fun FittedTitle(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    shortTitle: String = text,
) {
    val minSize = minOf(TitleMinimum.value, style.fontSize.value).sp
    val titleStyle = style.copy(
        color = color.takeOrElse { style.color.takeOrElse { LocalContentColor.current } },
        lineHeight = if (style.lineHeight.isSp) (style.lineHeight.value / style.fontSize.value).em else style.lineHeight,
        lineBreak = LineBreak.Heading,
        hyphens = Hyphens.None,
    )
    val measurer = rememberTextMeasurer()
    SubcomposeLayout(modifier) { constraints ->
        val available = constraints.copy(minWidth = 0, minHeight = 0)
        fun measureTitle(value: String) = measurer.measure(
            value, style = titleStyle.copy(fontSize = minSize), maxLines = TitleLines, constraints = available,
        )
        val visible = when {
            measureTitle(text).fitsWholeWords() -> text
            else -> {
                val result = measureTitle(shortTitle)
                if (result.fitsWholeWords()) shortTitle else {
                    // La última línea puede terminar a mitad de palabra si el ancho es extremo.
                    val end = if (result.lineCount > 0) result.getLineEnd(result.lineCount - 1, visibleEnd = true) else 0
                    val words = shortTitle.take(end).trimEnd().split(WordSpacing)
                    var count = if (shortTitle.getOrNull(end)?.isWhitespace() == false) words.size - 1 else words.size
                    var candidate = Ellipsis
                    while (count > 0) {
                        val abbreviated = words.take(count).joinToString(" ") + Ellipsis
                        if (measureTitle(abbreviated).fitsWholeWords()) {
                            candidate = abbreviated
                            break
                        }
                        count--
                    }
                    candidate
                }
            }
        }
        val placeable = subcompose(Unit) {
            BasicText(
                visible,
                modifier = if (visible == text) Modifier else Modifier.semantics { contentDescription = text },
                style = titleStyle,
                maxLines = TitleLines,
                autoSize = WholeWordAutoSize(minSize, style.fontSize),
            )
        }.single().measure(constraints)
        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
    }
}
