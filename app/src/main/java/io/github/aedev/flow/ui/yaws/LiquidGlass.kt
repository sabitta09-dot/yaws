/*
 * YAWS liquid glass
 *
 * This file is part of YAWS, a fork of Flow (https://github.com/Flow-Tube/Flow), GPL-3.0.
 *
 * A small toolkit for the frosted, translucent "liquid glass" look used across YAWS:
 *  - [liquidGlass]: a translucent fill, a soft top highlight and a thin bright rim. When a
 *    [HazeState] is provided through [LocalYawsHazeState] (the bottom navigation bar), the content
 *    behind is really blurred with Haze; everywhere else the fill alone gives the frosted look,
 *    which is also the fallback on older Android versions.
 *  - [glassRim]: only the highlight and rim, for Material buttons that already draw a fill.
 *  - [glassPressBounce]: the springy press scale every glass control uses.
 *  - [GlassIconButton] / [GlassChip]: ready-made round and pill glass controls.
 *  - [YawsGlassBackdrop] / [ProvideGlassColors]: a soft colourful backdrop and translucent
 *    surface colours, so whole screens (Settings, sheets) read as glass panes.
 */
package io.github.aedev.flow.ui.yaws

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** The Haze source that glass bars may blur. Only provided where the bar sits outside its source. */
val LocalYawsHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Set to false to fall back to the plain translucent look everywhere (kept for low-end devices). */
val LocalYawsGlassBlur = staticCompositionLocalOf { true }

object YawsGlass {
    val PillShape: Shape = CircleShape
    val RimWidth: Dp = 1.dp
    val BlurRadius: Dp = 28.dp

    /** Fill used on video, where nothing can be blurred: a dark smoked glass. */
    val OnVideoFill = Color(0xFF15161A).copy(alpha = 0.42f)

    fun isDark(scheme: ColorScheme): Boolean = scheme.surface.luminance() < 0.5f

    fun fill(
        scheme: ColorScheme,
        alpha: Float = 0.55f,
    ): Color {
        val base = if (isDark(scheme)) Color(0xFF26272C) else Color(0xFFFDFDFF)
        return base.copy(alpha = alpha)
    }

    fun highlight(dark: Boolean): Brush =
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.16f else 0.55f),
            0.55f to Color.White.copy(alpha = 0f),
        )

    fun rim(dark: Boolean): Brush =
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = if (dark) 0.42f else 0.95f),
            1f to Color.White.copy(alpha = if (dark) 0.08f else 0.30f),
        )
}

/**
 * The liquid-glass container: translucent fill (blurred backdrop when available), a soft top
 * highlight and a thin rim. Apply before padding so the glass covers the whole control.
 *
 * @param onVideo smoked glass for controls drawn over the video picture.
 */
fun Modifier.liquidGlass(
    shape: Shape = YawsGlass.PillShape,
    onVideo: Boolean = false,
    fillAlpha: Float = 0.55f,
    useBlur: Boolean = true,
): Modifier =
    composed {
        val scheme = MaterialTheme.colorScheme
        val dark = onVideo || YawsGlass.isDark(scheme)
        val haze = if (onVideo || !useBlur || !LocalYawsGlassBlur.current) null else LocalYawsHazeState.current
        val fill = if (onVideo) YawsGlass.OnVideoFill else YawsGlass.fill(scheme, if (haze != null) fillAlpha * 0.7f else fillAlpha + 0.15f)
        val base = this.clip(shape)
        val filled =
            if (haze != null) {
                base.hazeEffect(
                    state = haze,
                    style =
                        HazeStyle(
                            backgroundColor = scheme.surface,
                            tint = HazeTint(fill),
                            blurRadius = YawsGlass.BlurRadius,
                            noiseFactor = 0.04f,
                        ),
                )
            } else {
                base.background(fill, shape)
            }
        filled
            .background(YawsGlass.highlight(dark), shape)
            .border(YawsGlass.RimWidth, YawsGlass.rim(dark), shape)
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
                0f to Color.White.copy(alpha = if (dark) 0.12f else 0.30f),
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
 * the player's Colour Boost / HDR toggles show they are on.
 */
@Composable
fun GlassChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    onVideo: Boolean = false,
    height: Dp = 28.dp,
    leading: (@Composable () -> Unit)? = null,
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
                ).clickable(
                    interactionSource = interaction,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    role = Role.Switch,
                    onClick = onClick,
                ).padding(horizontal = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                if (leading != null) {
                    leading()
                    if (label.isNotEmpty()) androidx.compose.foundation.layout.Spacer(Modifier.size(4.dp))
                }
                if (label.isNotEmpty()) {
                    Text(
                        text = label,
                        color = contentColor,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * The soft, colourful backdrop glass panes sit on: two blurred-looking radial glows in the theme's
 * accent colours over the background. Gives the translucent cards something to refract.
 */
@Composable
fun YawsGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val dark = YawsGlass.isDark(scheme)
    val glowA = scheme.primary.copy(alpha = if (dark) 0.22f else 0.16f)
    val glowB = scheme.tertiary.copy(alpha = if (dark) 0.18f else 0.14f)
    val background = scheme.background
    Box(
        modifier =
            modifier
                .fillMaxSize()
                .drawBehind {
                    drawRect(background)
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(glowA, Color.Transparent),
                            center = Offset(size.width * 0.15f, size.height * 0.12f),
                            radius = size.maxDimension * 0.55f,
                        ),
                    )
                    drawRect(
                        Brush.radialGradient(
                            colors = listOf(glowB, Color.Transparent),
                            center = Offset(size.width * 0.9f, size.height * 0.65f),
                            radius = size.maxDimension * 0.6f,
                        ),
                    )
                },
        content = content,
    )
}

/**
 * Re-themes [content] with translucent container colours, so every Material card, list row and
 * sheet inside reads as frosted glass over [YawsGlassBackdrop].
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
