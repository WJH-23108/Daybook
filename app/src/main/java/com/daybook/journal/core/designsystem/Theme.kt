package com.daybook.journal.core.designsystem

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * 全局主题入口。
 *
 * @param darkTheme 跟随系统；设置页的「浅色/深色/跟随系统」最终也归结为这个布尔值。
 * @param dynamicColor API 31+ 默认取系统壁纸色；关闭后回落到 [LightColors] / [DarkColors]。
 * @param fontScale 字号倍率，见 [daybookTypography]。
 */
@Composable
fun DaybookTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    fontScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColors
        else -> LightColors
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = daybookTypography(fontScale),
        shapes = DaybookShapes,
        content = content,
    )
}
