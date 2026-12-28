package app.ondara.tv.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.tvui.FocusOnEnterEffect
import app.ondara.core.tvui.TvButton
import app.ondara.core.tvui.TvTheme
import kotlinx.coroutines.delay

/** Lo que se ve del código: sin la clave ni nada más del emparejamiento. */
data class TvPairingUi(val deviceName: String, val code: String, val expiresAtMs: Long)

/**
 * Código de emparejamiento encima de cualquier pantalla: grande, separado en dos grupos de tres para leerlo de lejos,
 * con la cuenta atrás. El foco entra en «Cancelar» y no sale del diálogo; Atrás también cancela (cuenta como intento).
 * El código solo se dibuja: no se registra en ningún sitio.
 */
@Composable
fun TvPairingDialog(pairing: TvPairingUi, onCancel: () -> Unit, now: () -> Long = System::currentTimeMillis) {
    val density = LocalDensity.current
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalDensity provides density) { PairingBody(pairing, onCancel, now) }
    }
}

@Composable
internal fun PairingBody(pairing: TvPairingUi, onCancel: () -> Unit, now: () -> Long) {
    val cancel = remember { FocusRequester() }
    val colors = OndaraTheme.colors
    Column(
        Modifier
            .widthIn(min = 560.dp, max = 720.dp)
            .semantics { paneTitle = "Conectar un teléfono" }
            .background(colors.surface, RoundedCornerShape(28.dp))
            .padding(horizontal = 44.dp, vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(72.dp).background(colors.surfaceHigh, CircleShape), contentAlignment = Alignment.Center) {
            Icon(OndaraIcons.Cast, contentDescription = null, tint = colors.accent, size = 34.dp)
        }
        Spacer(Modifier.height(20.dp))
        Text("Conectar «${pairing.deviceName}»", style = TvTheme.type.title, color = colors.onBackground, maxLines = 1)
        Spacer(Modifier.height(8.dp))
        Text("Escribe este código en Ondara de tu teléfono", style = TvTheme.type.body, color = colors.onMuted)
        Spacer(Modifier.height(28.dp))
        CodeDigits(pairing.code)
        Spacer(Modifier.height(20.dp))
        Countdown(pairing.expiresAtMs, now)
        Spacer(Modifier.height(28.dp))
        TvButton("Cancelar", onCancel, Modifier.focusRequester(cancel))
    }
    FocusOnEnterEffect(cancel)
}

@Composable
private fun CodeDigits(code: String) {
    val colors = OndaraTheme.colors
    // TalkBack lo lee dígito a dígito.
    Row(
        Modifier.clearAndSetSemantics { contentDescription = "Código ${code.toList().joinToString(" ")}" },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        code.forEachIndexed { index, digit ->
            if (index == code.length / 2) Spacer(Modifier.width(18.dp))
            Box(
                Modifier.size(width = 64.dp, height = 84.dp).background(colors.surfaceHigh, RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    digit.toString(),
                    style = TvTheme.type.display.copy(fontSize = 48.sp, fontFeatureSettings = TABULAR),
                    color = colors.onBackground,
                )
            }
        }
    }
}

/** Solo este texto se recompone cada segundo. */
@Composable
private fun Countdown(expiresAtMs: Long, now: () -> Long) {
    var left by remember(expiresAtMs) { mutableLongStateOf(((expiresAtMs - now()) / 1000).coerceAtLeast(0)) }
    LaunchedEffect(expiresAtMs) {
        while (left > 0) {
            delay(1_000)
            left = ((expiresAtMs - now()) / 1000).coerceAtLeast(0)
        }
    }
    val text = if (left > 0) "Caduca en ${left / 60}:${(left % 60).toString().padStart(2, '0')}" else "El código caducó"
    Text(text, style = TvTheme.type.label, color = OndaraTheme.colors.onMuted)
}

private const val TABULAR = "tnum"
