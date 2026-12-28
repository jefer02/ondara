package app.ondara.feature.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.component.LocalSnackbar
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.component.pressable
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.domain.RemoteSession
import app.ondara.core.ui.LocalOpenDevices

/**
 * El reproductor de siempre con la franja «Sonando en TV del dormitorio» debajo, como Spotify. El diseño elegido no
 * cambia: solo se le quita la barra de navegación del sistema, que ahora queda bajo la franja.
 */
@Composable
internal fun RemoteDeviceFrame(remote: RemoteSession, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().background(OndaraTheme.colors.background)) {
        Box(Modifier.weight(1f).fillMaxWidth().consumeWindowInsets(WindowInsets.navigationBars)) { content() }
        RemoteDeviceStrip(remote)
    }
}

/** Franja del aparato donde suena: icono resaltado y nombre en acento; tocarla abre el selector de dispositivos. */
@Composable
private fun RemoteDeviceStrip(remote: RemoteSession) {
    val accent = OndaraTheme.colors.accent
    val open = LocalOpenDevices.current
    Row(
        Modifier.fillMaxWidth()
            .then(if (open != null) Modifier.pressable(onClickLabel = "Cambiar de dispositivo", onClick = open) else Modifier)
            .navigationBarsPadding()
            .heightIn(min = OndaraTheme.spacing.touch)
            .padding(horizontal = OndaraTheme.spacing.screen),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OndaraIcons.Cast, null, tint = accent, size = 18.dp)
        Spacer(Modifier.width(OndaraTheme.spacing.sm))
        Text(remote.label, Modifier.weight(1f), style = OndaraTheme.type.bodyStrong, color = accent, maxLines = 1)
    }
}

/** Funciones que solo existen cuando suena en el teléfono: con sesión se explican en vez de actuar. */
internal object RemoteOnly {
    const val SHUFFLE_REPEAT = "Aleatorio y repetir se eligen en el televisor mientras suena allí."
    const val TIMER = "El temporizador solo funciona cuando suena en este teléfono."
    const val EFFECTS = "El ecualizador y la calidad de audio son de este teléfono: no se aplican al televisor."
    const val QUEUE = "La cola del televisor se ordena desde el televisor. Toca una canción para saltar a ella."
}

/** Muestra [text] en la barra de avisos (o nada si no la hay, p. ej. en pruebas). */
@Composable
internal fun rememberRemoteNotice(): (String) -> Unit {
    val snackbar = LocalSnackbar.current
    return { text -> snackbar?.show(text) }
}
