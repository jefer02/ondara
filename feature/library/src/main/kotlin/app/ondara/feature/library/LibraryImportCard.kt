package app.ondara.feature.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.component.staggeredEntry
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme

private enum class ImportTile(val id: String, val title: String, val tint: Color) {
    Tidal("tidal", "Tidal", Color(0xff333d46)),
    YouTube("youtube", "YouTube Music", Color(0xffa93242)),
    Spotify("spotify", "Spotify", Color(0xff227252)),
    Apple("apple", "Apple Music", Color(0xffab3961)),
    Deezer("deezer", "Deezer", Color(0xff673599)),
    Csv("csv", "Archivo CSV", Color(0xff344d87)),
    Device("device", "Archivo de audio", Color(0xff4c5568)),
    ;

    val csvOnly get() = this == Tidal || this == Apple || this == Deezer
}

@Composable
internal fun LibraryImportCard(visible: Boolean, dismiss: () -> Unit, select: (String) -> Unit) {
    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    AnimatedVisibility(
        visible,
        enter = fadeIn(motion.navigationFade()),
        exit = if (motion.reduced) androidx.compose.animation.ExitTransition.None
        else fadeOut(motion.fade()) + shrinkVertically(motion.spring()),
    ) {
        Box(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm)
            .clip(OndaraTheme.shapes.large).background(OndaraTheme.colors.surfaceHigh)) {
            Column(Modifier.padding(top = 18.dp, bottom = 22.dp)) {
                LazyRow(
                    Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 22.dp, end = 56.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(ImportTile.entries, key = { _, tile -> tile.id }) { index, tile ->
                        Box(Modifier.size(56.dp).staggeredEntry(index, !lite)
                            .clip(OndaraTheme.shapes.artwork).background(tile.tint)
                            .pressable(haptic = true, onClickLabel = "Importar de ${tile.title}", onClick = { select(tile.id) })
                            .semantics { contentDescription = if (tile.csvOnly) "${tile.title}, importación por CSV" else tile.title },
                            contentAlignment = Alignment.Center) {
                            ImportGlyph(tile)
                        }
                    }
                }
                Text("¡Importa tu música aquí!", Modifier.padding(start = 22.dp, top = 20.dp, end = 22.dp),
                    style = OndaraTheme.type.title, color = OndaraTheme.colors.onBackground)
                Text("Conecta YouTube Music o Spotify, o importa un CSV.",
                    Modifier.padding(start = 22.dp, top = 4.dp, end = 22.dp), style = OndaraTheme.type.caption,
                    color = OndaraTheme.colors.onMuted)
            }
            OndaraIconButton(OndaraIcons.Close, "Cerrar tarjeta de importación", dismiss,
                modifier = Modifier.align(Alignment.TopEnd), tint = OndaraTheme.colors.onBackground,
                container = OndaraTheme.colors.surface, containerSize = 32.dp, size = 16.dp)
        }
    }
}

/** Símbolos propios: identifican el tipo de importación en una superficie de color. */
@Composable
private fun ImportGlyph(tile: ImportTile) {
    Canvas(Modifier.size(28.dp)) {
        val u = size.width / 28f
        val ink = Color.White
        fun point(x: Float, y: Float) = Offset(x * u, y * u)
        fun dash(x: Float, y: Float, end: Float) = drawLine(ink, point(x, y), point(end, y), 2.5f * u, StrokeCap.Round)
        when (tile) {
            ImportTile.Tidal -> {
                for (x in listOf(7f, 14f, 21f)) {
                    rotate(45f, point(x, 11f)) { drawRoundRect(ink, point(x - 2, 9f), Size(4 * u, 4 * u), CornerRadius(u)) }
                }
                drawLine(ink, point(9f, 19f), point(19f, 19f), 3 * u, StrokeCap.Round)
            }
            ImportTile.YouTube -> {
                drawRoundRect(ink.copy(alpha = .38f), point(2f, 5f), Size(24 * u, 18 * u), CornerRadius(6 * u))
                drawPath(Path().apply { moveTo(11 * u, 8 * u); lineTo(20 * u, 14 * u); lineTo(11 * u, 20 * u); close() }, ink)
            }
            ImportTile.Spotify -> {
                drawCircle(ink.copy(alpha = .25f), 12 * u)
                for (i in 0..2) {
                    val top = (7 + 5 * i).toFloat()
                    drawArc(ink, 208f, 112f, false, topLeft = point(4f + i, top),
                        size = Size((20 - 2 * i) * u, 9 * u),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(2 * u, cap = StrokeCap.Round))
                }
            }
            ImportTile.Apple -> {
                drawCircle(ink, 4.2f * u, point(10f, 20f))
                drawLine(ink, point(13.5f, 20f), point(13.5f, 6f), 2.5f * u, StrokeCap.Round)
                drawLine(ink, point(14f, 6f), point(22f, 9f), 2.5f * u, StrokeCap.Round)
            }
            ImportTile.Deezer -> listOf(8f, 15f, 22f, 13f, 7f).forEachIndexed { i, bar ->
                drawLine(ink, point(4f + 5f * i, 24f), point(4f + 5f * i, 24f - bar), 2.5f * u, StrokeCap.Round)
            }
            ImportTile.Csv -> {
                drawRoundRect(ink.copy(alpha = .28f), point(4f, 2f), Size(20f * u, 24f * u), CornerRadius(3 * u))
                for (y in listOf(8f, 14f, 20f)) { dash(8f, y, 10f); dash(14f, y, 20f) }
            }
            ImportTile.Device -> {
                drawLine(ink, point(14f, 3f), point(14f, 18f), 3 * u, StrokeCap.Round)
                drawLine(ink, point(8f, 13f), point(14f, 19f), 3 * u, StrokeCap.Round)
                drawLine(ink, point(20f, 13f), point(14f, 19f), 3 * u, StrokeCap.Round)
                dash(5f, 24f, 23f)
            }
        }
    }
}
