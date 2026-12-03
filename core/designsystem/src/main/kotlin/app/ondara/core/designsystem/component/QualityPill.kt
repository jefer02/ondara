package app.ondara.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import app.ondara.core.designsystem.theme.OndaraTheme

/**
 * Insignia de calidad propia de Ondara (REF 9‑C): píldora con borde de 1 dp y texto mono compacto, p. ej.
 * "Hi-Res 24/96" o "Lossless 16/44,1". Diseño original: **no** reproduce el logotipo "Hi-Res AUDIO" de la Japan
 * Audio Society (marca registrada con licencia de pago), ni sus colores dorado/negro.
 *
 * Mide ~22 dp de alto para no empujar los tiempos; el objetivo táctil llega a 48 dp porque Compose amplía la
 * prueba de toque de los nodos pequeños hasta `ViewConfiguration.minimumTouchTargetSize`.
 */
@Composable
fun QualityPill(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, color: Color = OndaraTheme.colors.onBackground) {
    val shape = RoundedCornerShape(percent = 50)
    Box(
        modifier
            .pressable(haptic = true, onClick = onClick)
            .semantics { contentDescription = "Calidad de audio: $text. Ver detalles" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .clip(shape)
                .border(1.dp, color.copy(alpha = .85f), shape)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(text, style = OndaraTheme.type.mono, color = color, maxLines = 1)
        }
    }
}
