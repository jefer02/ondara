package app.ondara.core.designsystem.component

import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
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

internal val BrandDarkCardSurface = Color(0xFF0F2A32)
internal val BrandDarkFloatingSurface = Color(0xFF12303A)
internal val BrandDarkOutline = Color.White.copy(alpha = 0.08f)
internal const val BRAND_DARK_NAV_HIGHLIGHT_ALPHA = 0.07f

/** Relieve de las tarjetas y controles flotantes de Ondara según su apariencia. */
enum class BrandElevation(internal val key: Shadow?, private val darkSurface: Color) {
    FLOATING(Shadow(radius = 16.dp, color = BrandShadowTint, offset = DpOffset(0.dp, 6.dp), alpha = 0.08f), BrandDarkFloatingSurface),
    CARD(Shadow(radius = 12.dp, color = BrandShadowTint, offset = DpOffset(0.dp, 4.dp), alpha = 0.07f), BrandDarkCardSurface),

    /** El contorno nativo acompaña el ancho animado sin rasterizar máscaras a cada paso. */
    RESIZABLE(null, BrandDarkFloatingSurface),
    ;

    val surfaceColor: Color
        @Composable @ReadOnlyComposable
        get() = if (OndaraTheme.targetColors.isDark) darkSurface else OndaraTheme.targetColors.surface
}

@Composable
internal fun Modifier.brandElevation(shape: Shape, elevation: BrandElevation): Modifier {
    val colors = OndaraTheme.targetColors
    if (colors.isDark) return border(Dp.Hairline, BrandDarkOutline, shape)

    val key = elevation.key
    val layers = when {
        OndaraTheme.lite -> this
        key != null -> dropShadow(shape, BrandAmbientShadow).dropShadow(shape, key)
        else -> shadow(
            BrandResizableElevation, shape, clip = false, ambientColor = BrandShadowTint,
            spotColor = BrandShadowTint.copy(alpha = BRAND_RESIZABLE_SPOT_ALPHA),
        )
    }
    return layers.border(Dp.Hairline, colors.outline.copy(alpha = BRAND_OUTLINE_ALPHA), shape)
}
