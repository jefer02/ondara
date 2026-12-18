// Adaptado de Mochy Music (github.com/realidkroo/Mochy-Music, GPL-3.0) — modificado para Ondara
// Origen: ui/screens/setup/onboarding/OnboardingDesign.kt (colores, medidas y componentes del onboarding).
package app.ondara.feature.account

import app.ondara.core.designsystem.icon.OndaraBrandMark
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.OndaraSwitch
import app.ondara.core.designsystem.component.Text
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.theme.OndaraTheme

/** Paleta fija del onboarding (la de Mochy): hoja gris casi negra, tarjetas y botones en grises. */
internal object Onb {
    val Page = Color(0xFF1C1C1C)
    val Card = Color(0xFF2C2C2C)
    val CardPressed = Color(0xFF353535)
    val Field = Color(0xFF2C2C2C)
    val Title = Color.White
    val Subtitle = Color(0xFFBDBDBD)
    val Muted = Color(0xFF8C8C8C)
    val Faint = Color(0xFF6A6A6A)
    val ButtonPrimary = Color(0xFF5E5E5E)
    val ButtonSecondary = Color(0xFF353535)
    val Badge = Color(0xFFD9D9D9)
    val BadgeGlyph = Color(0xFF1C1C1C)

    /** Más ancho que esto la página deja de crecer y se centra (tabletas). */
    val MaxContentWidth = 560.dp

    /** Hueco del asa de la hoja sobre la página. */
    val TopClearance = 52.dp

    val SheetShape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
}

private val OnbTitleTracking = (-0.04).em
private val OnbSubtitleTracking = (-0.035).em

/** Estilo del onboarding con la familia de texto del tema. */
@Composable
internal fun onbStyle(
    size: TextUnit,
    weight: FontWeight = FontWeight.Bold,
    lineHeight: TextUnit = TextUnit.Unspecified,
    tracking: TextUnit = TextUnit.Unspecified,
): TextStyle = OndaraTheme.type.body.copy(fontSize = size, fontWeight = weight, lineHeight = lineHeight, letterSpacing = tracking)

/** Margen lateral que se estrecha en pantallas muy angostas o con tamaño de pantalla grande. */
internal fun sidePadding(maxWidth: Dp): Dp = if (maxWidth < 340.dp) 20.dp else 28.dp

/** Una página: el contenido se desplaza si no cabe y el pie queda fijo sobre la barra de navegación. */
@Composable
internal fun OnboardingPage(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    brand: Boolean = false,
    subtitle: String? = null,
    footer: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit = {},
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val side = sidePadding(maxWidth)
        Column(Modifier.align(Alignment.TopCenter).widthIn(max = Onb.MaxContentWidth).fillMaxSize()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = side).padding(top = Onb.TopClearance + 18.dp, bottom = 16.dp),
            ) {
                if (brand) BrandBadge() else PageBadge(icon)
                Spacer(Modifier.height(22.dp))
                OnbTitle(title)
                if (subtitle != null) {
                    Spacer(Modifier.height(10.dp))
                    OnbSubtitle(subtitle)
                }
                Spacer(Modifier.height(22.dp))
                content()
            }
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = side).padding(bottom = 18.dp, top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = footer,
            )
        }
    }
}

@Composable
internal fun OnbTitle(text: String) =
    Text(text, style = onbStyle(34.sp, lineHeight = 38.sp, tracking = OnbTitleTracking), color = Onb.Title)

@Composable
internal fun OnbSubtitle(text: String) =
    Text(text, style = onbStyle(18.sp, lineHeight = 23.sp, tracking = OnbSubtitleTracking), color = Onb.Subtitle)

/** Pregunta en gris sobre un campo o una tarjeta. */
@Composable
internal fun OnbPrompt(text: String) = Text(text, style = onbStyle(18.sp), color = Onb.Muted)

/** El círculo claro arriba a la izquierda de cada página con su icono. */
@Composable
internal fun PageBadge(icon: ImageVector, size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Onb.Badge), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Onb.BadgeGlyph, size = size * 0.52f)
    }
}

/** Insignia de bienvenida: la marca de Ondara se traza al entrar, igual que en el splash. */
@Composable
internal fun BrandBadge(size: Dp = 40.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Onb.Badge), contentAlignment = Alignment.Center) {
        OndaraBrandMark(size = size * 0.56f, color = Onb.BadgeGlyph)
    }
}

internal enum class OnbButtonStyle { PRIMARY, SECONDARY }

/** Botón píldora: se hunde un poco al pulsarlo; deshabilitado queda muy atrás para no parecer listo. */
@Composable
internal fun OnbButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: OnbButtonStyle = OnbButtonStyle.PRIMARY,
    enabled: Boolean = true,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Box(
        modifier.fillMaxWidth().heightIn(min = 50.dp)
            .graphicsLayer {
                val s = if (pressed && enabled) 0.97f else 1f
                scaleX = s
                scaleY = s
                alpha = if (enabled) 1f else 0.25f
            }
            .clip(CircleShape)
            .background(if (style == OnbButtonStyle.PRIMARY) Onb.ButtonPrimary else Onb.ButtonSecondary)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = onbStyle(15.sp), color = if (style == OnbButtonStyle.PRIMARY) Color.White else Onb.Muted, maxLines = 1)
    }
}

/** Botón redondo «›» junto a «Omitir» en el tutorial. */
@Composable
internal fun OnbRoundButton(icon: ImageVector, description: String, onClick: () -> Unit, highlighted: Boolean = false) {
    Box(
        Modifier.size(50.dp).clip(CircleShape).background(if (highlighted) Onb.Badge else Onb.ButtonSecondary)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = if (highlighted) Onb.BadgeGlyph else Onb.Muted, size = 22.dp) }
}

/** Campo redondo de una línea (nombre de usuario, enlace de playlist). */
@Composable
internal fun OnbTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onDone: (() -> Unit)? = null,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = onbStyle(16.sp, FontWeight.SemiBold, tracking = (-0.03).em).copy(color = Color.White),
        cursorBrush = SolidColor(Color.White),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = if (onDone != null) KeyboardActions(onDone = { onDone() }) else KeyboardActions.Default,
        modifier = modifier,
        decorationBox = { inner ->
            Row(
                Modifier.fillMaxWidth().clip(CircleShape).background(Onb.Field).padding(horizontal = 20.dp).heightIn(min = 50.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                    if (value.isEmpty()) Text(placeholder, style = onbStyle(16.sp, FontWeight.Normal), color = Onb.Faint, maxLines = 1)
                    inner()
                }
            }
        },
    )
}

/** Tarjeta pulsable que se oscurece un poco al tocarla. */
@Composable
internal fun OnbCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier
            .graphicsLayer {
                val s = if (pressed) 0.985f else 1f
                scaleX = s
                scaleY = s
            }
            .clip(shape)
            .background(if (pressed) Onb.CardPressed else Onb.Card)
            .then(if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick) else Modifier),
    ) { content() }
}

/** Ajuste con interruptor. */
@Composable
internal fun OnbToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    OnbCard(modifier.fillMaxWidth(), onClick = { onCheckedChange(!checked) }) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(CircleShape).background(Onb.Badge))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = onbStyle(15.sp), color = Color.White)
                if (description.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Text(description, style = onbStyle(11.sp, FontWeight.Normal, lineHeight = 14.sp), color = Onb.Muted)
                }
            }
            Spacer(Modifier.width(12.dp))
            OndaraSwitch(checked, onCheckedChange)
        }
    }
}
