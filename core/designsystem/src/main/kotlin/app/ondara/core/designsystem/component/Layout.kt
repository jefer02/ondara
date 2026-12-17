package app.ondara.core.designsystem.component

import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.lerp
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlin.math.sign
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.updateTransition
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.ondara.core.designsystem.icon.Icon
import app.ondara.core.designsystem.icon.OndaraIcons
import app.ondara.core.designsystem.theme.BackgroundStyle
import app.ondara.core.designsystem.theme.NavStyle
import app.ondara.core.designsystem.theme.OndaraTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Espacio que ocupan la navegación y el mini-reproductor; las listas lo suman a su padding inferior. */
val LocalBottomInset = staticCompositionLocalOf { 0.dp }

/** Espacio lateral que ocupa el riel de navegación (tema Mono). */
val LocalStartInset = staticCompositionLocalOf { 0.dp }

/**
 * Estado del "cromo" inferior (barra de pestañas + mini-reproductor), compartido entre las pantallas
 * y `:app`. Las listas le informan del scroll mediante [connection]: al bajar más de [thresholdPx] la
 * barra se encoge al icono de la pestaña activa; al subir (o al tocarla) vuelve a expandirse.
 *
 * O(1) por evento de scroll; solo cambia estado (y recompone) al cruzar el umbral.
 */
@Stable
class ChromeState(private val thresholdPx: Float) {
    var collapsed by mutableStateOf(false)
        private set
    private var travelled = 0f

    fun expand() {
        collapsed = false
        travelled = 0f
    }

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            val dy = consumed.y
            if (dy == 0f) return Offset.Zero
            // Un cambio de sentido reinicia la distancia acumulada.
            travelled = if (travelled.sign != dy.sign) dy else travelled + dy
            if (travelled < -thresholdPx) collapsed = true else if (travelled > thresholdPx) collapsed = false
            return Offset.Zero
        }
    }
}

@Composable
fun rememberChromeState(): ChromeState {
    val threshold = with(LocalDensity.current) { 28.dp.toPx() }
    return remember(threshold) { ChromeState(threshold) }
}

val LocalChromeState = staticCompositionLocalOf<ChromeState?> { null }

/** Alto de la barra compacta superior (sin la barra de estado). */
val TopBarHeight = 52.dp

/**
 * Andamio de pantalla con lista. No existe `TopAppBar`: el encabezado es propio.
 *
 * - **Título grande** en negrita que forma parte del contenido y, al hacer scroll, se encoge y pasa
 *   a una barra superior pequeña de vidrio (*large title collapse*). En cuanto el contenido empieza
 *   a pasar por debajo de la barra de estado aparece un velo con **desenfoque progresivo**, de modo
 *   que nada flota sobre las portadas sin fondo.
 * - Las [actions] (el avatar del perfil en las pestañas) viven en esa barra.
 *
 * La lista es su propia fuente de desenfoque (`HazeState` local), independiente de la de la app.
 */
@Composable
fun ScreenScaffold(
    title: String,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    listState: LazyListState = rememberLazyListState(),
    actions: @Composable RowScope.() -> Unit = {},
    keepCupertinoActionsOnScroll: Boolean = false,
    content: LazyListScope.() -> Unit,
) {
    val type = OndaraTheme.type
    val colors = OndaraTheme.colors
    val materials = OndaraTheme.materials
    val density = LocalDensity.current
    val status = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val large = onBack == null
    val cupertino = large && OndaraTheme.cupertinoChrome && OndaraTheme.spec.largeTitles
    var titleHeight by remember { mutableIntStateOf(1) }
    val collapseRange = titleHeight.toFloat().coerceAtLeast(1f)
    val scrimRange = with(density) { 20.dp.toPx() }
    val offset by remember(listState) {
        derivedStateOf { if (listState.firstVisibleItemIndex > 0) Float.MAX_VALUE else listState.firstVisibleItemScrollOffset.toFloat() }
    }
    val compactCupertino by remember(listState, cupertino) {
        derivedStateOf { cupertino && offset >= titleHeight * CupertinoCollapseStart }
    }
    val chrome = LocalChromeState.current
    val brandBackground = OndaraTheme.brandBackground
    val darkBrand = brandBackground && OndaraTheme.targetColors.isDark
    val haze = if (!brandBackground && materials.blur > 0.dp) remember { HazeState() } else null
    val headerBackground = if (brandBackground) BrandElevation.FLOATING.surfaceColor else colors.background
    Box(modifier.fillMaxSize().padding(start = LocalStartInset.current)) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(if (haze != null) Modifier.hazeSource(haze) else Modifier)
                .then(if (chrome != null) Modifier.nestedScroll(chrome.connection) else Modifier),
            contentPadding = PaddingValues(
                top = status + if (cupertino) OndaraTheme.spacing.sm else TopBarHeight,
                bottom = LocalBottomInset.current + OndaraTheme.spacing.xxl,
            ),
        ) {
            item(key = "__title", contentType = "title") {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .onSizeChanged { titleHeight = it.height }
                        .drawWithContent {
                            // El área que cruza la barra deja de dibujarse y no entra en la fuente Haze.
                            clipRect(top = offset.coerceIn(0f, size.height)) { this@drawWithContent.drawContent() }
                        }
                        .padding(horizontal = OndaraTheme.spacing.screen)
                        .padding(top = if (large) 0.dp else OndaraTheme.spacing.xs, bottom = OndaraTheme.spacing.lg)
                        .graphicsLayer {
                            // El título grande se encoge hacia su esquina y se desvanece.
                            val t = (offset / (collapseRange * 0.65f)).coerceIn(0f, 1f)
                            val s = 1f - t * 0.2f
                            scaleX = s
                            scaleY = s
                            alpha = 1f - t
                            transformOrigin = TransformOrigin(0f, 1f)
                        },
                ) {
                    if (cupertino) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(title, Modifier.weight(1f).semantics { heading() }, style = type.largeTitle, maxLines = 2)
                            if (keepCupertinoActionsOnScroll) {
                                Spacer(Modifier.width(OndaraTheme.spacing.touch))
                            } else actions()
                        }
                    } else {
                        Text(
                            if (type.uppercaseLabels) title.uppercase() else title,
                            Modifier.semantics { heading() },
                            style = if (large) type.largeTitle else type.display,
                            maxLines = 2,
                        )
                    }
                    if (subtitle != null) {
                        Spacer(Modifier.height(OndaraTheme.spacing.xxs))
                        Text(subtitle, style = if (brandBackground && large) type.body else type.caption, color = colors.onMuted, maxLines = 2)
                    }
                }
            }
            content()
        }
        if (cupertino) {
            val actionInset = if (keepCupertinoActionsOnScroll) OndaraTheme.spacing.screen else 0.dp
            if (compactCupertino) {
                CupertinoCompactHeader(title, haze, status, actionInset) { offset / collapseRange }
            }
            if (keepCupertinoActionsOnScroll) {
                val top = status + if (compactCupertino) 0.dp else OndaraTheme.spacing.sm
                Row(
                    Modifier.align(Alignment.TopEnd).padding(top = top, end = actionInset)
                        .height(CupertinoCompactHeight),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
            return@Box
        }
        Box(Modifier.fillMaxWidth().height(status + TopBarHeight)) {
            // Velo: vidrio con desenfoque progresivo (o tinte sólido en temas mate), visible en cuanto hay scroll.
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = (offset / scrimRange).coerceIn(0f, 1f) }
                    .then(
                        if (haze != null) {
                            Modifier.hazeEffect(
                                haze,
                                HazeStyle(
                                    backgroundColor = colors.background,
                                    tints = listOf(HazeTint(colors.background.copy(alpha = 0.92f))),
                                    blurRadius = materials.blur,
                                    noiseFactor = 0f,
                                    fallbackTint = HazeTint(colors.background.copy(alpha = 0.92f)),
                                ),
                            ) { progressive = HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0.85f) }
                        } else {
                            Modifier.background(headerBackground)
                        },
                    ),
            )
            if (haze == null && materials.hairline) {
                val edgeHeight = if (darkBrand) with(density) { 1f.toDp() } else 1.dp
                val edgeColor = if (darkBrand) BrandDarkOutline else colors.outline.copy(alpha = 0.6f)
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(edgeHeight)
                        .graphicsLayer { alpha = (offset / scrimRange).coerceIn(0f, 1f) }.background(edgeColor),
                )
            }
            Text(
                title,
                Modifier.align(Alignment.BottomCenter).padding(bottom = 15.dp).widthIn(max = 220.dp)
                    .graphicsLayer { alpha = ((offset - collapseRange * 0.6f) / (collapseRange * 0.4f)).coerceIn(0f, 1f) },
                style = type.headline,
                maxLines = 1,
            )
            Row(
                Modifier.fillMaxWidth().statusBarsPadding().height(TopBarHeight)
                    .padding(horizontal = if (brandBackground) OndaraTheme.spacing.md else OndaraTheme.spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) OndaraIconButton(OndaraIcons.Back, "Atrás", onBack)
                Spacer(Modifier.weight(1f))
                actions()
            }
        }
    }
}

private val CupertinoCompactHeight = 48.dp
private const val CupertinoCollapseStart = 0.55f
private const val CupertinoCollapseSpan = 0.25f

@Composable
private fun CupertinoCompactHeader(
    title: String, haze: HazeState?, status: Dp, actionInset: Dp, collapse: () -> Float,
) {
    CompositionLocalProvider(LocalHazeState provides haze) {
        GlassSurface(
            Modifier.fillMaxWidth().height(status + CupertinoCompactHeight)
                .graphicsLayer { alpha = ((collapse() - CupertinoCollapseStart) / CupertinoCollapseSpan).coerceIn(0f, 1f) },
            shape = RectangleShape, tint = OndaraTheme.colors.background, hairline = false,
        ) {
            Box(Modifier.fillMaxSize().padding(top = status), contentAlignment = Alignment.Center) {
                Text(
                    title, Modifier.padding(horizontal = OndaraTheme.spacing.touch + actionInset).semantics { heading() },
                    style = OndaraTheme.type.headline, maxLines = 1, textAlign = TextAlign.Center,
                )
                Hairline(Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

data class NavItem(val icon: ImageVector, val label: String)

/** Alto de la píldora de pestañas y de los círculos de vidrio de la barra inferior. */
val NavPillHeight = 58.dp

/** Separación de la barra inferior respecto a los bordes de la pantalla. */
val NavPillMargin = 12.dp

private const val BRAND_NAV_HIGHLIGHT_ALPHA = 0.06f

/**
 * Navegación principal; su forma depende de `ThemeSpec.navigation`.
 *
 * - `FLOATING_GLASS_PILL`: una píldora de vidrio con las pestañas y, separado a la derecha, un
 *   círculo de vidrio para [search]. Con [collapsed] la píldora se encoge al icono de la pestaña
 *   activa (spring `dampingRatio 0.8`) y deja sitio al mini-reproductor; tocarla llama a [onExpand].
 * - `BOTTOM_BAR` y `SIDE_RAIL`: [search] es un destino más al final.
 *
 * @param selected índice de la pestaña activa, [items].size si lo activo es la búsqueda, -1 si ninguna.
 */
@Composable
fun OndaraNavigation(
    items: List<NavItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    search: NavItem? = null,
    collapsed: Boolean = false,
    onExpand: () -> Unit = {},
    style: NavStyle = OndaraTheme.spec.navigation,
) {
    val all = remember(items, search) { if (search != null) items + search else items }
    when (style) {
        NavStyle.FLOATING_GLASS_PILL -> GlassPillNav(items, selected, onSelect, modifier, search, collapsed, onExpand)
        NavStyle.BOTTOM_BAR -> BottomBarNav(all, selected, onSelect, modifier)
        NavStyle.SIDE_RAIL -> SideRailNav(all, selected, onSelect, modifier)
    }
}

/** Medición y reparto O(n + l) para n pestañas y l caracteres; desplazamiento O(1) por frame. */
@Composable
private fun GlassPillNav(
    items: List<NavItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
    search: NavItem?,
    collapsed: Boolean,
    onExpand: () -> Unit,
) {
    val colors = OndaraTheme.colors
    val motion = OndaraTheme.motion
    val opaque = OndaraTheme.brandBackground
    val darkBrand = opaque && OndaraTheme.targetColors.isDark
    val surface = if (opaque) BrandElevation.RESIZABLE.surfaceColor else colors.surface
    val navSpring = motion.tabSelection<Float>()
    val searchSelected = selected == items.size
    // Con la búsqueda activa (o en una pantalla de detalle) la píldora recuerda la última pestaña.
    var lastTab by rememberSaveable { mutableIntStateOf(0) }
    if (selected in items.indices) lastTab = selected
    val t by animateFloatAsState(if (collapsed) 1f else 0f, navSpring, label = "navCollapse")
    val lite = OndaraTheme.lite
    val indicator = updateTransition(lastTab, label = "Resaltado de pestaña")
    val lead by indicator.animateFloat(transitionSpec = { motion.tabSelection() }, label = "Borde delantero") { it.toFloat() }
    val trail by indicator.animateFloat(transitionSpec = { motion.tabSelection(leading = lite) }, label = "Borde trasero") { it.toFloat() }
    val indicatorAlpha by animateFloatAsState(
        if (selected in items.indices) 1f else 0f, motion.navigationFade(), label = "Opacidad del resaltado",
    )
    BoxWithConstraints(
        modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = NavPillMargin).padding(bottom = NavPillMargin),
    ) {
        val gap = OndaraTheme.spacing.sm
        val expandedWidth = maxWidth - if (search != null) NavPillHeight + gap else 0.dp
        val inner = 5.dp
        val measurer = rememberTextMeasurer()
        val type = OndaraTheme.type
        val widths = remember(items, type, measurer) {
            items.map { item ->
                val label = if (type.uppercaseLabels) item.label.uppercase() else item.label
                measurer.measure(label, type.label, softWrap = false).size.width.toFloat()
            }
        }
        val available = expandedWidth - inner * 2
        val minimum = OndaraTheme.spacing.touch
        val extra = (available - minimum * items.size).coerceAtLeast(0.dp)
        val totalWidth = widths.sum().coerceAtLeast(1f)
        val slots = widths.map { minimum + extra * (it / totalWidth) }
        val starts = slots.runningFold(0.dp) { sum, width -> sum + width }
        val slot = slots[lastTab]
        val highlight = if (opaque) {
            val alpha = if (darkBrand) BRAND_DARK_NAV_HIGHLIGHT_ALPHA else BRAND_NAV_HIGHLIGHT_ALPHA
            colors.accent.copy(alpha = alpha).compositeOver(surface)
        } else colors.onBackground.copy(alpha = if (colors.isDark) 0.14f else 0.1f)
        GlassSurface(
            Modifier
                .align(Alignment.CenterStart)
                .layout { measurable, constraints ->
                    // El ancho se interpola en la fase de layout: la animación no recompone.
                    val width = lerp(expandedWidth, NavPillHeight, t.coerceIn(0f, 1f)).roundToPx()
                    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
                    layout(width, placeable.height) { placeable.place(0, 0) }
                }
                .height(NavPillHeight)
                .then(if (collapsed) Modifier.pressable(haptic = true, onClickLabel = "Mostrar pestañas", onClick = onExpand) else Modifier),
            shape = CircleShape,
            tint = surface,
            opaque = opaque,
            elevation = BrandElevation.RESIZABLE,
        ) {
            Box(
                Modifier.fillMaxSize().wrapContentWidth(Alignment.Start, unbounded = true).graphicsLayer {
                    // Al encogerse, la fila se desliza para dejar el icono activo centrado en el círculo.
                    val collapsedShift = -(inner + starts[lastTab] + slot / 2 - NavPillHeight / 2).toPx()
                    translationX = collapsedShift * t.coerceIn(0f, 1f)
                },
            ) {
                // Resaltado redondeado que se desliza entre pestañas.
                Box(
                    Modifier
                        .padding(vertical = inner)
                        .graphicsLayer {
                            val left = minOf(lead, trail).coerceIn(0f, items.lastIndex.toFloat())
                            val right = maxOf(lead, trail).coerceIn(0f, items.lastIndex.toFloat())
                            val l = left.toInt()
                            val r = right.toInt()
                            val start = lerp(starts[l], starts[l + 1], left - l)
                            val end = lerp(starts[r + 1], starts[(r + 2).coerceAtMost(items.size)], right - r)
                            translationX = (inner + start).toPx()
                            transformOrigin = TransformOrigin(0f, .5f)
                            scaleX = ((end - start) / slot).coerceAtLeast(0f)
                            alpha = indicatorAlpha * (1f - t).coerceIn(0f, 1f)
                        }
                        .width(slot)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(highlight),
                )
                Row(Modifier.padding(horizontal = inner).fillMaxHeight().width(available)) {
                    items.forEachIndexed { i, item ->
                        val active = i == selected
                        val tint = if (active || (i == lastTab && collapsed)) colors.accent else colors.onBackground
                        Column(
                            Modifier
                                .width(slots[i])
                                .fillMaxHeight()
                                .graphicsLayer { alpha = if (i == lastTab) 1f else (1f - t * 1.6f).coerceIn(0f, 1f) }
                                .then(if (collapsed) Modifier else Modifier.pressable(haptic = true, role = Role.Tab) { onSelect(i) })
                                .semantics(mergeDescendants = true) {
                                    this.selected = active
                                    contentDescription = item.label
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(item.icon, null, Modifier.graphicsLayer { translationY = 7.dp.toPx() * t.coerceIn(0f, 1f) }, tint = tint, size = 22.dp)
                            NavigationLabel(
                                item.label,
                                Modifier.padding(top = 2.dp).graphicsLayer { alpha = (1f - t * 2f).coerceIn(0f, 1f) },
                                color = tint,
                            )
                        }
                    }
                }
            }
        }
        if (search != null) {
            GlassSurface(
                Modifier
                    .align(Alignment.CenterEnd)
                    .size(NavPillHeight)
                    .pressable(haptic = true, role = Role.Tab) { onSelect(items.size) }
                    .semantics {
                        this.selected = searchSelected
                        contentDescription = search.label
                    },
                shape = CircleShape,
                tint = surface,
                contentAlignment = Alignment.Center,
                opaque = opaque,
            ) {
                if (searchSelected && darkBrand) {
                    Spacer(Modifier.matchParentSize().background(highlight))
                }
                Icon(search.icon, null, tint = if (searchSelected) colors.accent else colors.onBackground, size = 22.dp)
            }
        }
    }
}

/**
 * Etiqueta de pestaña que siempre se lee completa: si no cabe en su ancho (fuente del sistema grande), baja la
 * fuente en pasos de 0,25 sp con el *auto-size* de Compose hasta [NavLabelMinSize]; nunca recorta con elipsis.
 * Búsqueda por pasos: O(k·l) en el peor caso para k pasos y l caracteres, solo al cambiar ancho o texto.
 */
@Composable
internal fun NavigationLabel(
    label: String,
    modifier: Modifier = Modifier,
    color: Color = OndaraTheme.colors.onMuted,
    compact: Boolean = false,
) {
    val type = OndaraTheme.type
    val style = if (compact) {
        type.label.copy(fontSize = CupertinoTabLabelSize, lineHeight = CupertinoTabLabelLine, fontWeight = FontWeight.Medium)
    } else type.label
    BasicText(
        if (type.uppercaseLabels) label.uppercase() else label,
        modifier,
        style = style.merge(TextStyle(color = color, textAlign = TextAlign.Center)),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Clip,
        autoSize = TextAutoSize.StepBased(minFontSize = NavLabelMinSize, maxFontSize = style.fontSize, stepSize = 0.25.sp),
    )
}

private val NavLabelMinSize = 7.sp
private val CupertinoTabLabelSize = 10.sp
private val CupertinoTabLabelLine = 12.sp
private val CupertinoTabIconGray = Color(0xFF8E8E93)

/** Alto visible de la barra compacta de pestañas, sin el área de navegación del sistema. */
val CupertinoTabBarHeight = 50.dp

@Composable
private fun BottomBarNav(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier) {
    val colors = OndaraTheme.colors
    val cupertino = OndaraTheme.cupertinoChrome
    GlassSurface(
        modifier.fillMaxWidth(), shape = if (cupertino) RectangleShape else RoundedCornerShape(0.dp),
        tint = if (cupertino) colors.background else colors.surface,
        hairline = !cupertino && OndaraTheme.materials.hairline,
    ) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().height(if (cupertino) CupertinoTabBarHeight else 58.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEachIndexed { i, item ->
                val tint = if (i == selected) colors.accent else colors.onMuted
                Column(
                    Modifier
                        .weight(1f)
                        .pressable(haptic = true, role = Role.Tab) { onSelect(i) }
                        .semantics(mergeDescendants = true) {
                            this.selected = i == selected
                            contentDescription = item.label
                        }
                        .fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val iconTint = if (cupertino && i != selected) CupertinoTabIconGray else tint
                    val focus by animateFloatAsState(if (i == selected) 1f else 0f, OndaraTheme.motion.fade(OndaraTheme.motion.fastMs), label = "tabFocus")
                    val reduced = OndaraTheme.motion.reduced
                    Icon(item.icon, null, Modifier.graphicsLayer {
                        if (!reduced) {
                            translationY = -2.dp.toPx() * focus
                            scaleX = 1f + .08f * focus
                            scaleY = scaleX
                        }
                    }, tint = iconTint)
                    Spacer(Modifier.height(3.dp))
                    NavigationLabel(item.label, color = tint, compact = cupertino)
                }
            }
        }
        if (cupertino) Hairline(Modifier.align(Alignment.TopCenter))
    }
}

@Composable
private fun SideRailNav(items: List<NavItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier) {
    val colors = OndaraTheme.colors
    Row(modifier.fillMaxHeight().background(colors.background)) {
        Column(
            Modifier.fillMaxHeight().width(RailWidth).statusBarsPadding().navigationBarsPadding(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            items.forEachIndexed { i, item ->
                val active = i == selected
                val mark by animateFloatAsState(if (active) 1f else 0f, OndaraTheme.motion.spring(), label = "rail")
                Row(
                    Modifier
                        .pressable(haptic = true, role = Role.Tab) { onSelect(i) }
                        .semantics { this.selected = active }
                        .fillMaxWidth()
                        .height(64.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.width(3.dp).height(28.dp).graphicsLayer { scaleY = mark }.background(colors.accent))
                    Spacer(Modifier.weight(1f))
                    Icon(item.icon, item.label, tint = if (active) colors.onBackground else colors.onMuted)
                    Spacer(Modifier.weight(1f))
                    Spacer(Modifier.width(3.dp))
                }
            }
        }
        Box(Modifier.fillMaxHeight().width(1.dp).background(colors.outline))
    }
}

val RailWidth = 60.dp
val LocalPictureInPicture = staticCompositionLocalOf { false }

/**
 * Hoja inferior propia: entra con el spring del tema y se cierra arrastrando hacia abajo
 * (con háptico al soltar pasado el umbral).
 */
@Composable
fun OndaraSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    scrollContent: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalPictureInPicture.current) return
    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(1f) }
    val drag = remember { Animatable(0f) }
    LaunchedEffect(motion, lite) { offset.animateTo(0f, motion.sheet(lite)) }
    fun close() {
        scope.launch {
            offset.animateTo(1f, motion.sheet(lite))
            onDismiss()
        }
    }
    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .drawBehind { drawRect(Color.Black, alpha = 0.5f * (1f - offset.value.coerceIn(0f, 1f))) }
                .pointerInput(Unit) { detectTapGestures { close() } }
                .safeDrawingPadding().imePadding(),
            contentAlignment = Alignment.BottomCenter,
        ) {
            val viewport = maxHeight
            Surface(
                modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = viewport)
                    .graphicsLayer { alpha = if (lite && !motion.reduced) 1f - offset.value.coerceIn(0f, 1f) else 1f }
                    .offset { IntOffset(0, ((if (lite || motion.reduced) 0f else offset.value * viewport.toPx()) + drag.value).roundToInt()) }
                    .pointerInput(Unit) { detectTapGestures { } },
                shape = RoundedCornerShape(topStart = OndaraTheme.shapes.mediumRadius + 8.dp, topEnd = OndaraTheme.shapes.mediumRadius + 8.dp),
                color = OndaraTheme.colors.surface,
            ) {
                Column(Modifier.fillMaxWidth().padding(bottom = OndaraTheme.spacing.lg)) {
                    Box(
                        Modifier.fillMaxWidth().height(OndaraTheme.spacing.touch).pointerInput(viewport) {
                            detectVerticalDragGestures(
                                onDragCancel = { scope.launch { drag.animateTo(0f, motion.sheet(lite)) } },
                                onDragEnd = {
                                    if (drag.value > minOf(140.dp, viewport / 3).toPx()) {
                                        haptics.edge()
                                        close()
                                    } else scope.launch { drag.animateTo(0f, motion.sheet(lite)) }
                                },
                            ) { change, amount ->
                                change.consume()
                                scope.launch { drag.snapTo((drag.value + amount).coerceAtLeast(0f)) }
                            }
                        },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(40.dp, 4.dp).clip(CircleShape).background(OndaraTheme.colors.outline))
                    }
                    if (title != null) {
                        Text(
                            title,
                            Modifier.padding(horizontal = OndaraTheme.spacing.screen, vertical = OndaraTheme.spacing.sm).semantics { heading() },
                            style = OndaraTheme.type.title,
                            maxLines = 2,
                        )
                    }
                    val scroll = if (scrollContent) Modifier.verticalScroll(rememberScrollState()) else Modifier
                    Column(Modifier.fillMaxWidth().weight(1f, fill = false).then(scroll), content = content)
                }
            }
        }
    }
}

/**
 * Hoja **sin ventana propia**: se compone en la raíz de la app, como hermana de la fuente
 * de desenfoque. En Ondara oscuro usa la superficie opaca de los controles flotantes.
 *
 * Entra con el spring del tema creciendo desde [origin] (p. ej. la esquina del avatar) y se cierra
 * arrastrando hacia abajo, tocando fuera o con [dismissRequests] (botón atrás, que gestiona el llamador).
 */
@Composable
fun GlassOverlaySheet(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    origin: TransformOrigin = TransformOrigin(0.5f, 1f),
    content: @Composable ColumnScope.() -> Unit,
) {
    val motion = OndaraTheme.motion
    val lite = OndaraTheme.lite
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val drag = remember { Animatable(0f) }
    var rendered by remember { mutableStateOf(false) }
    LaunchedEffect(visible, motion, lite) {
        if (visible) {
            rendered = true
            drag.snapTo(0f)
            progress.animateTo(1f, motion.sheet(lite))
        } else {
            progress.animateTo(0f, motion.sheet(lite))
            rendered = false
        }
    }
    if (!rendered) return
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(Color.Black, alpha = 0.42f * progress.value.coerceIn(0f, 1f)) }
            .pointerInput(Unit) { detectTapGestures { onDismiss() } },
        contentAlignment = Alignment.BottomCenter,
    ) {
        GlassSurface(
            modifier
                .padding(horizontal = OndaraTheme.spacing.sm)
                .navigationBarsPadding()
                .padding(bottom = OndaraTheme.spacing.sm)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .graphicsLayer {
                    val p = progress.value
                    val s = if (lite || motion.reduced) 1f else 0.72f + 0.28f * p
                    scaleX = s
                    scaleY = s
                    alpha = p.coerceIn(0f, 1f)
                    transformOrigin = origin
                    translationY = drag.value
                }
                .pointerInput(Unit) { detectTapGestures { } }
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            if (drag.value > 120.dp.toPx()) {
                                haptics.edge()
                                onDismiss()
                            } else {
                                scope.launch { drag.animateTo(0f, motion.sheet(lite)) }
                            }
                        },
                    ) { change, amount ->
                        change.consume()
                        scope.launch { drag.snapTo((drag.value + amount).coerceAtLeast(0f)) }
                    }
                },
            shape = OndaraTheme.shapes.large,
            opaque = OndaraTheme.brandBackground && OndaraTheme.targetColors.isDark,
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = OndaraTheme.spacing.md)) {
                Box(
                    Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp, bottom = 6.dp)
                        .size(40.dp, 4.dp).clip(CircleShape).background(OndaraTheme.colors.onMuted.copy(alpha = 0.5f)),
                )
                content()
            }
        }
    }
}

/** Diálogo de confirmación / entrada propio. */
@Composable
fun OndaraDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmText: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    text: String? = null,
    dismissText: String = "Cancelar",
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val motion = OndaraTheme.motion
    if (LocalPictureInPicture.current) return
    val lite = OndaraTheme.lite
    val progress = remember { Animatable(if (motion.reduced) 1f else 0f) }
    LaunchedEffect(motion, lite) { progress.animateTo(1f, motion.sheet(lite)) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier.padding(OndaraTheme.spacing.md).widthIn(max = 420.dp).graphicsLayer {
                val p = if (motion.reduced) 1f else progress.value.coerceIn(0f, 1f)
                val scale = if (lite) 1f else .9f + .1f * p
                scaleX = scale
                scaleY = scale
                alpha = p
            },
            shape = OndaraTheme.shapes.large,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(OndaraTheme.spacing.lg)) {
                Text(title, Modifier.semantics { heading() }, style = OndaraTheme.type.title)
                if (text != null) {
                    Spacer(Modifier.height(OndaraTheme.spacing.sm))
                    Text(text, color = OndaraTheme.colors.onMuted)
                }
                Spacer(Modifier.height(OndaraTheme.spacing.lg))
                content()
                Spacer(Modifier.height(OndaraTheme.spacing.lg))
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.sm, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(OndaraTheme.spacing.xs),
                ) {
                    OndaraButton(dismissText, onDismiss, style = ButtonStyle.GHOST)
                    OndaraButton(confirmText, onConfirm, enabled = confirmEnabled)
                }
            }
        }
    }
}

private val BrandLightBackgroundBottom = Color(0xFFF1F5F6)
internal val BrandDarkBackgroundTop = Color(0xFF000000)
internal val BrandDarkBackgroundBottom = Color(0xFF000000)

internal fun brandBackgroundBottom(dark: Boolean): Color = if (dark) BrandDarkBackgroundBottom else BrandLightBackgroundBottom

/** Fondo fijo en ambas apariencias de Ondara. Los demás temas aplican su fondo y su grano. */
@Composable
fun OndaraBackground(
    modifier: Modifier = Modifier,
    blurredArtwork: (@Composable BoxScope.() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    if (OndaraTheme.brandBackground) {
        Box(modifier.fillMaxSize().brandBackground(OndaraTheme.targetColors.isDark), content = content)
        return
    }

    val spec = OndaraTheme.spec
    val colors = OndaraTheme.colors
    Box(modifier.fillMaxSize().background(colors.background).grain(spec.grain)) {
        when (spec.background) {
            BackgroundStyle.SOLID -> Unit
            BackgroundStyle.MESH_GRADIENT -> MeshGradientBackground(OndaraTheme.artwork, Modifier.fillMaxSize(), dim = 0.62f)
            BackgroundStyle.BLURRED_ART -> if (blurredArtwork != null) {
                blurredArtwork()
                Box(Modifier.fillMaxSize().background(colors.background.copy(alpha = if (colors.isDark) 0.72f else 0.8f)))
            }
        }
        content()
    }
}

private fun Modifier.brandBackground(dark: Boolean): Modifier = drawWithCache {
    // En oscuro es negro puro; en claro, el blanco baja a un gris frío bajo los controles flotantes.
    val top = if (dark) BrandDarkBackgroundTop else Color.White
    val brush = Brush.verticalGradient(listOf(top, brandBackgroundBottom(dark)))
    onDrawBehind { drawRect(brush) }
}

/** Estado vacío / de error con acción opcional. */
@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    action: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(OndaraTheme.spacing.huge),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, tint = OndaraTheme.colors.onMuted, size = 44.dp)
        Spacer(Modifier.height(OndaraTheme.spacing.lg))
        Text(title, style = OndaraTheme.type.title, textAlign = TextAlign.Center)
        if (message != null) {
            Spacer(Modifier.height(OndaraTheme.spacing.xs))
            Text(message, color = OndaraTheme.colors.onMuted, textAlign = TextAlign.Center)
        }
        if (action != null && onAction != null) {
            Spacer(Modifier.height(OndaraTheme.spacing.xl))
            OndaraButton(action, onAction, style = ButtonStyle.TONAL)
        }
    }
}

/** Padding inferior estándar para contenido que no usa [ScreenScaffold]. */
@Composable
fun bottomContentPadding(extra: Dp = 0.dp): Dp =
    LocalBottomInset.current + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + extra
