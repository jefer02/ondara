package app.ondara.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.theme.OndaraTheme

private val BrandShadowTint = Color(0xFF06222A)
private val BrandAmbientShadow = Shadow(radius = 20.dp, color = BrandShadowTint, alpha = 0.04f)
private val BrandResizableElevation = 12.dp
private const val BRAND_RESIZABLE_SPOT_ALPHA = 0.42f
private const val BRAND_OUTLINE_ALPHA = 0.40f

/** Sombras estáticas de los controles flotantes y tarjetas de Ondara claro. */
enum class BrandElevation(internal val key: Shadow?) {
    FLOATING(Shadow(radius = 16.dp, color = BrandShadowTint, offset = DpOffset(0.dp, 6.dp), alpha = 0.08f)),
    CARD(Shadow(radius = 12.dp, color = BrandShadowTint, offset = DpOffset(0.dp, 4.dp), alpha = 0.07f)),

    /** El contorno nativo acompaña el ancho animado sin rasterizar máscaras a cada paso. */
    RESIZABLE(null),
}

@Composable
internal fun Modifier.brandElevation(shape: Shape, elevation: BrandElevation): Modifier {
    val key = elevation.key
    val layers = when {
        OndaraTheme.lite -> this
        key != null -> dropShadow(shape, BrandAmbientShadow).dropShadow(shape, key)
        else -> shadow(
            BrandResizableElevation, shape, clip = false, ambientColor = BrandShadowTint,
            spotColor = BrandShadowTint.copy(alpha = BRAND_RESIZABLE_SPOT_ALPHA),
        )
    }
    return layers.border(Dp.Hairline, OndaraTheme.targetColors.outline.copy(alpha = BRAND_OUTLINE_ALPHA), shape)
}
