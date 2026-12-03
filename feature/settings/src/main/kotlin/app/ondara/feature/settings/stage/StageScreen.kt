// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara · audiolab/stage/StageRoom.kt
package app.ondara.feature.settings.stage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.ondara.core.designsystem.component.*
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.model.*
import app.ondara.core.ui.Nav
import app.ondara.feature.settings.*

@Composable
fun StageScreen(onNavigate: (Nav) -> Unit, vm: AudioEffectsViewModel = hiltViewModel()) {
    val state by vm.state.collectAsStateWithLifecycle()
    StageContent(state.effects, vm::onEvent, onNavigate)
}

@Composable
internal fun StageContent(effects: AudioEffectsState, event: (AudioEffectsEvent) -> Unit, onNavigate: (Nav) -> Unit) {
    val s = effects.spatial
    fun update(value: SpatialEffects) = event(AudioEffectsEvent.Spatial(value))
    ScreenScaffold("Escenario 3D", onBack = { onNavigate(Nav.Back) }) {
        item { EngineToggle("Procesamiento de audio", effects.enabled) { event(AudioEffectsEvent.Enable(it)) } }
        item { EngineToggle("Posicionar la fuente estéreo", s.stageEnabled) { update(s.copy(stageEnabled = it)) } }
        item { StageRoom(s) { x, z -> update(s.copy(stageX = x, stageZ = z)) } }
        item { EngineSlider("Izquierda / derecha", s.stageX, -1f..1f, 0, "") { update(s.copy(stageX = it.toFloat())) } }
        item { EngineSlider("Altura", s.stageY, 0f..1f, 0, "") { update(s.copy(stageY = it.toFloat())) } }
        item { EngineSlider("Cerca / lejos", s.stageZ, -1f..1f, 0, "") { update(s.copy(stageZ = it.toFloat())) } }
    }
}

@Composable
private fun StageRoom(s: SpatialEffects, move: (Float, Float) -> Unit) {
    val colors = OndaraTheme.colors
    val moveLatest by rememberUpdatedState(move)
    val box = remember { StageBox() }
    Canvas(Modifier.fillMaxWidth().padding(horizontal = OndaraTheme.spacing.screen).height(380.dp)
        .clip(RoundedCornerShape(26.dp)).background(colors.surface)
        .pointerInput(s.stageY) {
            val view = StageView(Size(size.width.toFloat(), size.height.toFloat()), box, DefaultCameraYaw, DefaultCameraPitch)
            detectDragGestures { change, _ ->
                view.onLevel(change.position, s.stageY)?.let { (x, z) ->
                    change.consume()
                    moveLatest(x.coerceIn(-1f, 1f), z.coerceIn(-1f, 1f))
                }
            }
        }) {
        val view = StageView(size, box, DefaultCameraYaw, DefaultCameraPitch)
        for (i in 0..8) {
            val t = i / 4f - 1f
            drawLine(colors.outline, view.project(t, 0f, -1f).point, view.project(t, 0f, 1f).point)
            drawLine(colors.outline, view.project(-1f, 0f, t).point, view.project(1f, 0f, t).point)
        }
        for (x in listOf(-1f, 1f)) for (z in listOf(-1f, 1f)) {
            val top = view.project(x, 1f, z).point
            drawLine(colors.outline, view.project(x, 0f, z).point, top)
            if (x < 0) drawLine(colors.outline, top, view.project(1f, 1f, z).point)
            if (z < 0) drawLine(colors.outline, top, view.project(x, 1f, 1f).point)
        }
        val floor = view.project(s.stageX, 0f, s.stageZ).point
        val source = view.project(s.stageX, s.stageY, s.stageZ).point
        drawLine(colors.accent, floor, source, 2.dp.toPx())
        drawCircle(colors.accent, 6.dp.toPx(), floor, style = Stroke(1.dp.toPx()))
        drawCircle(colors.accent, 11.dp.toPx(), source)
    }
}
