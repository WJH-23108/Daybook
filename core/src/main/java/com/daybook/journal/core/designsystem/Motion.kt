package com.daybook.journal.core.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.tween

/**
 * 全局动效时长：150 / 180 / 220ms 三档，统一从这里取值。
 *
 * 都压在设计规范的下半区间（150–250ms）是刻意的：页面切换在手机上太频繁，
 * 而转场期间**两个页面是同时在绘制的**。时长越短，双份绘制重叠的窗口越短，
 * 「进入时卡一下」的持续感就越轻。宁可快到几乎察觉不到，也不要为了一眼的舒展
 * 让每次进页面都掉几帧。
 */
object DaybookMotion {
    /** 状态变化：选中、心情切换、按钮态。 */
    const val FAST_MS = 150

    /** 页面之间、列表项增删。 */
    const val MEDIUM_MS = 180

    /** 「同一个东西变大」的共享元素转场（卡片 → 全屏）。 */
    const val SLOW_MS = 220

    /** 默认过渡：180ms + FastOutSlowIn。 */
    fun <T> eased(durationMillis: Int = MEDIUM_MS): FiniteAnimationSpec<T> =
        tween(durationMillis = durationMillis, easing = FastOutSlowInEasing)
}
