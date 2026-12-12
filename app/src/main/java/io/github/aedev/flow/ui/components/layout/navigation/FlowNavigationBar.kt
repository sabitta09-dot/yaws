package io.github.aedev.flow.ui.components.layout.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ripple
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationItemIconPosition
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarArrangement
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import io.github.aedev.flow.R
import io.github.aedev.flow.data.local.NavBarLabels
import io.github.aedev.flow.ui.utils.LocalWindowSizeClass
import io.github.aedev.flow.ui.utils.isMediumWidth
import io.github.aedev.flow.ui.yaws.liquidGlass

internal const val MAX_BAR_TABS = 5

/** YAWS v2.1: the slim iOS-like bar: 56 dp of items above the system navigation inset. */
internal val YawsBarHeight = 56.dp
private val YawsBarIconSize = 22.dp
private val YawsIndicatorWidth = 46.dp
private val YawsIndicatorHeight = 26.dp

/**
 * The bottom navigation bar. Material allows at most five destinations in a bar, so a sixth and
 * seventh enabled tab move behind a "More" item.
 *
 * YAWS v2.1: a slim liquid-glass bar (56 dp, 22 dp icons, 10.5 sp labels, a small pill behind the
 * selected icon). The glass runs down behind the gesture / 3-button navigation area, and only the
 * items are padded by the navigation-bar inset, so there is no opaque strip under the bar.
 */
@Composable
internal fun FlowNavigationBar(
    tabs: List<FlowTab>,
    selectedTab: FlowTab?,
    onTabSelected: (FlowTab) -> Unit,
    modifier: Modifier = Modifier,
    labels: NavBarLabels = NavBarLabels.ALWAYS,
) {
    val (barTabs, overflowTabs) = splitTabsForOverflow(tabs, MAX_BAR_TABS)
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .liquidGlass(androidx.compose.ui.graphics.RectangleShape, bar = true, rim = false)
                .drawWithCache {
                    val line = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.35f)
                    onDrawWithContent {
                        drawContent()
                        drawRect(line, size = androidx.compose.ui.geometry.Size(size.width, 1.dp.toPx()))
                    }
                }.selectableGroup(),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.navigationBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                    ).height(YawsBarHeight)
                    .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            barTabs.forEach { tab ->
                val selected = tab == selectedTab
                FlowTabBarItem(
                    tab = tab,
                    selected = selected,
                    onClick = { onTabSelected(tab) },
                    showsLabel = labels.shows(selected),
                    iconPosition = NavigationItemIconPosition.Top,
                    modifier = Modifier.weight(1f),
                )
            }
            if (overflowTabs.isNotEmpty()) {
                FlowOverflowBarItem(
                    tabs = overflowTabs,
                    selectedTab = selectedTab,
                    onTabSelected = onTabSelected,
                    showsLabel = labels.shows(selectedTab in overflowTabs),
                    iconPosition = NavigationItemIconPosition.Top,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** One slim item: a small pill behind the selected icon, the label under it. */
@Composable
private fun YawsBarItem(
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector,
    name: String,
    showsLabel: Boolean,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val tint = if (selected) scheme.onSurface else scheme.onSurfaceVariant
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier =
            modifier
                .fillMaxHeight()
                .selectable(
                    selected = selected,
                    onClick = onClick,
                    role = Role.Tab,
                    interactionSource = interaction,
                    indication = ripple(bounded = false, radius = 28.dp),
                ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(YawsIndicatorWidth, YawsIndicatorHeight)
                    .then(
                        if (selected) {
                            Modifier.background(scheme.primary.copy(alpha = 0.18f), CircleShape)
                        } else {
                            Modifier
                        },
                    ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = if (showsLabel) null else name,
                tint = tint,
                modifier = Modifier.size(YawsBarIconSize),
            )
        }
        if (showsLabel) {
            Text(
                text = name,
                color = tint,
                fontSize = 10.5.sp,
                lineHeight = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/** One tab in a bottom bar; without its label the icon carries the tab's name for TalkBack. */
@Composable
internal fun FlowTabBarItem(
    tab: FlowTab,
    selected: Boolean,
    onClick: () -> Unit,
    showsLabel: Boolean,
    iconPosition: NavigationItemIconPosition,
    modifier: Modifier = Modifier,
) {
    YawsBarItem(
        selected = selected,
        onClick = onClick,
        icon = tab.icon(selected),
        name = stringResource(tab.labelRes),
        showsLabel = showsLabel,
        modifier = modifier,
    )
}

/** The "More" slot of a bottom bar, opening the tabs it had no room for. */
@Composable
internal fun FlowOverflowBarItem(
    tabs: List<FlowTab>,
    selectedTab: FlowTab?,
    onTabSelected: (FlowTab) -> Unit,
    showsLabel: Boolean,
    iconPosition: NavigationItemIconPosition,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val name = stringResource(R.string.nav_more)
    Box(modifier = modifier.fillMaxHeight(), propagateMinConstraints = true) {
        YawsBarItem(
            selected = selectedTab in tabs,
            onClick = { expanded = true },
            icon = Icons.Filled.MoreHoriz,
            name = name,
            showsLabel = showsLabel,
        )
        FlowTabOverflowMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            tabs = tabs,
            selectedTab = selectedTab,
            onTabSelected = onTabSelected,
        )
    }
}

internal fun NavBarLabels.shows(selected: Boolean): Boolean =
    when (this) {
        NavBarLabels.ALWAYS -> true
        NavBarLabels.SELECTED -> selected
        NavBarLabels.NEVER -> false
    }
