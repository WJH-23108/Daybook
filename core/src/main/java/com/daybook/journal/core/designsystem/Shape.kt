package com.daybook.journal.core.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * 圆角尺度：卡片统一 20dp（medium），大容器 28dp。
 * Compose 的 Card 默认取 [Shapes.medium]，所以卡片天然就是 20dp。
 */
val DaybookShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

/** 常用尺寸 token，避免在各处散落魔法数字。 */
object DaybookSpacing {
    val screenHorizontal = 20.dp
    val cardPadding = 18.dp
    val cardGap = 12.dp
    val sectionGap = 24.dp
}
