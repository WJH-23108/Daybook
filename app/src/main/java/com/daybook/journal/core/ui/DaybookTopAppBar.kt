package com.daybook.journal.core.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 全 App 统一的顶部栏配色。
 *
 * 为什么必须显式指定：TopAppBar 的默认底色是 `colorScheme.surface`，而本 App 的页面内容
 * 用的是 `colorScheme.background`。这两个值在动态取色（从壁纸取色）下并**不相同**，
 * 于是顶栏和内容之间会横着一条颜色分界 —— 之前每个页面各写各的 TopAppBar，
 * 谁都没指定颜色，那条分界就一直在。
 *
 * 现在所有页面都从 [DaybookTopAppBar] / [DaybookLargeTopAppBar] 取，
 * 配色只有这一处定义，不会再各自漂移。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun daybookTopAppBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    // 与页面内容同色，两段连成一片
    containerColor = MaterialTheme.colorScheme.background,
    // 滚动折叠时的底色也要一起指定，否则折起来那一瞬会露出默认色
    scrolledContainerColor = MaterialTheme.colorScheme.background,
    titleContentColor = MaterialTheme.colorScheme.onBackground,
    navigationIconContentColor = MaterialTheme.colorScheme.onBackground,
    actionIconContentColor = MaterialTheme.colorScheme.onBackground,
)

/** 小顶栏。用法与 Material3 的 [TopAppBar] 完全一致。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaybookTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    TopAppBar(
        title = title,
        modifier = modifier.scrollEdge(scrollBehavior, MaterialTheme.colorScheme.outlineVariant),
        navigationIcon = navigationIcon,
        actions = actions,
        scrollBehavior = scrollBehavior,
        colors = daybookTopAppBarColors(),
    )
}

/** 大顶栏（可随滚动折叠，时间线在用）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaybookLargeTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    LargeTopAppBar(
        title = title,
        modifier = modifier.scrollEdge(scrollBehavior, MaterialTheme.colorScheme.outlineVariant, large = true),
        navigationIcon = navigationIcon,
        actions = actions,
        scrollBehavior = scrollBehavior,
        colors = daybookTopAppBarColors(),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
private fun Modifier.scrollEdge(
    behavior: TopAppBarScrollBehavior?,
    color: Color,
    large: Boolean = false,
): Modifier = if (behavior == null) this else drawWithContent {
    drawContent()
    // 在绘制阶段读滚动状态，顶栏内容无需随细线透明度一起重组。
    val fraction = behavior.state.overlappedFraction *
        (if (large) behavior.state.collapsedFraction else 1f)
    if (fraction > 0f) {
        val width = 0.5.dp.toPx().coerceAtLeast(1f)
        val y = size.height - width / 2f
        drawLine(color.copy(alpha = fraction * 0.5f), Offset(0f, y), Offset(size.width, y), width)
    }
}
