package app.ondara.feature.player

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.rememberHaptics
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.PlayerState
import app.ondara.core.ui.LocalPlaybackDevice
import app.ondara.core.ui.MiniPlayer
import app.ondara.core.ui.Nav
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun coverBoundsTransform(): androidx.compose.animation.BoundsTransform {
    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    return remember(motion, lite) {
        androidx.compose.animation.BoundsTransform { _, _ -> motion.sharedCover(lite) }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun Modifier.playerSharedBounds(
    sharedScope: SharedTransitionScope,
    key: String,
    visibilityScope: AnimatedVisibilityScope,
): Modifier {
    if (OndaraTheme.motion.reduced) return this
    return with(sharedScope) {
        this@playerSharedBounds.sharedBounds(
            rememberSharedContentState(key), visibilityScope, boundsTransform = coverBoundsTransform(),
        )
    }
}

internal const val KEY_ARTWORK = "player-artwork"
internal const val KEY_TITLE = "player-title"
internal const val KEY_PLAY = "player-play"

/** Ranuras de letra que inyecta :app desde :feature:lyrics. */
class LyricsSlots(
    val full: @Composable (Modifier, () -> Unit) -> Unit,
    val currentLine: @Composable (Modifier) -> Unit,
    val preview: @Composable (Modifier) -> Unit,
    val syncedLine: @Composable () -> String = { "" },
)

/**
 * Mini-reproductor ↔ reproductor completo con `SharedTransitionLayout`.
 *
 * La portada, el título y el botón de play viajan como elementos compartidos. La transición la
 * conduce un `SeekableTransitionState`: el arrastre vertical fija su progreso (`seekTo`), por lo que
 * es interrumpible y reversible a mitad de camino; al soltar, un spring la lleva al extremo.
 *
 * @param lyrics contenido de la vista de letra (lo inyecta `:app` desde `:feature:lyrics`).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun PlayerHost(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    miniPadding: PaddingValues,
    onNavigate: (Nav) -> Unit,
    lyrics: LyricsSlots,
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val player = state.player
    if (player.current == null) return

    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    val settle = remember(motion, lite) { motion.playerSettle<Float>(lite) }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val seekable = remember { SeekableTransitionState(expanded) }
    val transition = rememberTransition(seekable, label = "player")
    val screenHeight = LocalWindowInfo.current.containerSize.height.toFloat().coerceAtLeast(1f)
    val currentExpanded by rememberUpdatedState(expanded)
    var dragFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(expanded, motion.reduced) {
        if (seekable.currentState != expanded || seekable.targetState != expanded) {
            seekable.animateTo(expanded, settle)
        }
    }
    BackHandler(enabled = expanded) { onExpandedChange(false) }

    // Gesto compartido por ambos estados: arrastrar hacia arriba expande, hacia abajo colapsa.
    val dragModifier = Modifier.pointerInput(screenHeight, motion, settle) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            dragFraction = 0f
            fun move(amount: Float) {
                val delta = if (currentExpanded) amount else -amount
                dragFraction = (dragFraction + delta / (screenHeight * 0.7f)).coerceIn(0f, 1f)
                if (!motion.reduced) {
                    val fraction = dragFraction
                    scope.launch { seekable.seekTo(fraction, targetState = !currentExpanded) }
                }
            }
            val start = awaitVerticalTouchSlopOrCancellation(down.id) { change, overSlop ->
                // El gesto opuesto queda disponible para el scroll del reproductor completo.
                if ((currentExpanded && overSlop > 0f) || (!currentExpanded && overSlop < 0f)) {
                    change.consume()
                    move(overSlop)
                }
            }
            if (start != null) {
                val completed = verticalDrag(start.id) { change ->
                    move(change.positionChange().y)
                    change.consume()
                }
                val target = if (completed && dragFraction * screenHeight * 0.7f >= 56.dp.toPx()) !currentExpanded else currentExpanded
                if (target != currentExpanded) {
                    haptics.edge()
                    onExpandedChange(target)
                } else {
                    scope.launch {
                        seekable.animateTo(target, settle)
                    }
                }
            }
        }
    }

    // Con un televisor conectado, el mismo reproductor muestra lo que suena allí y dice dónde (decisión 170).
    CompositionLocalProvider(LocalPlaybackDevice provides state.remote) {
        SharedTransitionLayout(modifier.fillMaxSize()) {
            transition.AnimatedContent(
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    when {
                        motion.reduced -> EnterTransition.None togetherWith ExitTransition.None
                        !targetState && !lite ->
                            (EnterTransition.None togetherWith slideOutVertically(motion.playerSettle(lite)) { it })
                                .apply { targetContentZIndex = -1f }
                        else -> fadeIn(motion.navigationFade(entering = true)) togetherWith fadeOut(motion.navigationFade())
                    }
                },
                contentAlignment = Alignment.BottomCenter,
            ) { isExpanded ->
                if (isExpanded) {
                    FullPlayer(
                        state = state,
                        onEvent = viewModel::onEvent,
                        positionFlow = viewModel.positionFlow(),
                        onCollapse = { onExpandedChange(false) },
                        onNavigate = { onExpandedChange(false); onNavigate(it) },
                        lyrics = lyrics,
                        sharedScope = this@SharedTransitionLayout,
                        visibilityScope = this,
                        dragModifier = dragModifier,
                        active = expanded,
                    )
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                        val width = if (OndaraTheme.mochyChrome) Modifier.widthIn(max = 600.dp) else Modifier
                        AnimatedMiniPlayer(
                            player = player,
                            positionMs = viewModel::positionMs,
                            onToggle = { viewModel.onEvent(PlayerEvent.TogglePlay) },
                            onNext = { viewModel.onEvent(PlayerEvent.Next) },
                            onExpand = { onExpandedChange(true) },
                            sharedScope = this@SharedTransitionLayout,
                            visibilityScope = this@AnimatedContent,
                            modifier = width.padding(miniPadding).then(dragModifier),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AnimatedMiniPlayer(
    player: PlayerState,
    positionMs: () -> Long,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onExpand: () -> Unit,
    sharedScope: SharedTransitionScope,
    visibilityScope: AnimatedVisibilityScope,
    modifier: Modifier = Modifier,
) {
    if (player.current == null) return
    var progress by remember { mutableFloatStateOf(0f) }
    val lite = OndaraTheme.lite
    val cupertino = OndaraTheme.cupertinoChrome
    LaunchedEffect(player.durationMs, player.isPlaying, lite, cupertino) {
        if (cupertino) return@LaunchedEffect
        fun update() { progress = if (player.durationMs > 0) positionMs().toFloat() / player.durationMs else 0f }
        update()
        // En pausa la barra apenas cambia (solo con un seek externo): una consulta por segundo basta y no se
        // despierta el reloj de fotogramas. En modo ligero, 4 por segundo (la barra avanza < 1 px entre ellas).
        while (true) {
            when {
                !player.isPlaying -> { delay(PAUSED_PROGRESS_MS); update() }
                lite -> { delay(LITE_PROGRESS_MS); update() }
                else -> withFrameMillis { update() }
            }
        }
    }
    with(sharedScope) {
        MiniPlayer(
            player = player,
            progress = { progress },
            onToggle = onToggle,
            onNext = onNext,
            onExpand = onExpand,
            modifier = modifier,
            artworkModifier = Modifier.sharedElement(rememberSharedContentState(KEY_ARTWORK), visibilityScope, boundsTransform = coverBoundsTransform()),
            titleModifier = Modifier.playerSharedBounds(this, KEY_TITLE, visibilityScope),
            playModifier = Modifier.playerSharedBounds(this, KEY_PLAY, visibilityScope),
        )
    }
}

private const val LITE_PROGRESS_MS = 250L
private const val PAUSED_PROGRESS_MS = 1_000L
