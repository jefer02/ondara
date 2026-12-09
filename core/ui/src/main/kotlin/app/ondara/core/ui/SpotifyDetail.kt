package app.ondara.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.LocalBottomInset
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme

/**
 * Detalle con la cabecera de Spotify: degradado, portada a la izquierda (si existe), título grande
 * a la izquierda y acciones debajo. Sin parallax: se parece a la app de referencia.
 */
@Composable
fun SpotifyDetail(
    imageUrl: String?,
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    kind: String? = null,
    eyebrow: String? = null,
    meta: String? = null,
    cover: (@Composable (Modifier) -> Unit)? = null,
    coverShape: Shape = RectangleShape,
    topActions: @Composable RowScope.() -> Unit = {},
    centerActions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    val colors = OndaraTheme.colors
    val immersive = rememberImmersiveColors(imageUrl)
    val listState = rememberLazyListState()
    val scrolled by remember(listState) {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 240 }
    }
    val topColor = if (immersive.artworkTop == colors.background) colors.surfaceHigh else immersive.artworkTop
    val background = remember(topColor, colors.background) {
        Brush.verticalGradient(listOf(topColor, colors.background), startY = 0f, endY = 1_200f)
    }
    val hasCover = imageUrl != null
    val label = listOfNotNull(kind, eyebrow).joinToString(" · ").ifBlank { null }
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

    Box(modifier.fillMaxSize().background(background)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = LocalBottomInset.current + OndaraTheme.spacing.xxl),
        ) {
            item(key = "__spotify-header", contentType = "header") {
                Column(
                    Modifier.fillMaxWidth().padding(top = status + 64.dp, start = OndaraTheme.spacing.screen, end = OndaraTheme.spacing.screen),
                ) {
                    if (hasCover) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Box(Modifier.size(128.dp).clip(coverShape)) {
                                if (cover != null) cover(Modifier.matchParentSize())
                                else Artwork(imageUrl, Modifier.matchParentSize(), shape = coverShape, sizePx = 720)
                            }
                            Spacer(Modifier.width(OndaraTheme.spacing.lg))
                            HeaderText(title, label, meta, Modifier.weight(1f))
                        }
                    } else {
                        HeaderText(title, label, meta, Modifier.fillMaxWidth())
                    }
                }
            }
            item(key = "__spotify-actions", contentType = "actions") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                    content = centerActions,
                )
            }
            content()
        }

        Box(Modifier.fillMaxWidth().height(status + 56.dp)) {
            Box(
                Modifier.fillMaxSize()
                    .background(if (scrolled) colors.background.copy(alpha = 0.96f) else Color.Transparent),
            )
            Row(
                Modifier.fillMaxSize().statusBarsPadding().height(56.dp).padding(horizontal = OndaraTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
                        .pressable(haptic = true, onClick = onBack),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(OndaraIcons.Back, "Atrás", tint = Color.White, size = 22.dp)
                }
                Spacer(Modifier.weight(1f))
                topActions()
            }
            Text(
                title,
                Modifier.align(Alignment.Center).padding(horizontal = 56.dp)
                    .graphicsAlpha(if (scrolled) 1f else 0f),
                style = OndaraTheme.type.headline.copy(fontWeight = FontWeight.Bold),
                color = colors.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun HeaderText(title: String, label: String?, meta: String?, modifier: Modifier) {
    Column(modifier) {
        if (label != null) Text(
            label,
            style = OndaraTheme.type.label.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = OndaraTheme.colors.onBackground,
            maxLines = 1,
        )
        Text(
            title,
            style = OndaraTheme.type.display.copy(fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (meta != null) Text(
            meta,
            Modifier.padding(top = OndaraTheme.spacing.xxs),
            style = OndaraTheme.type.body.copy(fontSize = 13.sp),
            color = OndaraTheme.colors.onMuted,
            maxLines = 2,
        )
    }
}

private fun Modifier.graphicsAlpha(alpha: Float): Modifier =
    this.graphicsLayer { this.alpha = alpha }
