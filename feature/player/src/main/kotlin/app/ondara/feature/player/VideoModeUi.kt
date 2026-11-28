package app.ondara.feature.player

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.VideoModeState
import kotlinx.coroutines.delay

/** Duración del cruce al primer fotograma del vídeo. */
private const val VIDEO_FADE_MS = 300
private const val NOTICE_MS = 2_500L

/**
 * Capa del vídeo completo sobre el fondo de Cine. Mientras carga es transparente (se ve el fondo actual, nunca
 * negro); con el primer fotograma ([VideoModeState.Playing]) entra con un fundido de 300 ms. Además pausa el
 * vídeo cuando la app pasa a segundo plano y lo re-sincroniza al volver.
 */
@Composable
internal fun VideoModeLayer(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, modifier: Modifier = Modifier) {
    val callback by rememberUpdatedState(onEvent)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> callback(PlayerEvent.VideoVisible(true))
                Lifecycle.Event.ON_STOP -> callback(PlayerEvent.VideoVisible(false))
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (!state.videoMode.requested) return
    val playing = state.videoMode is VideoModeState.Playing
    val opacity by animateFloatAsState(if (playing) 1f else 0f, tween(if (OndaraTheme.motion.reduced) 0 else VIDEO_FADE_MS), label = "video")
    val size = state.videoSize
    val target = remember { arrayOfNulls<Surface>(1) }
    DisposableEffect(Unit) {
        onDispose {
            callback(PlayerEvent.VideoSurface(null))
            target[0]?.release()
            target[0] = null
        }
    }
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, w: Int, h: Int) {
                        target[0] = Surface(texture)
                        callback(PlayerEvent.VideoSurface(target[0]))
                    }
                    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, w: Int, h: Int) = Unit
                    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
                    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                        callback(PlayerEvent.VideoSurface(null))
                        target[0]?.release()
                        target[0] = null
                        return true
                    }
                }
            }
        },
        update = { it.crop(size.first, size.second) },
        modifier = modifier.graphicsLayer { alpha = opacity },
    )
}

/**
 * Selector discreto "Canción · Vídeo": dos segmentos pequeños de vidrio translúcido. Solo se compone si la
 * canción tiene vídeo (o el modo ya está activo); sin vídeo no aparece, ni siquiera deshabilitado.
 */
@Composable
internal fun VideoModeToggle(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, modifier: Modifier = Modifier) {
    val active = state.videoMode is VideoModeState.Playing || state.videoMode is VideoModeState.Loading
    AnimatedVisibility(state.videoAvailable || active, modifier, enter = fadeIn(), exit = fadeOut()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Segment("Canción", !active) { if (active) onEvent(PlayerEvent.ToggleVideoMode) }
            Segment("Vídeo", active, loading = state.videoMode is VideoModeState.Loading) { if (!active) onEvent(PlayerEvent.ToggleVideoMode) }
        }
    }
    val notice = state.videoNotice
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(NOTICE_MS)
            onEvent(PlayerEvent.VideoNoticeShown)
        }
    }
    AnimatedVisibility(notice != null, enter = fadeIn(), exit = fadeOut()) {
        Text(notice.orEmpty(), Modifier.padding(top = OndaraTheme.spacing.xs), style = OndaraTheme.type.caption, color = Color.White, maxLines = 1)
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, loading: Boolean = false, onClick: () -> Unit) {
    // Zona táctil de 48 dp; la píldora visible es compacta (28 dp) para que el selector sea discreto.
    Box(
        Modifier.heightIn(min = OndaraTheme.spacing.touch).pressable(onClick = onClick)
            .semantics { role = Role.Tab; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 28.dp).clip(OndaraTheme.shapes.control)
                .background(Color.White.copy(alpha = if (selected) (if (loading) 0.22f else 0.3f) else 0.1f))
                .padding(horizontal = OndaraTheme.spacing.md, vertical = OndaraTheme.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (label == "Vídeo") Icon(OndaraIcons.Video, null, tint = Color.White, size = 12.dp)
            Text(
                if (label == "Vídeo") " $label" else label,
                style = OndaraTheme.type.label, color = Color.White.copy(alpha = if (selected) 1f else 0.7f), maxLines = 1,
            )
        }
    }
}
