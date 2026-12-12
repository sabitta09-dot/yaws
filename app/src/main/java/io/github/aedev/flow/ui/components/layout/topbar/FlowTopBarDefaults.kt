package io.github.aedev.flow.ui.components.layout.topbar

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared look of every non-player top bar.
 *
 * The values here are not Material defaults on purpose: Flow paints screens on
 * `colorScheme.background` rather than `surface`, and [WindowInsets] owns no status-bar padding
 * because the root `Scaffold` in `FlowApp` already consumes `WindowInsets.systemBars`. Letting a
 * `TopAppBar` apply its own insets would double the status-bar gap on every screen.
 */
object FlowTopBarDefaults {
    /** Status bar padding is applied once by the root scaffold, never by an individual bar. */
    val WindowInsets: WindowInsets = WindowInsets(0.dp)

    /**
     * Internal because [TopAppBarColors] is an experimental Material type: exposing it would force
     * every calling screen to opt in, which is exactly what this component exists to avoid.
     */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    internal fun colors(): TopAppBarColors =
        TopAppBarDefaults.topAppBarColors(
            // YAWS: inside a glass host (YawsScaffold, the scroll-away header) the host draws the
            // blurred glass, so the bar itself is clear; elsewhere it stays lightly translucent.
            containerColor =
                if (io.github.aedev.flow.ui.yaws.LocalYawsBarGlassHost.current) {
                    androidx.compose.ui.graphics.Color.Transparent
                } else {
                    MaterialTheme.colorScheme.background.copy(alpha = 0.72f)
                },
            scrolledContainerColor =
                if (io.github.aedev.flow.ui.yaws.LocalYawsBarGlassHost.current) {
                    androidx.compose.ui.graphics.Color.Transparent
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.70f)
                },
            titleContentColor = MaterialTheme.colorScheme.onBackground,
            navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )

    /** YAWS v2.1: slim iOS-like bar height (Material's is 64 dp). */
    val BarHeight = 46.dp

    /** Icon buttons inside the action capsule: 40 dp targets drawn at 0.9 -> 36 dp, 21.6 dp icons. */
    val ActionTarget = 40.dp
    const val ActionScale = 0.9f

    val titleStyle: TextStyle
        @Composable get() =
            MaterialTheme.typography.titleLarge.copy(
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                lineHeight = 24.sp,
            )

    val subtitleStyle: TextStyle
        @Composable get() = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 13.sp)
}
