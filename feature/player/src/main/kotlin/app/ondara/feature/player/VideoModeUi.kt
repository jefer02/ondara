package app.ondara.feature.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.SurfaceTexture
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.ondara.core.designsystem.component.OndaraIconButton
import app.ondara.core.designsystem.component.OndaraSheet
import app.ondara.core.designsystem.component.SettingRow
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

internal val PlayerUiState.showMusicVideo: Boolean
    get() = when (val mode = videoMode) {
        is VideoModeState.Loading -> mode.songId == player.current?.id
        is VideoModeState.Playing -> mode.songId == player.current?.id
        else -> false
    }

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
        onDispose {
            lifecycle.removeObserver(observer)
            callback(PlayerEvent.VideoVisible(false))
        }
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
    val sizeState = rememberUpdatedState(size)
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
                // El recorte depende del tamaño de la vista: se recalcula al girar o al pasar a pantalla completa.
                addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> (v as TextureView).crop(sizeState.value.first, sizeState.value.second) }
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
    var picker by remember { mutableStateOf(false) }
    Box(
        modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(OndaraTheme.shapes.large).background(Color.Black.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center,
    ) {
        if (!fullscreen) VideoSurfaceView(state, onEvent, Modifier.fillMaxSize())
        when (state.videoMode) {
            is VideoModeState.Loading -> Text("Cargando vídeo…", style = OndaraTheme.type.caption, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
            is VideoModeState.Error -> Text("No se pudo cargar el vídeo", style = OndaraTheme.type.caption, color = Color.White.copy(alpha = 0.8f), maxLines = 1)
            else -> Unit
        }
        if (state.videoMode is VideoModeState.Playing) {
            if (state.videoQualities.isNotEmpty()) {
                OndaraIconButton(
                    OndaraIcons.Settings, "Calidad del vídeo", { picker = true },
                    Modifier.align(Alignment.TopEnd), tint = Color.White, size = 20.dp, container = Color.Black.copy(alpha = 0.62f),
                )
            }
            OndaraIconButton(
                OndaraIcons.Expand, "Ver el vídeo en pantalla completa", onFullscreen,
                Modifier.align(Alignment.BottomEnd), tint = Color.White, size = 20.dp, container = Color.Black.copy(alpha = 0.62f),
            )
        }
    }
    if (picker) VideoQualitySheet(state, onEvent) { picker = false }
}

/** Selector de calidad del modo vídeo: Automática + cada altura disponible. Se guarda en los ajustes. */
@Composable
private fun VideoQualitySheet(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, onDismiss: () -> Unit) {
    val current = state.settings.videoQuality
    OndaraSheet(onDismiss, title = "Calidad del vídeo") {
        val options = listOf(0) + state.videoQualities
        options.forEach { height ->
            val label = if (height == 0) "Automática" else "${height}p"
            val detail = when {
                height == 0 -> "La mejor disponible hasta 1080p"
                height >= 1080 -> "Full HD · más datos"
                height >= 720 -> "HD"
                else -> "Ahorra datos y carga antes"
            }
            SettingRow(label, subtitle = detail, onClick = {
                onEvent(PlayerEvent.VideoQuality(height))
                onDismiss()
            }, trailing = if (height == current) ({ Icon(OndaraIcons.Check, "Seleccionada", tint = OndaraTheme.colors.accent, size = 20.dp) }) else null)
        }
        Spacer(Modifier.height(OndaraTheme.spacing.lg))
    }
}

/**
 * Vídeo a pantalla completa: fondo negro, vídeo con su proporción real, barras del sistema ocultas y
 * orientación horizontal si el vídeo es apaisado. Atrás o ✕ vuelven al cuadro.
 */
@Composable
internal fun VideoFullscreen(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, onExit: () -> Unit) {
    val activity = LocalView.current.context.findActivity()
    val landscape = state.videoAspect() >= 1f
    // Si el modo vídeo se apaga o falla, se sale solo.
    if (state.videoMode !is VideoModeState.Playing && state.videoMode !is VideoModeState.Loading) {
        LaunchedEffect(Unit) { onExit() }
    }
    DisposableEffect(activity, landscape) {
        val previous = activity?.requestedOrientation
        if (landscape) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (previous != null) activity.requestedOrientation = previous }
    }
    // Ventana propia (Dialog) encima de toda la app: sin las esquinas redondeadas del reproductor y con
    // las barras del sistema ocultas de verdad, también en la zona del recorte de la cámara.
    Dialog(onDismissRequest = onExit, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val dialogView = LocalView.current
        DisposableEffect(dialogView) {
            val window = (dialogView.parent as? DialogWindowProvider)?.window
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
            if (window != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
            }
            val controller = window?.let { WindowCompat.getInsetsController(it, dialogView) }
            controller?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
            onDispose { }
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            // Caja con la proporción real del vídeo, lo más grande posible sin recortar ni estirar.
            VideoSurfaceView(state, onEvent, Modifier.aspectRatio(state.videoAspect(), matchHeightConstraintsFirst = landscape))
            OndaraIconButton(
                OndaraIcons.Shrink, "Salir de pantalla completa", onExit,
                Modifier.align(Alignment.TopEnd).padding(OndaraTheme.spacing.md), tint = Color.White,
            )
        }
    }
}

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Selector discreto "Canción · Vídeo": dos segmentos pequeños de vidrio translúcido. Solo se compone si la
 * canción tiene vídeo (o el modo ya está activo); sin vídeo no aparece, ni siquiera deshabilitado.
 */
@Composable
internal fun VideoModeToggle(state: PlayerUiState, onEvent: (PlayerEvent) -> Unit, foreground: Color, modifier: Modifier = Modifier) {
    // En error el cuadro muestra el motivo y «Vídeo» sigue marcado: tocar «Canción» sale del modo.
    val active = state.videoMode.requested && state.videoMode !is VideoModeState.Unavailable
    AnimatedVisibility(state.videoAvailable || active, modifier, enter = fadeIn(), exit = fadeOut()) {
        val backdrop = if (foreground.luminance() > .45f) Color.Black else Color.White
        Row(Modifier.clip(OndaraTheme.shapes.control).background(backdrop.copy(alpha = .66f))
            .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Segment("Canción", !active, foreground) { if (active) onEvent(PlayerEvent.ToggleVideoMode) }
            Segment("Vídeo", active, foreground, loading = state.videoMode is VideoModeState.Loading) { if (!active) onEvent(PlayerEvent.ToggleVideoMode) }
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
        Text(notice.orEmpty(), Modifier.padding(top = OndaraTheme.spacing.xs), style = OndaraTheme.type.caption, color = foreground, maxLines = 1)
    }
}

@Composable
private fun Segment(label: String, selected: Boolean, foreground: Color, loading: Boolean = false, onClick: () -> Unit) {
    // Zona táctil de 48 dp; la píldora visible es compacta (28 dp) para que el selector sea discreto.
    Box(
        Modifier.heightIn(min = OndaraTheme.spacing.touch).pressable(onClick = onClick)
            .semantics { role = Role.Tab; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 28.dp).clip(OndaraTheme.shapes.control)
                .background(foreground.copy(alpha = if (selected) (if (loading) 0.16f else 0.2f) else 0.07f))
                .padding(horizontal = OndaraTheme.spacing.md, vertical = OndaraTheme.spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (label == "Vídeo") Icon(OndaraIcons.Video, null, tint = foreground, size = 12.dp)
            Text(
                if (label == "Vídeo") " $label" else label,
                style = OndaraTheme.type.label, color = foreground, maxLines = 1,
            )
        }
    }
}
