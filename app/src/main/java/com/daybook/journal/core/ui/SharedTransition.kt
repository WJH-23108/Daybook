@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.daybook.journal.core.ui

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.compositionLocalOf

/**
 * 共享元素转场所需的两个 scope。
 *
 * 卡片（时间线里）和它展开后的页面（编辑器）必须拿到同一对 scope 才能连起来，
 * 但它们隔了好几层 composable。放 CompositionLocal 里传，比一路加参数干净 ——
 * 只有真正用到的那两个组件（EntryCard / EditorScreen）才去取。
 *
 * 取到 null 表示当前不在共享转场的环境里（比如 Compose 预览），此时组件按普通方式渲染。
 */
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedContentScope?> { null }

/** 卡片与展开页共用的 key 前缀。 */
internal fun entryContainerKey(entryId: String): String = "entry-container-$entryId"
