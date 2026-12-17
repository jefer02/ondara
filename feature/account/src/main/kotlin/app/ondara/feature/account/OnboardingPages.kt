// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/setup/onboarding/OnboardingPages.kt (perfil, importar, aviso de desenfoque),
// LinkImportPage.kt y ReturningPages.kt.
package app.ondara.feature.account

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.ui.ProfileBadge

/** 1 · Crear perfil: nombre de usuario y foto sobre la tarjeta de identidad, que sigue la inclinación del teléfono. */
@Composable
internal fun ProfilePage(
    card: CardInfo,
    effects: Boolean,
    badge: ProfileBadge,
    onUsernameChange: (String) -> Unit,
    onPhotoClick: () -> Unit,
    onNext: () -> Unit,
) {
    OnboardingPage(
        icon = OndaraIcons.Person,
        title = "¡Creemos tu perfil!",
        brand = true,
        footer = {
            Text(
                "¡Ondara nunca almacenará tus datos en línea!", style = onbStyle(12.sp), color = Onb.Faint,
                modifier = Modifier.padding(start = 4.dp),
            )
            OnbButton("Siguiente", onNext, enabled = card.username.isNotBlank())
        },
    ) {
        OnbPrompt("¿cuál es tu nombre de usuario?")
        Spacer(Modifier.height(10.dp))
        OnbTextField(card.username, { onUsernameChange(it.take(MAX_USERNAME)) }, "usuario")
        Spacer(Modifier.height(24.dp))
        OnbPrompt("Añade una foto de perfil")
        Spacer(Modifier.height(12.dp))
        val tilt = rememberDeviceTilt(enabled = effects)
        val cardModifier = Modifier.graphicsLayer {
            rotationX = tilt.rotationX
            rotationY = tilt.rotationY
            cameraDistance = 14f * density
        }
        if (OndaraTheme.mochyChrome) {
            ProfileIdentity(badge.copy(name = card.username.trim()), card.cardNumber, card.joinedText, onPhotoClick, cardModifier)
        } else {
            ProfileIdCard(card, onPhotoClick = onPhotoClick, modifier = cardModifier)
        }
    }
}

internal const val MAX_USERNAME = 32

/** 3 · Importar: conectar YouTube Music o Spotify, pegar un enlace de playlist, u omitir. */
@Composable
internal fun ImportPage(
    youtube: String?,
    spotify: String?,
    link: String,
    importing: Boolean,
    message: String?,
    onLinkChange: (String) -> Unit,
    onImportLink: () -> Unit,
    onConnectYouTube: () -> Unit,
    onConnectSpotify: () -> Unit,
    onNext: () -> Unit,
) {
    OnboardingPage(
        icon = OndaraIcons.Import,
        title = "¿Traes tu música?",
        subtitle = "Conecta tus cuentas o pega el enlace de una playlist. Puedes hacerlo más tarde en Ajustes.",
        footer = {
            OnbButton(if (youtube != null || spotify != null) "Siguiente" else "Omitir", onNext,
                style = if (youtube != null || spotify != null) OnbButtonStyle.PRIMARY else OnbButtonStyle.SECONDARY)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ProviderCard("YouTube Music", youtube?.let { "Conectado · $it" } ?: "Biblioteca, playlists y me gusta", onConnectYouTube)
            ProviderCard("Spotify", spotify?.let { "Conectado · $it" } ?: "Playlists y canciones guardadas", onConnectSpotify)
        }
        Spacer(Modifier.height(24.dp))
        OnbPrompt("o pega un enlace de YouTube Music")
        Spacer(Modifier.height(10.dp))
        OnbTextField(link, onLinkChange, "music.youtube.com/playlist?list=…", onDone = onImportLink)
        Spacer(Modifier.height(10.dp))
        OnbButton(if (importing) "Importando…" else "Importar playlist", onImportLink, style = OnbButtonStyle.SECONDARY,
            enabled = link.isNotBlank() && !importing)
        if (message != null) {
            Spacer(Modifier.height(10.dp))
            Text(message, style = onbStyle(13.sp, FontWeight.SemiBold), color = Onb.Subtitle)
        }
    }
}

@Composable
private fun ProviderCard(name: String, detail: String, onClick: () -> Unit) {
    OnbCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Column(Modifier.padding(18.dp)) {
            Text(name, style = onbStyle(15.sp), color = Color.White)
            Spacer(Modifier.height(3.dp))
            Text(detail, style = onbStyle(12.sp, FontWeight.Normal), color = Onb.Muted)
        }
    }
}

/** 4 · Aviso de rendimiento: solo si la sonda midió tirones con el desenfoque. */
@Composable
internal fun BlurWarningPage(
    disableBlur: Boolean,
    onDisableBlurChange: (Boolean) -> Unit,
    detected: String?,
    onContinue: () -> Unit,
) {
    OnboardingPage(
        icon = OndaraIcons.Info,
        title = "Advertencia",
        subtitle = "Tu teléfono podría tener bajo rendimiento con los efectos de cristal desenfocado. ¿Deseas desactivar " +
            "el desenfoque? Puedes cambiarlo en Ajustes.",
        footer = { OnbButton(if (disableBlur) "continuar" else "no, continuar", onContinue) },
    ) {
        OnbToggleCard("Desactivar desenfoque", detected.orEmpty(), disableBlur, onDisableBlurChange)
        Spacer(Modifier.height(18.dp))
        PhoneInternals(Modifier.fillMaxWidth().padding(horizontal = 6.dp).aspectRatio(PHONE_ASPECT))
    }
}

private const val PHONE_ASPECT = 1.15f

/** Ilustración del teléfono por dentro (cámaras, placa y un chip que avisa), dibujada en Canvas. */
@Composable
private fun PhoneInternals(modifier: Modifier) {
    Canvas(modifier) {
        val body = Color(0xFF2A2A2A)
        val line = Color(0xFF4A4A4A)
        val radius = CornerRadius(size.width * 0.12f)
        drawRoundRect(Brush.verticalGradient(listOf(body, Color(0xFF1C1C1C))), size = Size(size.width, size.height * 1.2f), cornerRadius = radius)
        drawRoundRect(line, topLeft = Offset(size.width * 0.04f, size.height * 0.04f), size = Size(size.width * 0.92f, size.height * 1.1f),
            cornerRadius = radius, style = Stroke(2.dp.toPx()))
        // Módulo de cámaras.
        val module = Offset(size.width * 0.08f, size.height * 0.08f)
        drawRoundRect(Color(0xFF333333), topLeft = module, size = Size(size.width * 0.34f, size.height * 0.42f), cornerRadius = CornerRadius(24.dp.toPx()))
        val lens = size.width * 0.055f
        listOf(Offset(0.16f, 0.17f), Offset(0.32f, 0.17f), Offset(0.16f, 0.38f)).forEach { (x, y) ->
            drawCircle(Color(0xFF111111), lens, Offset(size.width * x, size.height * y))
            drawCircle(line, lens, Offset(size.width * x, size.height * y), style = Stroke(2.dp.toPx()))
        }
        drawCircle(Color(0xFF9A9A9A), lens * 0.35f, Offset(size.width * 0.32f, size.height * 0.38f))
        // Placa y procesador (el chip que se queja).
        drawRoundRect(Color(0xFF3A3A3A), topLeft = Offset(size.width * 0.48f, size.height * 0.1f),
            size = Size(size.width * 0.44f, size.height * 0.72f), cornerRadius = CornerRadius(10.dp.toPx()))
        drawRoundRect(Color(0xFF5A2A2A), topLeft = Offset(size.width * 0.66f, size.height * 0.16f),
            size = Size(size.width * 0.2f, size.height * 0.2f), cornerRadius = CornerRadius(6.dp.toPx()))
        drawLine(Color(0xFFE0E0E0), Offset(size.width * 0.76f, size.height * 0.2f), Offset(size.width * 0.76f, size.height * 0.28f), 3.dp.toPx())
        drawCircle(Color(0xFFE0E0E0), 2.dp.toPx(), Offset(size.width * 0.76f, size.height * 0.32f))
        // Barras de carga.
        listOf(0.55f to 0.55f, 0.66f to 0.35f, 0.77f to 0.42f, 0.86f to 0.25f).forEach { (x, top) ->
            drawRect(Brush.verticalGradient(listOf(Color(0xFF8A8A8A), Color(0x008A8A8A)), startY = size.height * top, endY = size.height),
                topLeft = Offset(size.width * x, size.height * top), size = Size(size.width * 0.06f, size.height * (1f - top)))
        }
        drawLine(line, Offset(size.width * 0.08f, size.height * 0.62f), Offset(size.width * 0.44f, size.height * 0.62f), 2.dp.toPx())
        drawLine(line, Offset(size.width * 0.44f, size.height * 0.62f), Offset(size.width * 0.44f, size.height), 2.dp.toPx())
    }
}

/** Versión corta para quien ya usaba Ondara: su tarjeta con sus datos, «Ver tutorial» o «Continuar». */
@Composable
internal fun WelcomeBackPage(card: CardInfo, hasTutorial: Boolean, onTutorial: () -> Unit, onContinue: () -> Unit) {
    OnboardingPage(
        icon = OndaraIcons.Star,
        title = "¡Ondara se renovó!",
        subtitle = "Nueva interfaz, laboratorio de audio y tu propia tarjeta de identidad.",
        footer = {
            if (hasTutorial) OnbButton("Ver tutorial", onTutorial, style = OnbButtonStyle.SECONDARY)
            OnbButton("Continuar", onContinue)
        },
    ) {
        ProfileIdCard(card, silver = true)
    }
}
