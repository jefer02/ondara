package app.ondara.core.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.ondara.core.designsystem.component.SquircleShape

/** Colores resueltos del tema activo. */
@Immutable
data class OndaraColors(
    val background: Color,
    val surface: Color,
    val surfaceHigh: Color,
    val onBackground: Color,
    val onMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val outline: Color,
    val error: Color,
    val isDark: Boolean,
    /** Bloques de las composiciones *bento*: primario, claro y apagado, con su texto. */
    val blockPrimary: Color = accent,
    val blockLight: Color = onBackground,
    val blockMuted: Color = surfaceHigh,
    val onBlock: Color = background,
    val onBlockMuted: Color = onBackground,
) {
    /** Velo para superponer sobre imágenes y que el texto siga siendo legible. */
    val chromeSurface: Color get() = if (isDark) Color(0xFF131313) else surface
    val chromeInk: Color get() = if (isDark) Color.White else onBackground

    val scrim: Color get() = background.copy(alpha = 0.72f)
}

fun Palette.toColors(): OndaraColors {
    fun c(hex: String) = Color(ColorMath.parseHex(hex))
    val primary = ColorMath.parseHex(blockPrimary ?: accent)
    val light = ColorMath.parseHex(blockLight ?: onBackground)
    val muted = ColorMath.parseHex(blockMuted ?: surfaceHigh)
    // El texto de los bloques se fuerza a AA contra el bloque menos favorable.
    val ink = ColorMath.parseHex(onBlock ?: background).let { ColorMath.ensureContrast(ColorMath.ensureContrast(it, primary), light) }
    return OndaraColors(
        background = c(background), surface = c(surface), surfaceHigh = c(surfaceHigh),
        onBackground = c(onBackground), onMuted = c(onMuted), accent = c(accent), onAccent = c(onAccent),
        outline = c(outline), error = c(error),
        isDark = ColorMath.luminance(ColorMath.parseHex(background)) < 0.4,
        blockPrimary = Color(primary), blockLight = Color(light), blockMuted = Color(muted),
        onBlock = Color(ink), onBlockMuted = Color(ColorMath.ensureContrast(light, muted)),
    )
}

/** Escala tipográfica. Los estilos `mono*` son para tiempos, contadores y metadatos. */
@Immutable
data class OndaraTypography(
    val hero: TextStyle,
    val display: TextStyle,
    val title: TextStyle,
    val headline: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val caption: TextStyle,
    val label: TextStyle,
    val mono: TextStyle,
    val monoLarge: TextStyle,
    val lyric: TextStyle,
    val uppercaseLabels: Boolean,
    /** Título grande de las pestañas (colapsa a [headline] al hacer scroll). */
    val largeTitle: TextStyle = hero,
    /** Códigos (hex, ids): siempre monoespaciada legible, también en el tema de matriz de puntos. */
    val code: TextStyle = mono,
    val miniTitle: TextStyle = bodyStrong,
    val miniSubtitle: TextStyle = caption,
)

internal fun TypographyTokens.resolve(cupertino: Boolean = false): OndaraTypography {
    val displayFamily = fontFamily(display)
    val bodyFamily = fontFamily(body)
    val monoFamily = fontFamily(mono)
    fun style(family: FontFamily, size: Float, line: Float, weight: Int, tracking: Float = 0f) = TextStyle(
        fontFamily = family,
        fontSize = (size * scale).sp,
        lineHeight = (line * scale).sp,
        fontWeight = FontWeight(weight.coerceIn(100, 900)),
        letterSpacing = tracking.em,
    )
    // La fuente de matriz de puntos y la ancha ocupan más: se compensan para que la jerarquía no reviente líneas.
    val wide = if (display == FontToken.WIDE || display == FontToken.DOT) 0.84f else 1f
    val monoFont = if (mono == FontToken.DOT) fontFamily(FontToken.MONO) else monoFamily
    val sectionSize = if (cupertino) CupertinoSectionSize else 21f
    val bodySize = if (cupertino) CupertinoBodySize else 15f
    val largeTitleWeight = if (cupertino) displayWeight else (displayWeight + 100).coerceAtMost(900)
    return OndaraTypography(
        hero = style(displayFamily, 40 * wide, 44 * wide, displayWeight, displayTracking),
        display = style(displayFamily, 30 * wide, 35 * wide, displayWeight, displayTracking),
        title = style(displayFamily, sectionSize * wide, 27 * wide, titleWeight, displayTracking / 2),
        headline = style(bodyFamily, 17f, 23f, titleWeight),
        body = style(bodyFamily, bodySize, 21f, bodyWeight),
        miniTitle = style(bodyFamily, 14f, 20f, 600, -0.05f),
        miniSubtitle = style(bodyFamily, 12f, 16f, 600, -0.05f),
        bodyStrong = style(bodyFamily, 15f, 21f, (bodyWeight + 200).coerceAtMost(700)),
        caption = style(bodyFamily, 13f, 17f, bodyWeight),
        label = style(bodyFamily, 12f, 15f, 600, if (uppercaseLabels) 0.08f else 0.01f),
        mono = style(monoFamily, if (mono == FontToken.DOT) 14f else 12f, 16f, if (mono == FontToken.DOT) 800 else 500, 0.02f),
        monoLarge = style(monoFamily, if (mono == FontToken.DOT) 30f else 24f, 32f, if (mono == FontToken.DOT) 900 else 500),
        // Cupertino: letras de 28/34 en negrita como Apple Music en iOS 26 (docs/v9/REFERENCIAS_APPLE_MUSIC.md §5.14).
        lyric = if (cupertino) style(displayFamily, 28f, 34f, 700, displayTracking) else style(displayFamily, 26 * wide, 34 * wide, displayWeight, displayTracking),
        uppercaseLabels = uppercaseLabels,
        largeTitle = style(displayFamily, 34 * wide, 40 * wide, largeTitleWeight, displayTracking),
        code = style(monoFont, 14f, 18f, 600, 0.02f),
    )
}

private const val CupertinoSectionSize = 22f
private const val CupertinoBodySize = 17f

@Immutable
data class OndaraShapes(
    val small: Shape,
    val medium: Shape,
    val large: Shape,
    val artwork: Shape,
    /** Botones, chips y campos. */
    val control: Shape,
    val artworkRadius: Dp,
    val mediumRadius: Dp,
)

internal fun ShapeTokens.resolve(): OndaraShapes {
    fun shape(radius: Int): Shape = if (squircle) SquircleShape(radius.dp) else RoundedCornerShape(radius.dp)
    return OndaraShapes(
        small = shape(small), medium = shape(medium), large = shape(large), artwork = shape(artwork),
        control = if (pillControls) CircleShape else shape(small),
        artworkRadius = artwork.dp, mediumRadius = medium.dp,
    )
}

/** Espaciado en rejilla de 4 dp; es constante entre temas para que los layouts no salten. */
@Immutable
object OndaraSpacing {
    val xxs = 2.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 28.dp
    val huge = 40.dp

    /** Margen horizontal de pantalla. */
    val screen = 20.dp

    /** Alto mínimo de un objetivo táctil (accesibilidad). */
    val touch = 48.dp
}

@Immutable
data class OndaraMaterials(
    val blur: Dp,
    val surfaceOpacity: Float,
    val saturation: Float,
    val hairline: Boolean,
    val noise: Float,
)

/** Curvas y duraciones del tema. Con "reducir animaciones" los springs pasan a fundidos cortos. */
@Immutable
data class OndaraMotion(
    val stiffness: Float,
    val dampingRatio: Float,
    val fastMs: Int,
    val mediumMs: Int,
    val slowMs: Int,
    val pressScale: Float,
    val staggerMs: Int,
    val reduced: Boolean,
    val pressDamping: Float = DefaultPressDamping,
    val pressStiffness: Float = DefaultPressStiffness,
) {
    /** Spring principal del tema. */
    fun <T> spring(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        if (reduced) tween(REDUCED_MS) else spring(dampingRatio, stiffness, visibilityThreshold)

    /** Spring con rebote propio (p. ej. la portada que respira usa 0.7). */
    fun <T> bouncy(dampingRatio: Float = 0.7f, stiffness: Float = this.stiffness): FiniteAnimationSpec<T> =
        if (reduced) tween(REDUCED_MS) else spring(dampingRatio, stiffness)

    /** Spring suave para transiciones grandes (reveal de tema, hojas). */
    fun <T> gentle(): FiniteAnimationSpec<T> = if (reduced) tween(REDUCED_MS) else spring(1f, stiffness * 0.35f)

    fun <T> fade(durationMs: Int = mediumMs): FiniteAnimationSpec<T> = tween(if (reduced) REDUCED_MS.coerceAtMost(durationMs) else durationMs)

    fun <T> navigationFade(entering: Boolean = false): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(if (entering) 300 else 200)

    fun <T> navigationSlide(): FiniteAnimationSpec<T> = if (reduced) snap() else spring()
    fun <T> detailRecede(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(.88f, 150f)
    fun <T> detailReturn(): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(560, easing = CubicBezierEasing(.4f, 0f, .1f, 1f))

    fun <T> playerSettle(lite: Boolean): FiniteAnimationSpec<T> = when {
        reduced -> snap()
        lite -> tween(480)
        else -> spring(.96f, 80f)
    }

    fun <T> sharedCover(lite: Boolean): FiniteAnimationSpec<T> = when {
        reduced -> snap()
        lite -> tween(440)
        else -> tween(650, delayMillis = 65, easing = CubicBezierEasing(.18f, .72f, .2f, 1f))
    }

    fun <T> tabPressIn(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(1f, 1600f)
    fun <T> tabPressCommit(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(70)
    fun <T> tabPressOut(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(.38f, 520f)
    fun pressFeedback(pressed: Boolean): FiniteAnimationSpec<Float> = when {
        reduced -> snap()
        pressDamping != DefaultPressDamping || pressStiffness != DefaultPressStiffness ->
            spring(pressDamping, pressStiffness)
        pressed -> tabPressIn()
        else -> tabPressOut()
    }

    fun transportPress(): OndaraMotion = copy(pressScale = .86f, pressDamping = .54f, pressStiffness = 720f)

    fun <T> tabSelection(leading: Boolean = true): FiniteAnimationSpec<T> =
        if (reduced) snap() else spring(.82f, if (leading) 700f else 320f)

    fun pillLift(pressed: Boolean): FiniteAnimationSpec<Float> =
        if (reduced) snap() else if (pressed) spring(.55f, 420f) else spring(.7f, 300f)

    fun pillTilt(): FiniteAnimationSpec<Float> = if (reduced) snap() else spring(1f, 420f)

    fun sheet(lite: Boolean): FiniteAnimationSpec<Float> = when {
        reduced -> snap()
        lite -> tween(fastMs)
        else -> spring(1f, 200f, .0005f)
    }

    fun staggerDelay(index: Int, lite: Boolean): Int =
        if (reduced || lite) 0 else index.coerceIn(0, 6) * 60

    fun <T> reveal(index: Int, lite: Boolean): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(520, staggerDelay(index, lite), CubicBezierEasing(.2f, 0f, 0f, 1f))

    fun <T> artworkDither(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(300)

    fun <T> backdropFade(): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing)

    fun <T> heroSlide(): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(1150, easing = CubicBezierEasing(.32f, 0f, .15f, 1f))

    fun <T> heroClock(): FiniteAnimationSpec<T> =
        if (reduced) snap() else tween(HomeCarouselIntervalMs, easing = LinearEasing)

    fun <T> glyphScaleIn(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(.55f, 650f)
    fun <T> glyphScaleOut(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(110)
    fun <T> glyphFadeIn(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(130)
    fun <T> glyphFadeOut(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(90)
    fun <T> glyphSize(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(.75f, 520f)

    fun lyricsPage(open: Boolean): FiniteAnimationSpec<Float> = when {
        reduced -> snap()
        open -> spring(.82f, 230f, .0005f)
        else -> spring(1f, 280f, .0005f)
    }

    fun <T> lyricRecenter(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(950, easing = CubicBezierEasing(.42f, 0f, .16f, 1f))
    fun lyricRise(): FiniteAnimationSpec<Float> =
        if (reduced) snap() else spring(1f, androidx.compose.animation.core.Spring.StiffnessVeryLow)

    fun <T> lyricFocus(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(600)
    fun <T> lyricBlur(): FiniteAnimationSpec<T> = if (reduced) snap() else tween(350)
    fun <T> heroReel(durationMs: Int): FiniteAnimationSpec<T> = tween(durationMs, easing = CubicBezierEasing(.15f, .45f, .20f, 1f))
    fun <T> diceTurn(): FiniteAnimationSpec<T> = tween(620, easing = LinearEasing)
    fun <T> skeletonSweep(): androidx.compose.animation.core.DurationBasedAnimationSpec<T> = tween(2000, easing = LinearEasing)

    companion object {
        const val REDUCED_MS = 150
    }
}

internal fun MotionTokens.resolve(reduced: Boolean) =
    OndaraMotion(stiffness, dampingRatio, fastMs, mediumMs, slowMs, pressScale, staggerMs, reduced)

internal fun MaterialTokens.resolve() = OndaraMaterials(blur.dp, surfaceOpacity, saturation, hairline, noise)

const val HomeCarouselIntervalMs = 4_000

/** Medidas compartidas por la letra y su transición desde el reproductor. */
object LyricsMotion {
    const val resumeDelayMs = 3_500L
    const val nearBlurPx = 5f
    const val farBlurPx = 12f
    const val blurStepPx = .5f
    val pageTravel = 120.dp
    val waitingDrop = 3.dp
}

val RevealTravel = 20.dp
val HeroPageTravel = 12.dp
const val GlyphRestScale = .6f
const val ArtworkFadeMs = 450
private const val DefaultPressDamping = .55f
private const val DefaultPressStiffness = 700f
