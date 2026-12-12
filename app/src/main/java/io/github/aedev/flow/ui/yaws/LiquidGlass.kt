/*
 * YAWS liquid glass (v2)
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * The iOS-style "liquid glass" toolkit used across YAWS.
 *
 * How the blur works: a container marks the layer that sits *behind* its glass with Haze's
 * `hazeSource` and hands that [HazeState] to its glass children through [LocalYawsHazeState]
 * (a glass surface must never be inside the source it blurs, so every container provides the state
 * only to the overlay that floats over its content):
 *  - [YawsScaffold]: page content under a glass top bar (content scrolls behind the bar).
 *  - FlowScrollAwayLayout: the Home / Subscriptions header over the feed.
 *  - FlowNavigationChrome: the bottom navigation bar over every page.
 *  - VideoPlayerHost: the player sheets (comments, description, queue, quality...) over the watch page.
 *  - [YawsGlassBackdrop]: glass cards (Settings, Trending) over a colourful backdrop.
 *
 * Blur engine (v2.1): Haze's GPU RenderEffect blur on Android 12+, for bars and sheets only.
 * Android 8-11 and every in-content card/row/chip use a frosted tint, which keeps weak phones smooth.
 */
package io.github.aedev.flow.ui.yaws

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.aedev.flow.ui.utils.reachUnderStatusBar

/** The Haze source the glass surfaces below may blur. Provided only to overlays that sit outside it. */
val LocalYawsHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Set to false to fall back to the plain frosted look everywhere (kept for low-end devices). */
val LocalYawsGlassBlur = staticCompositionLocalOf { true }

/** True while a [YawsScaffold] or the scroll-away header draws the glass behind a FlowTopBar. */
val LocalYawsBarGlassHost = staticCompositionLocalOf { false }

/**
 * A Haze state. YAWS v2.1: real blur only on Android 12+ (GPU RenderEffect). The RenderScript
 * fallback on Android 8-11 copied the page to a bitmap every frame and made weak phones stutter,
 * so those phones get the frosted tint instead.
 */
@Composable
fun rememberYawsHazeState(): HazeState = rememberHazeState(blurEnabled = YawsGlass.blurSupported)

/** Marks the layer glass bars blur; a no-op where blur is off (nothing records the page then). */
fun Modifier.yawsHazeSource(state: HazeState): Modifier = if (YawsGlass.blurSupported) this.hazeSource(state) else this

object YawsGlass {
    val PillShape: Shape = CircleShape
    val CardShape: Shape = RoundedCornerShape(24.dp)
    val RimWidth: Dp = 1.dp
    val BlurRadius: Dp = 16.dp

    /** Fill used on video, where the picture can't be blurred: a dark smoked glass. */
    val OnVideoFill = Color(0xFF0E0F13).copy(alpha = 0.50f)

    /** Real blur only on Android 12+, and only for bars and sheets (never per-item cards). */
    val blurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    /** Kept for callers: true when the GPU blur path exists. */
    val cheapBlurAvailable: Boolean = blurSupported

    fun isDark(scheme: ColorScheme): Boolean = scheme.surface.luminance() < 0.5f

    /** The tint over a real blur: very clear, as on iOS. */
    fun blurTint(scheme: ColorScheme): Color = if (isDark(scheme)) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.26f)

    /** The tint when nothing is blurred (older Android for cards, or no source): visibly frosted. */
    fun frostedTint(scheme: ColorScheme): Color =
        if (isDark(scheme)) Color(0xFF2B2D34).copy(alpha = 0.62f) else Color(0xFFF7F8FC).copy(alpha = 0.66f)

    /** Kept for v1 callers: a translucent fill for Material buttons that draw their own container. */
    fun fill(
        scheme: ColorScheme,
        alpha: Float = 0.55f,
    ): Color {
        val base = if (isDark(scheme)) Color(0xFF34363E) else Color(0xFFFFFFFF)
        return base.copy(alpha = (alpha * 0.7f).coerceIn(0.18f, 0.6f))
    }

    fun highlight(dark: Boolean): Brush =
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.20f else 0.60f),
            0.5f to Color.White.copy(alpha = 0f),
        )

    fun rim(dark: Boolean): Brush =
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.42f else 0.95f),
            1f to Color.White.copy(alpha = if (dark) 0.10f else 0.35f),
        )
}

/**
 * The liquid-glass container: a real backdrop blur (when a [LocalYawsHazeState] is provided), a
 * very light tint, a top specular highlight and a bright 1 dp gradient rim. Apply before padding so
 * the glass covers the whole control.
 *
 * @param onVideo smoked glass for controls drawn over the video picture.
 * @param bar bars and sheets: blur on every Android version. Cards only blur on Android 12+.
 */
fun Modifier.liquidGlass(
    shape: Shape = YawsGlass.PillShape,
    onVideo: Boolean = false,
    fillAlpha: Float = 0.55f,
    useBlur: Boolean = true,
    bar: Boolean = false,
    rim: Boolean = true,
): Modifier =
    composed {
        val scheme = MaterialTheme.colorScheme
        val dark = onVideo || YawsGlass.isDark(scheme)
        // YAWS v2.1 (performance): only bars and sheets blur, and only on Android 12+. Cards, rows,
        // chips and buttons use the tint, so long lists never run one blur per item.
        val haze =
            if (onVideo || !useBlur || !bar || !YawsGlass.blurSupported || !LocalYawsGlassBlur.current) null else LocalYawsHazeState.current
        val blurOn = YawsGlass.blurSupported
        // Bars/sheets get a dense frost when they can't blur; cards stay clearer so the colour shows.
        val frosted = YawsGlass.frostedTint(scheme).let { if (bar) it else it.copy(alpha = if (dark) 0.40f else 0.46f) }
        val base = this.clip(shape)
        val filled =
            when {
                onVideo -> base.background(YawsGlass.OnVideoFill, shape)
                haze != null ->
                    base.hazeEffect(
                        state = haze,
                        style =
                            HazeStyle(
                                backgroundColor = scheme.background,
                                tint = HazeTint(YawsGlass.blurTint(scheme)),
                                blurRadius = YawsGlass.BlurRadius,
                                noiseFactor = 0f,
                                fallbackTint = HazeTint(frosted),
                            ),
                    ) {
                        blurEnabled = blurOn
                    }
                else -> base.background(frosted, shape)
            }
        val lit = filled.background(YawsGlass.highlight(dark), shape)
        if (rim) lit.border(YawsGlass.RimWidth, YawsGlass.rim(dark), shape) else lit
    }

/** A glass bar edge: blur + tint + highlight, with only a hairline at the bottom (top bars). */
fun Modifier.liquidGlassBar(): Modifier =
    composed {
        val dark = YawsGlass.isDark(MaterialTheme.colorScheme)
        val line = Color.White.copy(alpha = if (dark) 0.22f else 0.7f)
        this
            .liquidGlass(RectangleShape, bar = true, rim = false)
            .drawWithCache {
                onDrawWithContent {
                    drawContent()
                    drawRect(line, topLeft = Offset(0f, size.height - 1.dp.toPx()), size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
                }
            }
    }

/** Only the glass highlight and rim, for buttons that draw their own (translucent) fill. */
fun Modifier.glassRim(
    shape: Shape = YawsGlass.PillShape,
    onVideo: Boolean = false,
    highlightFraction: Float = 0.45f,
): Modifier =
    composed {
        val dark = onVideo || YawsGlass.isDark(MaterialTheme.colorScheme)
        val highlight =
            Brush.verticalGradient(
                0f to Color.White.copy(alpha = if (dark) 0.18f else 0.45f),
                highlightFraction to Color.White.copy(alpha = 0f),
            )
        // Drawn after the content, so a Material button's own container stays underneath the glass.
        this
            .drawWithCache {
                val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
                onDrawWithContent {
                    drawContent()
                    clipPath(path) { drawRect(highlight) }
                }
            }.border(YawsGlass.RimWidth, YawsGlass.rim(dark), shape)
    }

/** A springy press: shrinks a little under the finger and bounces back on release. */
fun Modifier.glassPressBounce(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.92f,
): Modifier =
    composed {
        val pressed by interactionSource.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) pressedScale else 1f,
            animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow),
            label = "glassPress",
        )
        this.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
    }

/** A round glass icon button (40 dp), used for the top-bar actions. */
@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    onVideo: Boolean = false,
    contentDescription: String? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier =
            modifier
                .padding(horizontal = 2.dp)
                .size(size)
                .glassPressBounce(interaction)
                .liquidGlass(CircleShape, onVideo = onVideo)
                .clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    role = Role.Button,
                    onClickLabel = contentDescription,
                    onClick = onClick,
                ),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/**
 * A glass pill chip with a text label. [selected] lights it with the accent colour, which is how
 * the player's Colour Boost / HDR toggles show they are on. [onLongClick] adds a long press.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GlassChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onVideo: Boolean = false,
    height: Dp = 28.dp,
    onLongClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    fontSize: androidx.compose.ui.unit.TextUnit = androidx.compose.ui.unit.TextUnit.Unspecified,
    horizontalPadding: Dp = 11.dp,
) {
    val interaction = remember { MutableInteractionSource() }
    val accent = MaterialTheme.colorScheme.primary
    val contentColor = if (onVideo) Color.White else MaterialTheme.colorScheme.onSurface
    Box(
        modifier =
            modifier
                .heightIn(min = height)
                .glassPressBounce(interaction)
                .liquidGlass(CircleShape, onVideo = onVideo)
                .then(
                    if (selected) {
                        Modifier.background(accent.copy(alpha = 0.55f), CircleShape)
                    } else {
                        Modifier
                    },
                ).combinedClickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    role = Role.Switch,
                    onLongClick = onLongClick,
                    onClick = onClick,
                ).padding(horizontal = horizontalPadding),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) {
                    leading()
                    if (label.isNotEmpty()) Spacer(Modifier.size(4.dp))
                }
                if (label.isNotEmpty()) {
                    Text(
                        text = label,
                        color = contentColor,
                        style = MaterialTheme.typography.labelLarge,
                        fontSize = fontSize,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * The colourful backdrop glass cards sit on: soft radial glows in the theme's accent colours. The
 * backdrop is its own Haze source, so every [liquidGlass] card inside [content] really blurs it.
 */
@Composable
fun YawsGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = YawsGlass.isDark(scheme)
    val glowA = scheme.primary.copy(alpha = if (dark) 0.34f else 0.26f)
    val glowB = scheme.tertiary.copy(alpha = if (dark) 0.30f else 0.22f)
    val glowC = scheme.secondary.copy(alpha = if (dark) 0.22f else 0.16f)
    val background = scheme.background
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(background)
                        drawRect(
                            Brush.radialGradient(
                                colors = listOf(glowA, Color.Transparent),
                                center = Offset(size.width * 0.12f, size.height * 0.10f),
                                radius = size.maxDimension * 0.55f,
                            ),
                        )
                        drawRect(
                            Brush.radialGradient(
                                colors = listOf(glowB, Color.Transparent),
                                center = Offset(size.width * 0.92f, size.height * 0.55f),
                                radius = size.maxDimension * 0.6f,
                            ),
                        )
                        drawRect(
                            Brush.radialGradient(
                                colors = listOf(glowC, Color.Transparent),
                                center = Offset(size.width * 0.3f, size.height * 0.95f),
                                radius = size.maxDimension * 0.5f,
                            ),
                        )
                    },
        )
        // Cards over the backdrop use the tint (no per-card blur), so nothing records it.
        Box(modifier = Modifier.fillMaxSize(), content = content)
    }
}

/**
 * Re-themes [content] with translucent container colours, so every Material card, list row and
 * sheet inside reads as glass over whatever is behind it.
 */
@Composable
fun ProvideGlassColors(
    alpha: Float = 0.62f,
    content: @Composable () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = YawsGlass.isDark(scheme)
    val pane = if (dark) Color(0xFF2A2B31) else Color.White
    val glass =
        scheme.copy(
            surfaceContainerLowest = pane.copy(alpha = alpha * 0.6f),
            surfaceContainerLow = pane.copy(alpha = alpha * 0.75f),
            surfaceContainer = pane.copy(alpha = alpha * 0.85f),
            surfaceContainerHigh = pane.copy(alpha = alpha),
            surfaceContainerHighest = pane.copy(alpha = (alpha + 0.12f).coerceAtMost(1f)),
        )
    MaterialTheme(
        colorScheme = glass,
        typography = MaterialTheme.typography,
        shapes = MaterialTheme.shapes,
        content = content,
    )
}

/**
 * A page frame with a liquid-glass top bar that the content scrolls *behind*: the content is the
 * Haze source, the bar blurs it, and the whole page reaches up under the transparent status bar.
 * The content gets the bar's height (status bar included) as its top padding; apply it as a lazy
 * list's `contentPadding` so rows slide under the glass.
 */
@Composable
fun YawsScaffold(
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    containerColor: Color = MaterialTheme.colorScheme.background,
    underStatusBar: Boolean = true,
    content: @Composable (PaddingValues) -> Unit,
) {
    val density = LocalDensity.current
    val statusTopPx = if (underStatusBar) WindowInsets.statusBars.getTop(density) else 0
    val statusTop = with(density) { statusTopPx.toDp() }
    var barHeightPx by remember { mutableIntStateOf(0) }
    val barHeight = if (barHeightPx > 0) with(density) { barHeightPx.toDp() } else statusTop + 48.dp
    val haze = rememberYawsHazeState()
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .then(if (underStatusBar) Modifier.reachUnderStatusBar(statusTopPx) else Modifier),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .yawsHazeSource(haze)
                    .background(containerColor),
        ) {
            content(PaddingValues(top = barHeight))
        }
        CompositionLocalProvider(
            LocalYawsHazeState provides haze,
            LocalYawsBarGlassHost provides true,
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .onSizeChanged { barHeightPx = it.height }
                        .liquidGlassBar(),
            ) {
                Spacer(Modifier.height(statusTop))
                topBar()
            }
        }
        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) { floatingActionButton() }
        Box(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) { snackbarHost() }
    }
}

/**
 * A soft, colourful wash made from a video's thumbnail (tiny image scaled up, blurred again on
 * Android 12+), so the glass buttons on the watch page have colour to refract.
 */
@Composable
fun YawsArtBackdrop(
    imageUrl: String?,
    modifier: Modifier = Modifier,
) {
    if (imageUrl.isNullOrEmpty()) return
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val dark = YawsGlass.isDark(scheme)
    val request = remember(imageUrl) { ImageRequest.Builder(context).data(imageUrl).size(48, 27).build() }
    val fade = scheme.background
    Box(modifier = modifier) {
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier =
                Modifier
                    .fillMaxSize()
                    // YAWS v2.1: no full-screen blur pass; the 48x27 image scaled up is already soft.
                    .graphicsLayer { alpha = if (dark) 0.50f else 0.40f },
        )
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to fade.copy(alpha = 0.10f),
                            0.6f to fade.copy(alpha = 0.55f),
                            1f to fade.copy(alpha = 0.92f),
                        ),
                    ),
        )
    }
}

/**
 * YAWS v2.1: draws [content] (Material icon buttons, which are 48 dp touch targets with 24 dp
 * icons) at [scale] and reports the scaled size to the layout, so a top-bar action capsule is
 * really slimmer (0.75 -> 36 dp tall, 18 dp icons) without rewriting every screen's buttons.
 */
@Composable
fun YawsCompact(
    scale: Float,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    androidx.compose.ui.layout.Layout(content = content, modifier = modifier) { measurables, constraints ->
        val loose = androidx.compose.ui.unit.Constraints()
        val placeables = measurables.map { it.measure(loose) }
        val w = placeables.maxOfOrNull { it.width } ?: 0
        val h = placeables.maxOfOrNull { it.height } ?: 0
        val sw = (w * scale).toInt().coerceAtMost(constraints.maxWidth)
        val sh = (h * scale).toInt().coerceAtMost(constraints.maxHeight)
        layout(sw, sh) {
            placeables.forEach { p ->
                p.placeWithLayer(0, 0) {
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                }
            }
        }
    }
}
