package app.ondara.core.designsystem.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.ondara.core.designsystem.R
import app.ondara.core.model.PerformanceTier

/** Colores extraídos de la portada en reproducción ("la portada manda"). */
@Immutable
data class ArtworkPalette(
    val dominant: Color, val vibrant: Color, val muted: Color, val light: Color, val top: Color = dominant,
) {
    companion object {
        /** Paleta neutra derivada del propio tema cuando no hay portada. */
        fun from(colors: OndaraColors) = ArtworkPalette(colors.surfaceHigh, colors.accent, colors.surface, colors.onMuted)
    }
}

private val LocalBlurDisabled = staticCompositionLocalOf { false }
val LocalThemeSpec = staticCompositionLocalOf<ThemeSpec> { error("OndaraTheme no está en la composición") }
val LocalOndaraColors = staticCompositionLocalOf<OndaraColors> { error("OndaraTheme no está en la composición") }
private val LocalTargetColors = staticCompositionLocalOf<OndaraColors?> { null }
val LocalOndaraTypography = staticCompositionLocalOf<OndaraTypography> { error("OndaraTheme no está en la composición") }
val LocalOndaraShapes = staticCompositionLocalOf<OndaraShapes> { error("OndaraTheme no está en la composición") }
val LocalOndaraMotion = staticCompositionLocalOf<OndaraMotion> { error("OndaraTheme no está en la composición") }
val LocalOndaraMaterials = staticCompositionLocalOf<OndaraMaterials> { error("OndaraTheme no está en la composición") }
val LocalArtworkPalette = staticCompositionLocalOf<ArtworkPalette?> { null }
val LocalContentColor = staticCompositionLocalOf { Color.White }

/** Familia de iconos del tema activo; `Icon()` la consulta para sustituir el trazo por el dibujado a mano. */
val LocalIconStyle = staticCompositionLocalOf { IconStyle.STROKE }
val LocalTextStyle = staticCompositionLocalOf { TextStyle.Default }

/** Amplitud del audio 0..1 como lambda (se lee en fase de dibujo, sin recomponer). */
val LocalAudioAmplitude = staticCompositionLocalOf<() -> Float> { { 0f } }

/** Punto de acceso a los tokens: `OndaraTheme.colors.accent`, `OndaraTheme.type.title`… */
object OndaraTheme {
    val spec: ThemeSpec @Composable @ReadOnlyComposable get() = LocalThemeSpec.current
    val colors: OndaraColors @Composable @ReadOnlyComposable get() = LocalOndaraColors.current

    /** Usa el fondo y las superficies fijas de la app en ambas apariencias de Ondara. */
    val brandBackground: Boolean
        @Composable @ReadOnlyComposable
        get() = spec.id == ThemeStore.DEFAULT_ID

    val cupertinoPlayer: CupertinoPlayerTokens get() = CupertinoPlayerTokens

    val cupertinoChrome: Boolean @Composable @ReadOnlyComposable get() = spec.usesCupertinoChrome

    /** Si Inicio muestra el bloque de reproducciones aleatorias en el layout genérico. */
    val homeRandomHero: Boolean @Composable @ReadOnlyComposable get() = spec.homeRandomHero
    val mochyChrome: Boolean @Composable @ReadOnlyComposable get() = spec.usesMochyChrome
    val spotifyChrome: Boolean @Composable @ReadOnlyComposable get() = spec.usesSpotifyChrome

    /** Colores finales para recursos rasterizados que se generan fuera del hilo principal. */
    val targetColors: OndaraColors @Composable @ReadOnlyComposable get() = LocalTargetColors.current ?: colors
    val type: OndaraTypography @Composable @ReadOnlyComposable get() = LocalOndaraTypography.current
    val shapes: OndaraShapes @Composable @ReadOnlyComposable get() = LocalOndaraShapes.current
    val motion: OndaraMotion @Composable @ReadOnlyComposable get() = LocalOndaraMotion.current
    val materials: OndaraMaterials @Composable @ReadOnlyComposable get() = LocalOndaraMaterials.current
    val spacing: OndaraSpacing get() = OndaraSpacing

    val tier: PerformanceTier @Composable @ReadOnlyComposable get() = LocalPerformanceTier.current

    /** Compatibilidad con los efectos que distinguen entre completo y ligero. */
    val lite: Boolean @Composable @ReadOnlyComposable get() = LocalLiteMode.current

    val blurDisabled: Boolean @Composable @ReadOnlyComposable get() = LocalBlurDisabled.current

    /** `Modifier.blur` en tiempo real permitido: Android 12+ y fuera del modo ligero. */
    val blurEffects: Boolean
        @Composable @ReadOnlyComposable
        get() = !blurDisabled && !LocalLiteMode.current && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S

    /** Paleta de la portada actual, o una neutra del tema. */
    val artwork: ArtworkPalette
        @Composable @ReadOnlyComposable
        get() = LocalArtworkPalette.current ?: ArtworkPalette.from(if (brandBackground) targetColors else colors)
}

/** `true` si el usuario desactivó las animaciones del sistema (ajustes de accesibilidad). */
@Composable
fun rememberReduceMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun read() = Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    val reduced = remember(resolver) { mutableStateOf(read()) }
    // Se sigue el ajuste en vivo: si el usuario lo cambia con la app abierta, los bucles de fotogramas se paran ya.
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                reduced.value = read()
            }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        reduced.value = read()
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return reduced.value
}

/**
 * Aplica un [ThemeSpec] a todo el árbol.
 *
 * @param artwork paleta de la portada; si el tema es dinámico sus colores salen de aquí.
 * @param animateColors funde los colores al cambiar de tema o de canción (crossfade de tokens).
 */
@Composable
fun OndaraTheme(
    spec: ThemeSpec,
    artwork: ArtworkPalette? = null,
    reduceMotion: Boolean = rememberReduceMotion(),
    animateColors: Boolean = true,
    lite: Boolean = LocalLiteMode.current,
    tier: PerformanceTier = if (lite) maxOf(PerformanceTier.LIGHT, LocalPerformanceTier.current) else PerformanceTier.FULL,
    blurDisabled: Boolean = LocalBlurDisabled.current,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val target = remember(spec.id, spec.colors, artwork, systemDark) {
        resolveColors(spec.colors, artwork, systemDark, softArtworkTint = spec.id == "dinamico")
    }
    val reduced = reduceMotion || tier == PerformanceTier.MINIMAL
    val motion = remember(spec.motion, reduced) { spec.motion.resolve(reduced) }
    val colors = if (animateColors && !motion.reduced) animated(target, if (spec.colors.dynamic) 800 else motion.mediumMs) else target
    val typography = remember(spec.typography, spec.usesCupertinoChrome) {
        spec.typography.resolve(cupertino = spec.usesCupertinoChrome)
    }
    val shapes = remember(spec.shapes) { spec.shapes.resolve() }
    // En modo ligero el vidrio pasa a mate: todos los componentes ya saben pintarse sin desenfoque (blur = 0).
    val materials = remember(spec.materials, tier, blurDisabled) {
        val resolved = spec.materials.resolve()
        when {
            tier.isLite -> resolved.copy(blur = 0.dp, noise = 0f)
            blurDisabled -> resolved.copy(blur = 0.dp)
            else -> resolved
        }
    }
    CompositionLocalProvider(
        LocalBlurDisabled provides blurDisabled,
        LocalThemeSpec provides spec,
        LocalOndaraColors provides colors,
        LocalTargetColors provides target,
        LocalOndaraTypography provides typography,
        LocalOndaraShapes provides shapes,
        LocalOndaraMotion provides motion,
        LocalOndaraMaterials provides materials,
        LocalPerformanceTier provides tier,
        LocalLiteMode provides tier.isLite,
        LocalArtworkPalette provides artwork,
        LocalIconStyle provides spec.icons,
        LocalContentColor provides colors.onBackground,
        LocalTextStyle provides typography.body,
        content = content,
    )
}

internal fun resolveColors(
    tokens: ColorTokens, artwork: ArtworkPalette?, systemDark: Boolean, softArtworkTint: Boolean = false,
): OndaraColors {
    val dark = when (tokens.mode) {
        ColorMode.DARK -> true
        ColorMode.LIGHT -> false
        ColorMode.SYSTEM -> systemDark
    }
    val base = if (dark) tokens.dark else tokens.light ?: tokens.dark
    if (tokens.dynamic && artwork != null) {
        val foundation = base.takeIf { softArtworkTint }
        return ColorMath.paletteFrom(artwork.dominant.toArgb(), artwork.vibrant.toArgb(), dark, foundation).toColors()
    }
    return base.toColors()
}

@Composable
private fun animated(target: OndaraColors, durationMs: Int): OndaraColors {
    val spec = androidx.compose.animation.core.tween<Color>(durationMs)
    val background by animateColorAsState(target.background, spec, label = "background")
    val surface by animateColorAsState(target.surface, spec, label = "surface")
    val surfaceHigh by animateColorAsState(target.surfaceHigh, spec, label = "surfaceHigh")
    val onBackground by animateColorAsState(target.onBackground, spec, label = "onBackground")
    val onMuted by animateColorAsState(target.onMuted, spec, label = "onMuted")
    val accent by animateColorAsState(target.accent, spec, label = "accent")
    val onAccent by animateColorAsState(target.onAccent, spec, label = "onAccent")
    val outline by animateColorAsState(target.outline, spec, label = "outline")
    val error by animateColorAsState(target.error, spec, label = "error")
    val blockPrimary by animateColorAsState(target.blockPrimary, spec, label = "blockPrimary")
    val blockLight by animateColorAsState(target.blockLight, spec, label = "blockLight")
    val blockMuted by animateColorAsState(target.blockMuted, spec, label = "blockMuted")
    return OndaraColors(
        background, surface, surfaceHigh, onBackground, onMuted, accent, onAccent, outline, error, target.isDark,
        blockPrimary, blockLight, blockMuted, target.onBlock, target.onBlockMuted,
    )
}

private fun variable(resId: Int): FontFamily = FontFamily(
    listOf(300, 400, 500, 600, 700, 800, 900).map { w ->
        Font(resId, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
    },
)

private val Grotesk by lazy { variable(R.font.space_grotesk) }
private val Inter by lazy { variable(R.font.inter) }
private val Mono by lazy { variable(R.font.jetbrains_mono) }
private val Dot by lazy { variable(R.font.doto) }
private val Serif by lazy { variable(R.font.fraunces) }
private val Wide by lazy { variable(R.font.unbounded) }
private val Rounded by lazy { variable(R.font.fredoka) }
private val Nunito by lazy { variable(R.font.nunito) }

/** Familias tipográficas incluidas (todas OFL, variables). */
fun fontFamily(token: FontToken): FontFamily = when (token) {
    FontToken.GROTESK -> Grotesk
    FontToken.INTER -> Inter
    FontToken.MONO -> Mono
    FontToken.DOT -> Dot
    FontToken.SERIF -> Serif
    FontToken.WIDE -> Wide
    FontToken.ROUNDED -> Rounded
    FontToken.NUNITO -> Nunito
}
