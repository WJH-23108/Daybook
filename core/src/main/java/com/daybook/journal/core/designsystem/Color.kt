package com.daybook.journal.core.designsystem

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * 「纸 · 墨 · 赭」低饱和色板。
 *
 * 只在 API < 31（不支持动态取色）时使用；API 31+ 默认走系统 dynamic color，
 * 这样在用户的手机上配色永远和系统一致，不会显得突兀。
 */

// ---------- 浅色：暖纸底 ----------
internal val LightColors = lightColorScheme(
    primary = Color(0xFF7A6A55),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFEFE3D0),
    onPrimaryContainer = Color(0xFF2A2115),

    secondary = Color(0xFF6B6A5E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE9E6D8),
    onSecondaryContainer = Color(0xFF25241A),

    tertiary = Color(0xFF4F6B62),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDCEAE3),
    onTertiaryContainer = Color(0xFF16281F),

    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),

    background = Color(0xFFFBF8F3),
    onBackground = Color(0xFF1E1B17),
    surface = Color(0xFFFBF8F3),
    onSurface = Color(0xFF1E1B17),
    surfaceVariant = Color(0xFFEDE7DC),
    onSurfaceVariant = Color(0xFF4E4639),

    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F2EA),
    surfaceContainer = Color(0xFFF1ECE3),
    surfaceContainerHigh = Color(0xFFEBE6DC),
    surfaceContainerHighest = Color(0xFFE5E0D6),

    outline = Color(0xFF82796A),
    outlineVariant = Color(0xFFD5CCBE),
    scrim = Color(0xFF000000),

    inverseSurface = Color(0xFF33302A),
    inverseOnSurface = Color(0xFFF6F1E9),
    inversePrimary = Color(0xFFDCC7A8),
)

/**
 * 搜索命中词的高亮底色。用黄色，深浅两套：浅色下是荧光笔感，深色下压低亮度免得刺眼。
 *
 * 这两个是 public 而不是 internal：`:app` 的搜索页要用它们，而 `internal` 的可见
 * 范围是「同一个 Gradle 模块」。本文件拆到 `:core` 后，`internal` 会直接挡在模块边界上。
 * 顺带一提，设计 token 本来就应该对外可见 —— 下游要复刻同一套配色靠的就是它。
 */
val SearchHighlightDay = Color(0xFFFFF176)
val SearchHighlightNight = Color(0xFF7A6A1F)
internal val DarkColors = darkColorScheme(
    primary = Color(0xFFDCC7A8),
    onPrimary = Color(0xFF3A2E1B),
    primaryContainer = Color(0xFF52442F),
    onPrimaryContainer = Color(0xFFF6E2C8),

    secondary = Color(0xFFCFCCBB),
    onSecondary = Color(0xFF34332A),
    secondaryContainer = Color(0xFF4A4940),
    onSecondaryContainer = Color(0xFFEBE8D9),

    tertiary = Color(0xFFB4CCC0),
    onTertiary = Color(0xFF1F3530),
    tertiaryContainer = Color(0xFF364B46),
    onTertiaryContainer = Color(0xFFD0E8E0),

    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),

    background = Color(0xFF15130F),
    onBackground = Color(0xFFE8E3DA),
    surface = Color(0xFF15130F),
    onSurface = Color(0xFFE8E3DA),
    surfaceVariant = Color(0xFF4A453A),
    onSurfaceVariant = Color(0xFFCFC7B7),

    surfaceContainerLowest = Color(0xFF0F0E0B),
    surfaceContainerLow = Color(0xFF1D1B16),
    surfaceContainer = Color(0xFF211F19),
    surfaceContainerHigh = Color(0xFF2C2923),
    surfaceContainerHighest = Color(0xFF37342D),

    outline = Color(0xFF999080),
    outlineVariant = Color(0xFF4A453A),
    scrim = Color(0xFF000000),

    inverseSurface = Color(0xFFE8E3DA),
    inverseOnSurface = Color(0xFF33302A),
    inversePrimary = Color(0xFF7A6A55),
)
