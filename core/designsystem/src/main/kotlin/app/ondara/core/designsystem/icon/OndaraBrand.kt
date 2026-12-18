package app.ondara.core.designsystem.icon

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.OndaraTheme

/**
 * Marca de Ondara («Espira»): una «O» que se enrolla como la cresta de una ola. La fuente de verdad es
 * `branding/scripts/build_brand.py`; estas rutas son copia literal (lienzo de 108 u, envolvente de 48 u en (54, 54)).
 */
object OndaraBrand {
    /** Contorno relleno de la marca. */
    const val MARK_PATH = "M37.24 70.98 A22.75 22.75 0 1 1 77.28 50.96 A15.5 15.5 0 0 1 47.52 59.64 " +
        "A5.25 5.25 0 0 1 57.6 56.7 A5 5 0 0 0 67.2 53.9 A12.25 12.25 0 1 0 45.64 64.68 A5.25 5.25 0 0 1 37.24 70.98 Z"

    /** Línea central de la banda; con un trazo de [BAND] y remates redondos coincide con [MARK_PATH]. */
    const val CENTER_PATH = "M41.44 67.83 A17.5 17.5 0 1 1 72.24 52.43 A10.25 10.25 0 0 1 52.56 58.17"
    const val BAND = 10.5f

    /** Fracción del recorrido en la que la subida llega a la cresta (punto T). */
    const val CREST = 0.6555f

    /** Duración del trazado (subida + giro) y del asentamiento, como el ícono animado del splash. */
    const val DRAW_MS = 640
    const val SETTLE_MS = 180

    /** Marca como icono (encuadrada en su envolvente de 48 u), para `Icon()` a 24 dp. */
    val Mark: ImageVector by lazy {
        ImageVector.Builder("OndaraMark", 24.dp, 24.dp, 48f, 48f)
            .addGroup(translationX = -30f, translationY = -30f)
            .addPath(addPathNodes(MARK_PATH), fill = SolidColor(Color.Black))
            .clearGroup()
            .build()
    }
}

/**
 * La marca dibujándose: la banda se traza desde la punta hasta la cresta y se enrolla (640 ms, velocidad constante,
 * igual que el splash de Android 12+) y después se asienta de 0,96 a 1. Con movimiento reducido o [animate] en
 * `false` aparece completa. El recorte del trazo reutiliza dos `Path` (sin asignaciones por fotograma).
 *
 * @param onDrawn se llama al terminar (también si no se anima).
 */
@Composable
fun OndaraBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    color: Color = OndaraTheme.colors.onBackground,
    animate: Boolean = true,
    contentDescription: String? = "Logotipo de Ondara",
    onDrawn: () -> Unit = {},
) {
    val reduced = OndaraTheme.motion.reduced
    val draw = remember { Animatable(if (animate && !reduced) 0f else 1f) }
    val settle = remember { Animatable(if (animate && !reduced) .96f else 1f) }
    LaunchedEffect(reduced) {
        if (reduced) {
            draw.snapTo(1f)
            settle.snapTo(1f)
        } else if (draw.value < 1f) {
            draw.animateTo(1f, tween(OndaraBrand.DRAW_MS, easing = LinearEasing))
            settle.animateTo(1f, tween(OndaraBrand.SETTLE_MS, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)))
        }
        onDrawn()
    }
    val center = remember { PathParser().parsePathString(OndaraBrand.CENTER_PATH).toPath() }
    val measure = remember { PathMeasure().apply { setPath(center, false) } }
    val segment = remember { Path() }
    val stroke = remember { Stroke(OndaraBrand.BAND, cap = StrokeCap.Round) }
    Canvas(
        modifier.size(size).then(
            if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier,
        ),
    ) {
        // La envolvente de 48 u ocupa todo el lienzo.
        val unit = this.size.minDimension / 48f
        scale(unit * settle.value, pivot = androidx.compose.ui.geometry.Offset(this.size.width / 2f, this.size.height / 2f)) {
            translate(this@Canvas.size.width / 2f - 54f, this@Canvas.size.height / 2f - 54f) {
                segment.reset()
                measure.getSegment(0f, measure.length * draw.value, segment, true)
                drawPath(segment, color, style = stroke)
            }
        }
    }
}
