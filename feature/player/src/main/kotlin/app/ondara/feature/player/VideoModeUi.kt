package app.ondara.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ondara.core.designsystem.component.OndaraIconButton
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

/** Pausa el vídeo cuando la app pasa a segundo plano y lo re-sincroniza al volver. */
@Composable
internal fun VideoModeLifecycle(onEvent: (PlayerEvent) -> Unit) {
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
}

/**
 * Superficie del vídeo (un `TextureView`). Solo debe haber una compuesta a la vez (cuadro o pantalla
 * completa); al desaparecer suelta su superficie **solo si sigue siendo la actual**, para que la de la otra
 * vista no se pierda si llega antes. Entra con un fundido de 300 ms con el primer fotograma.
 */
@Composable
private fun VideoSurfaceView(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, modifier: Modifier = Modifier) {
    val callback by rememberUpdatedState(onEvent)
    val playing = state.videoMode is VideoModeState.Playing
    val opacity by animateFloatAsState(if (playing) 1f else 0f, tween(if (OndaraTheme.motion.reduced) 0 else VIDEO_FADE_MS), label = "video")
    val size = state.videoSize
    val target = remember { arrayOfNulls<Surface>(1) }
    fun release() {
        target[0]?.let {
            callback(PlayerEvent.VideoSurfaceGone(it))
            it.release()
        }
        target[0] = null
    }
    DisposableEffect(Unit) { onDispose { release() } }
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
                        release()
                        return true
                    }
                }
            }
        },
        update = { it.crop(size.first, size.second) },
        modifier = modifier.graphicsLayer { alpha = opacity },
    )
}

/** Proporción del vídeo (ancho / alto); 16:9 mientras se desconoce. */
private fun PlayerUiState.videoAspect(): Float =
    videoSize.let { (w, h) -> if (w > 0 && h > 0) w.toFloat() / h else 16f / 9f }

/**
 * Modo vídeo en un cuadro 16:9 con esquinas redondeadas (en lugar de ocupar todo el fondo), con el botón de
 * ampliar a pantalla completa. Mientras carga se ve la portada atenuada y "Cargando vídeo…".
 */
@Composable
internal fun VideoModeCard(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, fullscreen: Boolean, onFullscreen: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(OndaraTheme.shapes.large).background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        if (!fullscreen) VideoSurfaceView(state, onEvent, Modifier.fillMaxSize())
        when (state.videoMode) {
            is VideoModeState.Loading -> Text("Cargando vídeo…", style = OndaraTheme.type.caption, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
            is VideoModeState.Error -> Text("No se pudo cargar el vídeo", style = OndaraTheme.type.caption, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
            else -> Unit
        }
        if (state.videoMode is VideoModeState.Playing) {
            OndaraIconButton(
                OndaraIcons.Expand, "Ver el vídeo en pantalla completa", onFullscreen,
                Modifier.align(Alignment.BottomEnd), tint = Color.White, size = 20.dp,
            )
        }
    }
}

/**
 * Vídeo a pantalla completa: fondo negro, vídeo con su proporción real, barras del sistema ocultas y
 * orientación horizontal si el vídeo es apaisado. Atrás o ✕ vuelven al cuadro.
 */
@Composable
internal fun VideoFullscreen(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, onExit: () -> Unit) {
    val view = LocalView.current
    val activity = view.context.findActivity()
    BackHandler(onBack = onExit)
    val landscape = state.videoAspect() >= 1f
    DisposableEffect(activity, landscape) {
        val window = activity?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val previous = activity?.requestedOrientation
        controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller?.hide(WindowInsetsCompat.Type.systemBars())
        if (landscape) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose {
            controller?.show(WindowInsetsCompat.Type.systemBars())
            if (previous != null) activity.requestedOrientation = previous
        }
    }
    // Si el modo vídeo se apaga o falla, se sale solo.
    if (state.videoMode !is VideoModeState.Playing && state.videoMode !is VideoModeState.Loading) {
        LaunchedEffect(Unit) { onExit() }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.Center) {
        VideoSurfaceView(state, onEvent, Modifier.fillMaxWidth().aspectRatio(state.videoAspect(), matchHeightConstraintsFirst = !landscape))
        OndaraIconButton(
            OndaraIcons.Shrink, "Salir de pantalla completa", onExit,
            Modifier.align(Alignment.TopEnd).padding(OndaraTheme.spacing.md), tint = Color.White,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Selector discreto "Canción · Vídeo": dos segmentos pequeños de vidrio translúcido. Solo se compone si la
 * canción tiene vídeo (o el modo ya está activo); sin vídeo no aparece, ni siquiera deshabilitado.
 */
@Composable
internal fun VideoModeToggle(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, modifier: Modifier = Modifier) {
    // En error el cuadro muestra el motivo y «Vídeo» sigue marcado: tocar «Canción» sale del modo.
    val active = state.videoMode.requested && state.videoMode !is VideoModeState.Unavailable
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
