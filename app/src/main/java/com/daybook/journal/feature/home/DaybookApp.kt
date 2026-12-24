@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.daybook.journal.feature.home

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.annotation.DrawableRes
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.daybook.journal.R
import com.daybook.journal.core.designsystem.DaybookMotion
import com.daybook.journal.core.ui.LocalAnimatedVisibilityScope
import com.daybook.journal.core.ui.LocalSharedTransitionScope
import com.daybook.journal.feature.calendar.CalendarScreen
import com.daybook.journal.feature.changelog.ChangelogScreen
import com.daybook.journal.feature.editor.EditorScreen
import com.daybook.journal.feature.editor.EditorViewModel
import com.daybook.journal.feature.review.ReviewScreen
import com.daybook.journal.feature.search.SearchScreen
import com.daybook.journal.feature.settings.SettingsScreen
import com.daybook.journal.feature.timeline.TimelineScreen

/** 顶层四个目的地，顺序即底部导航顺序。 */
private enum class TopLevelDestination(
    val route: String,
    @StringRes val labelRes: Int,
    @DrawableRes val icon: Int,
) {
    Timeline("timeline", R.string.nav_timeline, R.drawable.ic_ph_list_dashes),
    Calendar("calendar", R.string.nav_calendar, R.drawable.ic_ph_calendar_dots),
    Search("search", R.string.nav_search, R.drawable.ic_ph_magnifying_glass),
    Settings("settings", R.string.nav_settings, R.drawable.ic_ph_gear_six),
}

/** 编辑器路由。`entryId` 缺省即新建。 */
private const val EDITOR_ROUTE = "editor?${EditorViewModel.ARG_ENTRY_ID}={${EditorViewModel.ARG_ENTRY_ID}}"

/** 随机回顾路由。 */
private const val REVIEW_ROUTE = "review"

/** 更新日志路由。 */
private const val CHANGELOG_ROUTE = "changelog"

private fun editorRoute(entryId: String?): String =
    if (entryId.isNullOrEmpty()) "editor" else "editor?${EditorViewModel.ARG_ENTRY_ID}=$entryId"

/**
 * 一次「跳到哪里去」的请求。
 *
 * [token] 只为让连续两次相同目的地（比如连点两下磁贴）也被视为两次新请求 ——
 * 否则 `LaunchedEffect` 的 key 没变，第二次点击会被忽略。
 */
data class NavigationRequest(
    val route: String,
    private val token: Long = System.nanoTime(),
)

/**
 * App 外壳：底部导航 + 导航图。
 *
 * 编辑器与随机回顾是全屏页：进入它们时底部导航消失，避免在半屏里写日记。
 * FAB 由时间线页自己管 —— 多选模式下它要让位给底部操作栏。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun DaybookApp(
    navigation: NavigationRequest? = null,
    onNavigationHandled: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route
    val isTopLevel = TopLevelDestination.entries.any { it.route == currentRoute }

    // 桌面组件 / 磁贴 / 快速记录带来的跳转，只执行一次
    LaunchedEffect(navigation) {
        val request = navigation ?: return@LaunchedEffect
        navController.navigate(request.route)
        onNavigationHandled()
    }

    /*
     * SharedTransitionLayout 是共享元素的舞台：卡片和它展开后的编辑页要在这同一个舞台里，
     * 系统才能在两者之间做出「同一个东西变大」的错觉。
     *
     * 具体哪两个组件共享由 key 决定（见 EntryCard / EditorScreen 里的 entryContainerKey）。
     * 新建日记没有源卡片，也就没有共享元素，走的是普通的推入过渡。
     */
    SharedTransitionLayout {
        val sharedScope = this

        Scaffold(
            modifier = modifier,
            containerColor = MaterialTheme.colorScheme.background,
            // 系统栏交给各页面自己的 TopAppBar / 工具条处理，避免双层 padding
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = { if (isTopLevel) DaybookBottomBar(navController) },
        ) { innerPadding ->
            NavHost(
                navController = navController,
                startDestination = TopLevelDestination.Timeline.route,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                /*
                 * 二级页（编辑器 / 回顾 / 更新日志）的进出方向。
                 *
                 * 往前走进一层：新页面缩短从右边推进来；返回时上一页从左边推回来 ——
                 * 方向跟的是「深度的变化」，不是固定左到右。
                 * 位移只有屏宽的 1/12，配合淡入淡出：页面切换太频繁，动画越重越费电。
                 */
                enterTransition = {
                    fadeIn(tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(
                            animationSpec = tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing),
                            initialOffsetX = { fullWidth -> fullWidth / SLIDE_FRACTION },
                        )
                },
                exitTransition = {
                    fadeOut(tween(DaybookMotion.FAST_MS, easing = FastOutSlowInEasing))
                },
                popEnterTransition = {
                    fadeIn(tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)) +
                        slideInHorizontally(
                            animationSpec = tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing),
                            initialOffsetX = { fullWidth -> -fullWidth / SLIDE_FRACTION },
                        )
                },
                popExitTransition = {
                    fadeOut(tween(DaybookMotion.FAST_MS, easing = FastOutSlowInEasing)) +
                        slideOutHorizontally(
                            animationSpec = tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing),
                            targetOffsetX = { fullWidth -> fullWidth / SLIDE_FRACTION },
                        )
                },
            ) {
                /*
                 * 四个顶层页彼此是「平级」，没有谁在谁里面 —— 所以它们之间不加位移，
                 * 只做交叉淡化。给平级切换加左右推入会暗示出并不存在的层级关系。
                 */
                composable(
                    route = TopLevelDestination.Timeline.route,
                    enterTransition = { fadeIn(tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)) },
                    exitTransition = { fadeOut(tween(DaybookMotion.FAST_MS, easing = FastOutSlowInEasing)) },
                ) {
                    ProvideSharedScopes(sharedScope) {
                        TimelineScreen(
                            onOpenEntry = { entryId -> navController.navigate(editorRoute(entryId)) },
                            onNewEntry = { navController.navigate(editorRoute(null)) },
                            onOpenReview = { navController.navigate(REVIEW_ROUTE) },
                            onOpenSearch = { navController.navigateToTopLevel(TopLevelDestination.Search.route) },
                        )
                    }
                }
                composable(
                    route = TopLevelDestination.Calendar.route,
                    enterTransition = { fadeIn(tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)) },
                    exitTransition = { fadeOut(tween(DaybookMotion.FAST_MS, easing = FastOutSlowInEasing)) },
                ) {
                    ProvideSharedScopes(sharedScope) {
                        CalendarScreen(
                            onOpenEntry = { entryId -> navController.navigate(editorRoute(entryId)) },
                            onNewEntry = { navController.navigate(editorRoute(null)) },
                        )
                    }
                }
                composable(
                    route = TopLevelDestination.Search.route,
                    enterTransition = { fadeIn(tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)) },
                    exitTransition = { fadeOut(tween(DaybookMotion.FAST_MS, easing = FastOutSlowInEasing)) },
                ) {
                    ProvideSharedScopes(sharedScope) {
                        SearchScreen(
                            onOpenEntry = { entryId -> navController.navigate(editorRoute(entryId)) },
                        )
                    }
                }
                composable(
                    route = TopLevelDestination.Settings.route,
                    enterTransition = { fadeIn(tween(DaybookMotion.MEDIUM_MS, easing = FastOutSlowInEasing)) },
                    exitTransition = { fadeOut(tween(DaybookMotion.FAST_MS, easing = FastOutSlowInEasing)) },
                ) {
                    ProvideSharedScopes(sharedScope) {
                        SettingsScreen(
                            onOpenChangelog = { navController.navigate(CHANGELOG_ROUTE) },
                        )
                    }
                }
                composable(
                    route = EDITOR_ROUTE,
                    arguments = listOf(
                        navArgument(EditorViewModel.ARG_ENTRY_ID) {
                            type = NavType.StringType
                            nullable = true
                            defaultValue = null
                        },
                    ),
                ) {
                    ProvideSharedScopes(sharedScope) {
                        EditorScreen(onBack = { navController.popBackStack() })
                    }
                }
                composable(REVIEW_ROUTE) {
                    ProvideSharedScopes(sharedScope) {
                        ReviewScreen(
                            onBack = { navController.popBackStack() },
                            onOpenEntry = { entryId -> navController.navigate(editorRoute(entryId)) },
                        )
                    }
                }
                composable(CHANGELOG_ROUTE) {
                    ProvideSharedScopes(sharedScope) {
                        ChangelogScreen(onBack = { navController.popBackStack() })
                    }
                }
            }
        }
    }
}

/** 把共享元素需要的两个 scope 交给下面这几层。 */
@Composable
private fun AnimatedContentScope.ProvideSharedScopes(
    sharedScope: SharedTransitionScope,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalSharedTransitionScope provides sharedScope,
        LocalAnimatedVisibilityScope provides this,
        content = content,
    )
}

/** 顶层页之间的跳转：不堆栈，各自保留滚动位置。 */
private fun NavHostController.navigateToTopLevel(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}

@Composable
private fun DaybookBottomBar(navController: NavHostController) {
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    NavigationBar {
        TopLevelDestination.entries.forEach { destination ->
            val selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true
            NavigationBarItem(
                selected = selected,
                onClick = {
                    if (!selected) navController.navigateToTopLevel(destination.route)
                },
                icon = { Icon(painterResource(destination.icon), contentDescription = null) },
                label = { Text(stringResource(destination.labelRes)) },
            )
        }
    }
}

/** 位移只有屏幕宽度的 1/12 —— 够看出方向，又不至于让整页飞起来。 */
private const val SLIDE_FRACTION = 12
