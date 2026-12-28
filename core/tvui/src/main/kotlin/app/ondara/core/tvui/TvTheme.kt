package app.ondara.core.tvui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.theme.LocalContentColor
import app.ondara.core.designsystem.theme.LocalTextStyle
import app.ondara.core.designsystem.theme.OndaraTheme
import app.ondara.core.designsystem.theme.OndaraTypography
import app.ondara.core.designsystem.theme.ThemeSpec
import app.ondara.core.domain.perf.TvEffects
import app.ondara.core.domain.perf.tvEffects
import app.ondara.core.model.PerformanceTier

/**
 * Medidas para ver a 3 metros. Márgenes seguros de 48 dp a los lados y 27 dp arriba y abajo (guía de Android TV, 5 %
 * de 960 × 540 dp). Todo lo legible queda dentro.
 */
object TvSpacing {
    val safeHorizontal: Dp = 48.dp
    val safeVertical: Dp = 27.dp

    /** Ancho de la barra lateral contraída, contando el margen seguro izquierdo. */
    val sidebarCollapsed: Dp = 112.dp

    /** Ancho de la barra lateral abierta (se dibuja encima del contenido, no lo empuja). */
    val sidebarExpanded: Dp = 288.dp

    /** Inicio del contenido: a la derecha de la barra contraída. */
    val contentStart: Dp = sidebarCollapsed + 20.dp

    val rowGap: Dp = 20.dp
    val cardGap: Dp = 20.dp

    /** Margen vertical dentro de las filas para que la escala y el brillo del foco no se recorten. */
    val focusBleed: Dp = 16.dp
}

/**
 * Tipos de TV: el texto normal nunca baja de 18 sp y el secundario de 14 sp. Toman las familias y pesos del tema
 * (Space Grotesk para títulos, Inter para textos en el tema Ondara) y solo cambian el tamaño.
 */
@Immutable
data class TvTypography(
    val hero: TextStyle,
    val display: TextStyle,
    val title: TextStyle,
    val headline: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val secondary: TextStyle,
    val label: TextStyle,
)

const val TV_BODY_MIN_SP = 18f
const val TV_SECONDARY_MIN_SP = 14f

internal fun OndaraTypography.forTv(): TvTypography {
    fun TextStyle.size(sp: TextUnit, line: Float = 1.25f) = copy(fontSize = sp, lineHeight = sp * line)
    return TvTypography(
        hero = hero.size(52.sp, 1.08f),
        display = display.size(36.sp, 1.12f),
        title = title.size(28.sp, 1.18f),
        headline = headline.size(22.sp),
        body = body.size(TV_BODY_MIN_SP.sp, 1.35f),
        bodyStrong = bodyStrong.size(TV_BODY_MIN_SP.sp, 1.35f),
        secondary = caption.size(16.sp, 1.3f),
        label = label.size(TV_SECONDARY_MIN_SP.sp, 1.3f),
    )
}

val LocalTvTypography = staticCompositionLocalOf<TvTypography> { error("Falta TvTheme") }

/** Efectos permitidos por el nivel visual actual (ver `tvEffects` en `:core:domain`). */
val LocalTvEffects = staticCompositionLocalOf { tvEffects(PerformanceTier.LIGHT) }

object TvTheme {
    val type: TvTypography @Composable @ReadOnlyComposable get() = LocalTvTypography.current
    val effects: TvEffects @Composable @ReadOnlyComposable get() = LocalTvEffects.current
    val spacing: TvSpacing get() = TvSpacing
}

/**
 * Raíz visual de Ondara TV: el tema Ondara (negro `#000000`, superficies `#1C1C1E`/`#2C2C2E`, acento plata) con el
 * nivel visual de la TV, más los tipos y efectos de TV. [videoPlaying] apaga todos los efectos durante un vídeo.
 */
@Composable
fun TvTheme(
    spec: ThemeSpec,
    tier: PerformanceTier,
    reduceMotion: Boolean,
    videoPlaying: Boolean = false,
    clipHardware: Boolean = true,
    content: @Composable () -> Unit,
) {
    val current = LocalDensity.current
    val widthPx = LocalWindowInfo.current.containerSize.width
    val canvas = remember(widthPx, current) {
        Density(tvCanvasDensity(widthPx, current.density), current.fontScale)
    }
    CompositionLocalProvider(LocalDensity provides canvas) {
        TvThemeContent(spec, tier, reduceMotion, videoPlaying, clipHardware, content)
    }
}

@Composable
private fun TvThemeContent(
    spec: ThemeSpec,
    tier: PerformanceTier,
    reduceMotion: Boolean,
    videoPlaying: Boolean,
    clipHardware: Boolean,
    content: @Composable () -> Unit,
) {
    OndaraTheme(spec, reduceMotion = reduceMotion, animateColors = false, lite = tier.isLite, tier = tier) {
        val base = OndaraTheme.type
        val type = remember(base) { base.forTv() }
        val effects = remember(tier, reduceMotion, videoPlaying, clipHardware) {
            tvEffects(tier, reducedMotion = reduceMotion, videoPlaying = videoPlaying, clipHardware = clipHardware)
        }
        CompositionLocalProvider(
            LocalTvTypography provides type,
            LocalTvEffects provides effects,
            LocalTextStyle provides type.body,
            LocalContentColor provides OndaraTheme.colors.onBackground,
            content = content,
        )
    }
}

/** Ancho lógico de la pantalla de TV: 1080p a 320 dpi y 720p a 213 dpi dan 960 dp. */
const val TV_CANVAS_WIDTH_DP = 960f

/**
 * Densidad que hace que la pantalla mida siempre [TV_CANVAS_WIDTH_DP] de ancho. Hay televisores que declaran 160 dpi a
 * 720p (1280 dp): sin esto todo se vería a dos tercios del tamaño previsto. Con ancho desconocido se deja la del sistema.
 */
fun tvCanvasDensity(widthPx: Int, systemDensity: Float): Float =
    if (widthPx <= 0) systemDensity else widthPx / TV_CANVAS_WIDTH_DP
