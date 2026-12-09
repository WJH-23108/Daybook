package com.daybook.journal.core.designsystem

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * 字体沿用系统字体族（中文设备上就是 HarmonyOS Sans / MiSans 等），不强行塞第三方字体，
 * 既省体积又不会和系统观感打架。
 *
 * 相对 M3 默认值只改两处：正文更大更松（中文长段落更耐读），标题略收紧。
 */
private val BaseTypography: Typography = Typography().let { base ->
    base.copy(
        titleLarge = base.titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp),
        bodyLarge = base.bodyLarge.copy(fontSize = 17.sp, lineHeight = 30.sp, letterSpacing = 0.1.sp),
        bodyMedium = base.bodyMedium.copy(lineHeight = 24.sp, letterSpacing = 0.15.sp),
    )
}

/**
 * 按用户设置的字号倍率缩放整套排版。
 * [fontScale] 由设置页写入 DataStore，取值 0.9 / 1.0 / 1.15 / 1.3。
 */
@Composable
fun daybookTypography(fontScale: Float = 1f): Typography =
    remember(fontScale) { if (fontScale == 1f) BaseTypography else BaseTypography.scaledBy(fontScale) }

private fun Typography.scaledBy(factor: Float): Typography = Typography(
    displayLarge = displayLarge.scaledBy(factor),
    displayMedium = displayMedium.scaledBy(factor),
    displaySmall = displaySmall.scaledBy(factor),
    headlineLarge = headlineLarge.scaledBy(factor),
    headlineMedium = headlineMedium.scaledBy(factor),
    headlineSmall = headlineSmall.scaledBy(factor),
    titleLarge = titleLarge.scaledBy(factor),
    titleMedium = titleMedium.scaledBy(factor),
    titleSmall = titleSmall.scaledBy(factor),
    bodyLarge = bodyLarge.scaledBy(factor),
    bodyMedium = bodyMedium.scaledBy(factor),
    bodySmall = bodySmall.scaledBy(factor),
    labelLarge = labelLarge.scaledBy(factor),
    labelMedium = labelMedium.scaledBy(factor),
    labelSmall = labelSmall.scaledBy(factor),
)

private fun TextStyle.scaledBy(factor: Float): TextStyle = copy(
    fontSize = fontSize.scaledBy(factor),
    lineHeight = lineHeight.scaledBy(factor),
)

private fun TextUnit.scaledBy(factor: Float): TextUnit =
    if (this == TextUnit.Unspecified) this else this * factor
