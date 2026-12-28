package app.ondara.tv.player

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.tvui.TvTheme
import app.ondara.core.tvui.rememberFocusProgress
import app.ondara.core.tvui.rememberFocusedState
import app.ondara.core.tvui.tvClickable
import app.ondara.core.tvui.tvFocusFrame
import app.ondara.core.ui.SoftBlurArtwork

/**
 * Superficie del vídeo de fondo: un `SurfaceView`, no un `TextureView`. El vídeo lo compone el hardware de la pantalla
 * por debajo de la ventana, así que cada fotograma del vídeo **no** redibuja la interfaz (con `TextureView` la GPU de una
 * caja Mali-G31 copiaría 30–60 fotogramas por segundo). Lo que se dibuja encima (velos, textos) se pinta solo cuando
 * cambia. Recorte tipo «cover»: el vídeo llena la pantalla y lo que sobra queda fuera.
 */
@Composable
internal fun TvVideoSurface(videoSize: Pair<Int, Int>, onSurface: (Any?) -> Unit, onClear: (Any) -> Unit, modifier: Modifier = Modifier) {
    val set by rememberUpdatedState(onSurface)
    val clear by rememberUpdatedState(onClear)
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val (w, h) = coverSize(maxWidth.value, maxHeight.value, videoSize.first, videoSize.second)
        AndroidView(
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = set(holder.surface)
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) = clear(holder.surface)
                    })
                }
            },
            modifier = Modifier.requiredSize(w.dp, h.dp),
        )
    }
}

/**
 * Tamaño «cover» del vídeo dentro de un contenedor: mantiene la proporción y cubre todo el contenedor. Con tamaño
 * desconocido ocupa el contenedor. O(1).
 */
internal fun coverSize(containerW: Float, containerH: Float, videoW: Int, videoH: Int): Pair<Float, Float> {
    if (videoW <= 0 || videoH <= 0 || containerW <= 0f || containerH <= 0f) return containerW to containerH
    val scale = maxOf(containerW / videoW, containerH / videoH)
    return videoW * scale to videoH * scale
}

/**
 * Fondo sin vídeo: la portada muy desenfocada (64 px, calculada una vez) y oscurecida. Es opaca y está por encima de la
 * superficie del vídeo: cuando el vídeo da su primer fotograma se desvanece y el vídeo aparece debajo (fundido sin
 * negro intermedio). Con opacidad 0 no se dibuja.
 */
@Composable
internal fun AmbientLayer(url: String?, visible: Boolean, modifier: Modifier = Modifier) {
    val ms = if (TvTheme.effects.screenMs == 0) 0 else CROSSFADE_MS
    val alpha = animateFloatAsState(if (visible) 1f else 0f, tween(ms), label = "ambiente")
    // Sin fondo propio: hasta que llega la portada se ve el negro de la ventana (o el del vídeo), una pasada menos.
    SoftBlurArtwork(url, modifier.fillMaxSize().graphicsLayer { this.alpha = alpha.value }, colorFilter = DIM, allowMinimal = true)
}

/**
 * Fondo completo del escenario (portada desenfocada y velos) en **una capa fuera de pantalla**: se pinta una vez y luego
 * cada fotograma solo copia esa textura. Mover el foco entre botones ya no repinta la portada ni los tres degradados a
 * pantalla completa, que en una GPU Mali-G31 eran la mayor parte del coste de cada fotograma.
 */
@Composable
internal fun StageBackdrop(url: String?, ambientVisible: Boolean, lyrics: Boolean, scrim: State<Float>) {
    Box(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        AmbientLayer(url, visible = ambientVisible)
        StageScrim(lyrics = lyrics, strength = scrim)
    }
}

/**
 * Velos fijos para leer sobre el vídeo: oscuro a la izquierda (título y controles), abajo (cola) y, con la letra, a la
 * derecha. Degradados calculados una vez por tamaño; [strength] baja en el modo ambiente (se lee en la capa).
 */
@Composable
internal fun StageScrim(lyrics: Boolean, strength: State<Float>, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { alpha = strength.value }
            .drawWithCache {
                // Cada degradado se pinta solo donde no es transparente: menos píxeles que tres rectángulos enteros.
                val leftWidth = size.width * LEFT_END
                val left = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 0.86f),
                    0.58f to Color.Black.copy(alpha = 0.58f),
                    1f to Color.Transparent,
                    endX = leftWidth,
                )
                val bottomTop = size.height * BOTTOM_START
                val bottom = Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.9f), startY = bottomTop, endY = size.height)
                val rightLeft = size.width * RIGHT_START
                val right = Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.66f), startX = rightLeft, endX = size.width)
                onDrawBehind {
                    drawRect(left, size = Size(leftWidth, size.height))
                    drawRect(bottom, topLeft = Offset(0f, bottomTop), size = Size(size.width, size.height - bottomTop))
                    if (lyrics) drawRect(right, topLeft = Offset(rightLeft, 0f), size = Size(size.width - rightLeft, size.height))
                }
            },
    )
}

/**
 * Botón principal Pausar/Reproducir: el más grande de la fila. Sin foco es de cristal como los demás (si fuera plata,
 * habría dos círculos plata y no se sabría cuál tiene el foco); con foco se vuelve blanco con el icono oscuro.
 */
@Composable
internal fun StagePlayButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val label = if (playing) "Pausar" else "Reproducir"
    Box(
        modifier
            .size(PLAY_SIZE)
            .semantics { contentDescription = label }
            .tvClickable(onClick = onClick, onFocus = { focused = it }, label = label)
            .tvFocusFrame(progress, CircleShape, glow = TvTheme.effects.focusGlow, borderColor = Color.White)
            .drawBehind { drawCircle(lerp(GLASS_ON, Color.White, progress.value)) }
            .border(1.dp, GLASS_EDGE, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (playing) OndaraIcons.Pause else OndaraIcons.Play,
            contentDescription = null,
            tint = if (focused) colors.onAccent else colors.onBackground,
            size = 30.dp,
        )
    }
}

/** Botón redondo de cristal (sin desenfoque: blanco translúcido y un filo claro) para Anterior y Siguiente. */
@Composable
internal fun StageIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val tint = when {
        focused -> colors.onAccent
        enabled -> colors.onBackground
        else -> colors.onMuted
    }
    Box(
        modifier
            .size(ICON_SIZE)
            .semantics { contentDescription = label }
            .tvClickable(onClick = { if (enabled) onClick() }, onFocus = { focused = it }, label = label)
            .tvFocusFrame(progress, CircleShape, glow = TvTheme.effects.focusGlow, borderColor = colors.accent)
            .glass(progress),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, size = 24.dp)
    }
}

/**
 * Interruptor redondo (Letra, Video). Encendido: cristal más claro e icono blanco. Apagado: icono atenuado y tachado.
 * Con el foco aparece debajo, pequeño, lo que hará OK ([caption]: «Ocultar letra», «Ver video»). Se dibuja fuera del
 * botón, así que no cambia el tamaño de la fila. TalkBack lo anuncia como seleccionado o no.
 */
@Composable
internal fun StageToggle(icon: ImageVector, label: String, caption: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var focused by rememberFocusedState()
    val progress = rememberFocusProgress(focused)
    val colors = OndaraTheme.colors
    val tint = when {
        focused -> colors.onAccent
        selected -> colors.onBackground
        else -> colors.onMuted
    }
    Box(modifier.size(TOGGLE_SIZE), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .fillMaxSize()
                .semantics {
                    contentDescription = label
                    this.selected = selected
                }
                .tvClickable(onClick = onClick, onFocus = { focused = it }, label = caption)
                .tvFocusFrame(progress, CircleShape, glow = TvTheme.effects.focusGlow, borderColor = colors.accent)
                .glass(progress, idle = if (selected) GLASS_ON else GLASS_FILL),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint, size = 22.dp)
            if (!selected) Box(Modifier.size(24.dp).drawBehind { strike(tint) })
        }
        if (focused) {
            Box(Modifier.align(Alignment.TopCenter).offset(y = TOGGLE_SIZE + 4.dp).wrapContentSize(unbounded = true)) {
                Text(caption, style = TvTheme.type.label, color = colors.onBackground.copy(alpha = 0.86f), maxLines = 1)
            }
        }
    }
}

/** Tachado diagonal del interruptor apagado. */
private fun DrawScope.strike(color: Color) {
    drawLine(color, Offset(size.width * 0.12f, size.height * 0.88f), Offset(size.width * 0.88f, size.height * 0.12f), strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
}

/** Relleno de cristal que se vuelve plata con el foco; interpolado en la fase de dibujo (no recompone). */
private fun Modifier.glass(progress: State<Float>, idle: Color = GLASS_FILL): Modifier = this
    .drawBehind { drawRoundRect(lerp(idle, ACCENT_FILL, progress.value), cornerRadius = CornerRadius(size.height / 2)) }
    .border(1.dp, GLASS_EDGE, CircleShape)

/** Píldora pequeña junto a la línea de estado: «VIDEO OFICIAL» o «BUSCANDO VIDEO». */
@Composable
internal fun StageBadge(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .border(1.dp, GLASS_EDGE_STRONG, CircleShape)
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(text, style = TvTheme.type.label, color = OndaraTheme.colors.onBackground, maxLines = 1)
    }
}

/** Punto de «en directo» delante de la línea de estado. */
@Composable
internal fun StageDot(color: Color, size: Dp = 8.dp) {
    Box(Modifier.size(size).drawBehind { drawCircle(color) })
}

@Composable
internal fun StageGap(height: Dp) = Spacer(Modifier.height(height))

private const val CROSSFADE_MS = 700
private const val LEFT_END = 0.66f
private const val BOTTOM_START = 0.42f
private const val RIGHT_START = 0.46f
private val PLAY_SIZE = 62.dp
private val ICON_SIZE = 48.dp
private val TOGGLE_SIZE = 44.dp
private val GLASS_ON = Color.White.copy(alpha = 0.24f)
private val GLASS_FILL = Color.White.copy(alpha = 0.12f)
private val ACCENT_FILL = Color(0xFFE8E8EC)
private val GLASS_EDGE = Color.White.copy(alpha = 0.16f)
private val GLASS_EDGE_STRONG = Color.White.copy(alpha = 0.32f)

/** Portada desenfocada al 78 % de brillo; los velos completan el contraste 4,5:1 del texto blanco. */
private val DIM = vividDim(0.78f)

/**
 * Filtro para los fondos de portada desenfocada: más saturación (las portadas reales suelen ser oscuras y, ya
 * desenfocadas, quedaban casi negras) y menos brillo para que el texto blanco encima se lea. Una matriz por píxel en la
 * GPU, sobre una textura de 64 px: coste despreciable.
 */
internal fun vividDim(brightness: Float, saturation: Float = BACKDROP_SATURATION): ColorFilter {
    val matrix = ColorMatrix().apply { setToSaturation(saturation) }
    matrix *= ColorMatrix().apply { setToScale(brightness, brightness, brightness, 1f) }
    return ColorFilter.colorMatrix(matrix)
}

private const val BACKDROP_SATURATION = 1.6f
